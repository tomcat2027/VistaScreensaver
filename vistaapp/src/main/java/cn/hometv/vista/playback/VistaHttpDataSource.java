package cn.hometv.vista.playback;

import android.net.Uri;

import androidx.media3.common.C;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.common.util.Util;
import androidx.media3.datasource.BaseDataSource;
import androidx.media3.datasource.DataSourceException;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.HttpDataSource;

import cn.hometv.vista.data.VistaCatalog;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLConnection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

import javax.net.ssl.HttpsURLConnection;

/**
 * HTTPS-only {@link BaseDataSource} that disables automatic redirects and validates every redirect
 * hop against {@link VistaCatalog#isAllowedUrl(String)}.
 */
@UnstableApi
final class VistaHttpDataSource extends BaseDataSource {
    static final int MAX_REDIRECTS = 5;
    private static final String USER_AGENT = "HomeTV-Vista/1.0";
    private static final int SKIP_BUFFER_BYTES = 4096;

    private HttpsURLConnection connection;
    private InputStream inputStream;
    private DataSpec dataSpec;
    private Uri resolvedUri;
    private Map<String, List<String>> responseHeaders = Collections.emptyMap();
    private long bytesToRead = C.LENGTH_UNSET;
    private long bytesRead = 0L;
    private boolean opened = false;

    VistaHttpDataSource() {
        super(/* isNetwork= */ true);
    }

    /**
     * Resolves {@code locationHeader} relative to {@code baseUrl}, enforces the redirect hop cap,
     * and validates the resulting target against {@link VistaCatalog#isAllowedUrl(String)}.
     */
    static String resolveAndValidateRedirect(
            String baseUrl, String locationHeader, int redirectsSoFar) throws IOException {
        if (redirectsSoFar >= MAX_REDIRECTS) {
            throw new IOException("Too many redirects (max " + MAX_REDIRECTS + ")");
        }
        if (locationHeader == null) {
            throw new IOException("Redirect missing Location header");
        }
        String trimmedLocation = locationHeader.trim();
        if (trimmedLocation.isEmpty()) {
            throw new IOException("Redirect has empty Location header");
        }
        if (!VistaCatalog.isAllowedUrl(baseUrl)) {
            throw new IOException("Invalid redirect base URL");
        }
        String resolved;
        try {
            URI target = new URI(baseUrl).resolve(trimmedLocation);
            resolved = target.toString();
        } catch (URISyntaxException | IllegalArgumentException ex) {
            throw new IOException("Malformed redirect Location header", ex);
        }
        if (!VistaCatalog.isAllowedUrl(resolved)) {
            throw new IOException("Blocked redirect to untrusted Vista URL");
        }
        return resolved;
    }

    @Override
    public long open(DataSpec spec) throws IOException {
        if (spec == null || spec.uri == null) {
            throw new IOException("Missing request URI");
        }
        if (spec.httpMethod != DataSpec.HTTP_METHOD_GET
                && spec.httpMethod != DataSpec.HTTP_METHOD_HEAD) {
            throw new IOException("Unsupported HTTP method: " + spec.getHttpMethodString());
        }
        String currentUrl = spec.uri.toString();
        if (!VistaCatalog.isAllowedUrl(currentUrl)) {
            throw new IOException("Blocked untrusted Vista stream URL");
        }

        this.dataSpec = spec;
        this.bytesRead = 0L;
        this.bytesToRead = C.LENGTH_UNSET;
        transferInitializing(spec);

        HttpsURLConnection conn = openWithValidatedRedirects(currentUrl, spec);
        this.connection = conn;
        this.resolvedUri = Uri.parse(conn.getURL().toString());
        this.responseHeaders = copyHeaders(conn.getHeaderFields());

        int code = conn.getResponseCode();
        String message = conn.getResponseMessage();
        if (code == HttpURLConnection.HTTP_BAD_REQUEST + 16) { // HTTP 416 Range Not Satisfiable
            closeConnectionQuietly();
            throw new DataSourceException(DataSourceException.POSITION_OUT_OF_RANGE);
        }
        if (code < 200 || code > 299) {
            Map<String, List<String>> headers = this.responseHeaders;
            closeConnectionQuietly();
            throw new HttpDataSource.InvalidResponseCodeException(
                    code, message, null, headers, spec, Util.EMPTY_BYTE_ARRAY);
        }

        String encoding = conn.getContentEncoding();
        bytesToRead = readLength(code, spec.position, spec.length, parseContentLength(conn), encoding);
        try {
            this.inputStream = conn.getInputStream();
            if ("gzip".equalsIgnoreCase(encoding)) {
                this.inputStream = new GZIPInputStream(this.inputStream);
            }
            if (code == HttpURLConnection.HTTP_OK && spec.position > 0L) {
                skipFully(this.inputStream, spec.position);
            }
        } catch (IOException ex) {
            close();
            throw ex;
        }

        this.opened = true;
        transferStarted(spec);
        return this.bytesToRead;
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
        if (length == 0) {
            return 0;
        }
        if (bytesToRead != C.LENGTH_UNSET) {
            long remaining = bytesToRead - bytesRead;
            if (remaining == 0L) {
                return C.RESULT_END_OF_INPUT;
            }
            length = (int) Math.min(length, remaining);
        }
        int read = inputStream.read(buffer, offset, length);
        if (read == -1) {
            return C.RESULT_END_OF_INPUT;
        }
        bytesRead += read;
        bytesTransferred(read);
        return read;
    }

    @Override
    public Uri getUri() {
        return resolvedUri;
    }

    @Override
    public Map<String, List<String>> getResponseHeaders() {
        return responseHeaders;
    }

    @Override
    public void close() throws IOException {
        try {
            if (inputStream != null) {
                try {
                    inputStream.close();
                } catch (IOException ignored) {
                    // Best-effort close before disconnecting socket.
                }
            }
        } finally {
            inputStream = null;
            closeConnectionQuietly();
            if (opened) {
                opened = false;
                transferEnded();
            }
            dataSpec = null;
            resolvedUri = null;
            responseHeaders = Collections.emptyMap();
        }
    }

    private HttpsURLConnection openWithValidatedRedirects(String startUrl, DataSpec spec)
            throws IOException {
        String currentUrl = startUrl;
        int redirects = 0;
        while (true) {
            HttpsURLConnection conn = makeConnection(currentUrl, spec);
            int code;
            try {
                code = conn.getResponseCode();
            } catch (IOException ex) {
                conn.disconnect();
                throw ex;
            }
            if (isRedirectCode(code)) {
                String location = conn.getHeaderField("Location");
                conn.disconnect();
                currentUrl = resolveAndValidateRedirect(currentUrl, location, redirects);
                redirects++;
                continue;
            }
            return conn;
        }
    }

    private static HttpsURLConnection makeConnection(String urlString, DataSpec spec)
            throws IOException {
        URLConnection raw = new URL(urlString).openConnection();
        if (!(raw instanceof HttpsURLConnection)) {
            if (raw instanceof HttpURLConnection) {
                ((HttpURLConnection) raw).disconnect();
            }
            throw new IOException("Blocked non-HTTPS Vista connection");
        }
        HttpsURLConnection conn = (HttpsURLConnection) raw;
        conn.setInstanceFollowRedirects(false);
        conn.setConnectTimeout((int) VistaPlaybackProfile.HTTP_CONNECT_TIMEOUT_MS);
        conn.setReadTimeout((int) VistaPlaybackProfile.HTTP_READ_TIMEOUT_MS);
        conn.setRequestMethod(spec.getHttpMethodString());
        conn.setUseCaches(false);
        conn.setDoInput(true);

        boolean hasUserAgent = false;
        boolean hasAcceptEncoding = false;
        boolean hasRange = false;
        for (Map.Entry<String, String> entry : spec.httpRequestHeaders.entrySet()) {
            String name = entry.getKey();
            String value = entry.getValue();
            if (name == null || value == null) {
                continue;
            }
            conn.setRequestProperty(name, value);
            if ("user-agent".equalsIgnoreCase(name)) {
                hasUserAgent = true;
            } else if ("accept-encoding".equalsIgnoreCase(name)) {
                hasAcceptEncoding = true;
            } else if ("range".equalsIgnoreCase(name)) {
                hasRange = true;
            }
        }
        if (!hasUserAgent) {
            conn.setRequestProperty("User-Agent", USER_AGENT);
        }
        if (!hasAcceptEncoding && !spec.isFlagSet(DataSpec.FLAG_ALLOW_GZIP)) {
            conn.setRequestProperty("Accept-Encoding", "identity");
        }
        if (!hasRange) {
            String range = buildRangeHeader(spec.position, spec.length);
            if (range != null) {
                conn.setRequestProperty("Range", range);
            }
        }
        return conn;
    }

    private static boolean isRedirectCode(int code) {
        return code == HttpURLConnection.HTTP_MULT_CHOICE
                || code == HttpURLConnection.HTTP_MOVED_PERM
                || code == HttpURLConnection.HTTP_MOVED_TEMP
                || code == HttpURLConnection.HTTP_SEE_OTHER
                || code == 307
                || code == 308;
    }

    private static String buildRangeHeader(long position, long length) {
        if (position == 0L && length == C.LENGTH_UNSET) {
            return null;
        }
        StringBuilder sb = new StringBuilder("bytes=").append(position).append('-');
        if (length != C.LENGTH_UNSET) {
            sb.append(position + length - 1L);
        }
        return sb.toString();
    }

    static long readLength(int code, long position, long requested, long contentLength, String encoding) {
        if ("gzip".equalsIgnoreCase(encoding) || contentLength < 0) {
            return requested;
        }
        long available = code == HttpURLConnection.HTTP_PARTIAL
                ? contentLength : Math.max(0L, contentLength - position);
        return requested == C.LENGTH_UNSET ? available : Math.min(requested, available);
    }

    private static long parseContentLength(HttpsURLConnection conn) {
        String header = conn.getHeaderField("Content-Length");
        if (header == null || header.trim().isEmpty()) {
            return C.LENGTH_UNSET;
        }
        try {
            long value = Long.parseLong(header.trim());
            return value >= 0L ? value : C.LENGTH_UNSET;
        } catch (NumberFormatException ignored) {
            return C.LENGTH_UNSET;
        }
    }

    private static void skipFully(InputStream stream, long bytesToSkip) throws IOException {
        if (bytesToSkip <= 0L) {
            return;
        }
        byte[] buffer = new byte[SKIP_BUFFER_BYTES];
        long remaining = bytesToSkip;
        while (remaining > 0L) {
            if (Thread.interrupted()) {
                throw new InterruptedIOException();
            }
            int chunk = (int) Math.min(remaining, buffer.length);
            int read = stream.read(buffer, 0, chunk);
            if (read == -1) {
                throw new EOFException("Stream ended before requested start position");
            }
            remaining -= read;
        }
    }

    private static Map<String, List<String>> copyHeaders(Map<String, List<String>> raw) {
        if (raw == null || raw.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, List<String>> copy = new HashMap<>();
        for (Map.Entry<String, List<String>> entry : raw.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null) {
                copy.put(entry.getKey(), Collections.unmodifiableList(entry.getValue()));
            }
        }
        return Collections.unmodifiableMap(copy);
    }

    private void closeConnectionQuietly() {
        if (connection != null) {
            try {
                connection.disconnect();
            } catch (RuntimeException ignored) {
                // Ignore disconnect errors on shutdown.
            } finally {
                connection = null;
            }
        }
    }
}
