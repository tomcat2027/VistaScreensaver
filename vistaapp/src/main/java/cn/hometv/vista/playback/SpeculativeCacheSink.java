package cn.hometv.vista.playback;

import androidx.media3.common.C;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSink;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.cache.Cache;
import androidx.media3.datasource.cache.CacheSpan;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

/**
 * {@link DataSink} writing speculative warmup fragments directly via {@link Cache} (in production
 * {@code SimpleCache}) so rejected pending fragments are deleted instead of committed by
 * {@code CacheDataSink.close()}, and headroom checks share the cache monitor.
 */
@UnstableApi
final class SpeculativeCacheSink implements DataSink {
    private final Cache cache;
    private final long fragmentBytes;
    private final long maxCacheBytes;
    private final long reserveBytes;

    private String activeKey;
    private long startPosition;
    private long declaredLength;
    private File file;
    private FileOutputStream output;
    private long dataSpecBytesWritten;
    private long fileBytesWritten;
    private volatile boolean rejected;

    SpeculativeCacheSink(Cache cache, long fragmentBytes, long maxCacheBytes, long reserveBytes) {
        this.cache = cache;
        this.fragmentBytes = Math.max(1L, fragmentBytes);
        this.maxCacheBytes = maxCacheBytes;
        this.reserveBytes = reserveBytes;
    }

    /** Marks the active stream rejected so {@link #close()} deletes instead of committing. */
    void reject() {
        rejected = true;
    }

    @Override
    public void open(DataSpec spec) throws IOException {
        openRange(
                spec.key,
                spec.position,
                spec.length,
                spec.isFlagSet(DataSpec.FLAG_DONT_CACHE_IF_LENGTH_UNKNOWN));
    }

    void openRange(String key, long position, long length, boolean dontCacheIfLengthUnknown)
            throws IOException {
        rejected = false;
        dataSpecBytesWritten = 0L;
        if (length == C.LENGTH_UNSET && dontCacheIfLengthUnknown) {
            activeKey = null;
            return;
        }
        openNextOutput(key, position, length);
        activeKey = key;
        startPosition = position;
        declaredLength = length;
    }

    @Override
    public void write(byte[] buffer, int offset, int length) throws IOException {
        if (activeKey == null || length == 0) return;
        if (rejected) {
            throw new VistaCacheManager.CapacityExceededException();
        }
        int written = 0;
        while (written < length) {
            if (fileBytesWritten >= fragmentBytes) {
                closeCurrent(true);
                if (rejected) {
                    throw new VistaCacheManager.CapacityExceededException();
                }
                openNextOutput(activeKey, startPosition, declaredLength);
            }
            int chunk = (int) Math.min(length - written, fragmentBytes - fileBytesWritten);
            synchronized (cache) {
                if (rejected || !VistaCacheBudget.hasSpeculativeHeadroom(
                        cache.getCacheSpace(), maxCacheBytes, fileBytesWritten + chunk, 0L, reserveBytes)) {
                    rejected = true;
                    throw new VistaCacheManager.CapacityExceededException();
                }
            }
            output.write(buffer, offset + written, chunk);
            written += chunk;
            fileBytesWritten += chunk;
            dataSpecBytesWritten += chunk;
        }
    }

    @Override
    public void close() throws IOException {
        if (activeKey == null) return;
        try {
            closeCurrent(!rejected);
        } finally {
            activeKey = null;
            startPosition = 0L;
            declaredLength = C.LENGTH_UNSET;
        }
    }

    private void openNextOutput(String key, long position, long length) throws IOException {
        long maxLen = length == C.LENGTH_UNSET
                ? fragmentBytes
                : Math.min(length - dataSpecBytesWritten, fragmentBytes);
        File started;
        synchronized (cache) {
            if (rejected || !VistaCacheBudget.hasSpeculativeHeadroom(
                    cache.getCacheSpace(), maxCacheBytes, maxLen, 0L, reserveBytes)) {
                rejected = true;
                throw new VistaCacheManager.CapacityExceededException();
            }
            started = cache.startFile(key, position + dataSpecBytesWritten, maxLen);
        }
        FileOutputStream stream;
        try {
            stream = new FileOutputStream(started);
        } catch (IOException | RuntimeException ex) {
            started.delete();
            throw ex;
        }
        file = started;
        output = stream;
        fileBytesWritten = 0L;
    }

    private void closeCurrent(boolean attemptCommit) throws IOException {
        if (output == null) return;
        File currentFile = file;
        long bytes = fileBytesWritten;
        String key = activeKey;
        boolean deleteFile = true;
        try {
            output.flush();
            output.close();
            if (attemptCommit && !rejected && bytes > 0L) {
                synchronized (cache) {
                    if (!rejected && VistaCacheBudget.hasSpeculativeHeadroom(
                            cache.getCacheSpace(), maxCacheBytes, bytes, 0L, reserveBytes)) {
                        try {
                            cache.commitFile(currentFile, bytes);
                            deleteFile = false;
                        } catch (Throwable ex) {
                            if (key != null && isSpanRegistered(key, currentFile)) {
                                deleteFile = false;
                            }
                            throw ex;
                        }
                    } else {
                        rejected = true;
                    }
                }
            }
        } finally {
            output = null;
            file = null;
            fileBytesWritten = 0L;
            if (deleteFile && currentFile != null) {
                currentFile.delete();
            }
        }
    }

    private boolean isSpanRegistered(String key, File target) {
        if (target == null) return false;
        try {
            for (CacheSpan span : cache.getCachedSpans(key)) {
                if (target.equals(span.file)) {
                    return true;
                }
            }
        } catch (RuntimeException ignored) {
            // Preserve the file if the index cannot be checked after commitFile threw.
            return true;
        }
        return false;
    }
}
