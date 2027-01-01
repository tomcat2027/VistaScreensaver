package cn.hometv.vista.playback;

import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSourceException;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;
import java.util.function.LongSupplier;

/**
 * Pure-Java HTTP Range capability tracker and bounded prefix-discard helper for HTTP 200 fallback.
 */
@UnstableApi
final class VistaRangeTracker {
    static final long MAX_PREFIX_DISCARD_BYTES = 4L * 1024L * 1024L;
    static final long SKIP_TIMEOUT_MS = 8_000L;
    static final int SKIP_BUFFER_BYTES = 32_768;
    static final long RANGE_IGNORE_TTL_MS = 300_000L;
    private static final int MAX_ENTRIES = 64;

    private final Object lock = new Object();
    private final LongSupplier clockMs;
    private final Map<String, Long> ignoredUntilMs = new LinkedHashMap<String, Long>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Long> eldest) {
            return size() > MAX_ENTRIES;
        }
    };

    VistaRangeTracker() {
        this(() -> TimeUnit.NANOSECONDS.toMillis(System.nanoTime()));
    }

    VistaRangeTracker(LongSupplier clockMs) {
        this.clockMs = clockMs;
    }

    static String keyFor(String url) {
        if (url == null || url.isEmpty()) {
            return null;
        }
        try {
            URI uri = new URI(url);
            String host = uri.getHost();
            if (host == null || host.isEmpty()) {
                return null;
            }
            String path = uri.getRawPath();
            return host.toLowerCase(Locale.US) + (path != null ? path : "/");
        } catch (URISyntaxException ignored) {
            return null;
        }
    }

    void recordIgnoredRange(String url) {
        String key = keyFor(url);
        if (key == null) {
            return;
        }
        long expiresAt = clockMs.getAsLong() + RANGE_IGNORE_TTL_MS;
        synchronized (lock) {
            ignoredUntilMs.put(key, expiresAt);
        }
    }

    void recordPartialSupported(String url) {
        String key = keyFor(url);
        if (key == null) {
            return;
        }
        synchronized (lock) {
            ignoredUntilMs.remove(key);
        }
    }

    boolean isRangeLikelyIgnored(String url) {
        String key = keyFor(url);
        if (key == null) {
            return false;
        }
        long now = clockMs.getAsLong();
        synchronized (lock) {
            Long expiresAt = ignoredUntilMs.get(key);
            if (expiresAt == null) {
                return false;
            }
            if (now >= expiresAt) {
                ignoredUntilMs.remove(key);
                return false;
            }
            return true;
        }
    }

    static void validateUnrangedSkip(long bytesToSkip) throws DataSourceException {
        if (bytesToSkip > MAX_PREFIX_DISCARD_BYTES) {
            throw new DataSourceException(DataSourceException.POSITION_OUT_OF_RANGE);
        }
    }

    static void skipWithBudget(InputStream stream, long bytesToSkip, long timeoutMs, LongSupplier nanoClock)
            throws IOException {
        skipWithBudget(stream, bytesToSkip, timeoutMs, nanoClock, null);
    }

    static void skipWithBudget(InputStream stream, long bytesToSkip, long timeoutMs,
            LongSupplier nanoClock, IntConsumer readTimeoutUpdater) throws IOException {
        if (bytesToSkip <= 0L) {
            return;
        }
        validateUnrangedSkip(bytesToSkip);
        long startNanos = nanoClock.getAsLong();
        long deadlineNanos = startNanos + TimeUnit.MILLISECONDS.toNanos(Math.max(1L, timeoutMs));
        byte[] buffer = new byte[SKIP_BUFFER_BYTES];
        long remaining = bytesToSkip;
        while (remaining > 0L) {
            if (Thread.interrupted()) {
                throw new InterruptedIOException("Interrupted while skipping HTTP 200 prefix");
            }
            long nowNanos = nanoClock.getAsLong();
            if (nowNanos >= deadlineNanos) {
                throw new InterruptedIOException("Timed out skipping HTTP 200 prefix");
            }
            if (readTimeoutUpdater != null) {
                long remainingMs = Math.max(1L, TimeUnit.NANOSECONDS.toMillis(deadlineNanos - nowNanos));
                readTimeoutUpdater.accept((int) Math.min(Integer.MAX_VALUE, remainingMs));
            }
            int chunk = (int) Math.min(remaining, buffer.length);
            int read = stream.read(buffer, 0, chunk);
            if (nanoClock.getAsLong() >= deadlineNanos) {
                throw new InterruptedIOException("Timed out skipping HTTP 200 prefix");
            }
            if (read == -1) {
                throw new EOFException("Stream ended before requested start position");
            }
            remaining -= read;
        }
    }
}
