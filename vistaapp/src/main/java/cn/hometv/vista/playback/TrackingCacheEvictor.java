package cn.hometv.vista.playback;

import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.cache.Cache;
import androidx.media3.datasource.cache.CacheEvictor;
import androidx.media3.datasource.cache.CacheSpan;
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor;

import java.util.function.LongConsumer;

/**
 * {@link CacheEvictor} decorator around {@link LeastRecentlyUsedCacheEvictor} that notifies a
 * listener whenever spans are added or removed (playback writes, partial downloads, cancellations,
 * removals, or LRU evictions) so used-byte snapshots and cache revisions stay current.
 */
@UnstableApi
final class TrackingCacheEvictor implements CacheEvictor {
    private final LeastRecentlyUsedCacheEvictor delegate;
    private final LongConsumer onMutated;

    TrackingCacheEvictor(long maxBytes, LongConsumer onMutated) {
        this.delegate = new LeastRecentlyUsedCacheEvictor(maxBytes);
        this.onMutated = onMutated;
    }

    @Override
    public boolean requiresCacheSpanTouches() {
        return delegate.requiresCacheSpanTouches();
    }

    @Override
    public void onCacheInitialized() {
        delegate.onCacheInitialized();
    }

    @Override
    public void onStartFile(Cache cache, String key, long position, long length) {
        delegate.onStartFile(cache, key, position, length);
    }

    @Override
    public void onSpanAdded(Cache cache, CacheSpan span) {
        delegate.onSpanAdded(cache, span);
        if (onMutated != null) {
            onMutated.accept(Math.max(0L, cache.getCacheSpace()));
        }
    }

    @Override
    public void onSpanRemoved(Cache cache, CacheSpan span) {
        delegate.onSpanRemoved(cache, span);
        if (onMutated != null) {
            onMutated.accept(Math.max(0L, cache.getCacheSpace()));
        }
    }

    @Override
    public void onSpanTouched(Cache cache, CacheSpan oldSpan, CacheSpan newSpan) {
        delegate.onSpanTouched(cache, oldSpan, newSpan);
    }
}
