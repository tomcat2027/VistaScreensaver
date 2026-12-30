package cn.hometv.vista.playback;

/**
 * Pure JVM admission and non-evicting headroom policy for {@link SharedVistaCache}.
 *
 * <p>Manual downloads are bounded only by the configured cache capacity, while speculative
 * background warmup stops early with a safety reserve so concurrent foreground playback writes
 * never force LRU eviction of existing offline clips.
 */
final class VistaCacheBudget {
    static final long MIN_SPECULATIVE_RESERVE_BYTES = 4L * 1024L * 1024L;

    private VistaCacheBudget() {}

    static long speculativeReserveBytes(long fragmentBytes) {
        if (fragmentBytes <= 0L) return MIN_SPECULATIVE_RESERVE_BYTES;
        long doubled = fragmentBytes > Long.MAX_VALUE / 2L ? Long.MAX_VALUE : fragmentBytes * 2L;
        return Math.max(doubled, MIN_SPECULATIVE_RESERVE_BYTES);
    }

    static boolean isSpeculative(long maxAllowedBytes, long maxCacheBytes) {
        return maxAllowedBytes > 0L && maxAllowedBytes < maxCacheBytes;
    }

    static boolean withinPerClipLimit(long totalBytes, long cachedBytes, long effectiveLimitBytes) {
        return totalBytes <= effectiveLimitBytes && cachedBytes <= effectiveLimitBytes;
    }

    static boolean hasSpeculativeHeadroom(
            long cacheUsedBytes,
            long maxCacheBytes,
            long totalClipBytes,
            long cachedClipBytes,
            long reserveBytes) {
        if (maxCacheBytes <= 0L) return false;
        long safeUsed = Math.max(0L, cacheUsedBytes);
        long safeReserve = Math.max(0L, reserveBytes);
        if (safeReserve >= maxCacheBytes) return false;
        long usableCap = maxCacheBytes - safeReserve;
        if (safeUsed >= usableCap) return false;
        if (totalClipBytes > 0L) {
            long remaining = Math.max(0L, totalClipBytes - Math.max(0L, cachedClipBytes));
            return remaining <= usableCap - safeUsed;
        }
        return true;
    }
}
