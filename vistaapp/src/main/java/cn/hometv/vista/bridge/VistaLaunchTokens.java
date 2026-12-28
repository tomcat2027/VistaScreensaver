package cn.hometv.vista.bridge;

import android.os.SystemClock;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * Process-local store of short-lived, single-use launch authorization tokens.
 *
 * <p>{@link VistaBridgeProvider#call} issues tokens only after verifying the caller's UID,
 * exact host package, and {@code SIGNATURE_MATCH}. {@link VistaLaunchActivity} consumes one token
 * when Android omits {@code getCallingPackage()} (e.g. {@code FLAG_ACTIVITY_NEW_TASK} launches).
 */
final class VistaLaunchTokens {
    static final long DEFAULT_TTL_MS = 15_000L;
    static final int MAX_PENDING_TOKENS = 16;
    private static final int TOKEN_BYTES = 32;

    private static final VistaLaunchTokens SHARED =
            new VistaLaunchTokens(SystemClock::elapsedRealtime, new SecureRandom(), DEFAULT_TTL_MS);

    private final LongSupplier clockMs;
    private final SecureRandom random;
    private final long ttlMs;
    private final Map<byte[], Long> pending = new LinkedHashMap<>();

    VistaLaunchTokens(LongSupplier clockMs, SecureRandom random, long ttlMs) {
        this.clockMs = clockMs;
        this.random = random;
        this.ttlMs = Math.max(1L, ttlMs);
    }

    static VistaLaunchTokens shared() {
        return SHARED;
    }

    synchronized String issue() {
        long now = clockMs.getAsLong();
        pruneExpiredLocked(now);
        while (pending.size() >= MAX_PENDING_TOKENS) {
            Iterator<Map.Entry<byte[], Long>> it = pending.entrySet().iterator();
            if (!it.hasNext()) {
                break;
            }
            it.next();
            it.remove();
        }
        byte[] raw = new byte[TOKEN_BYTES];
        random.nextBytes(raw);
        pending.put(raw, now + ttlMs);
        return toHex(raw);
    }

    synchronized boolean consume(String tokenHex) {
        long now = clockMs.getAsLong();
        pruneExpiredLocked(now);
        byte[] candidate = fromHex(tokenHex);
        if (candidate == null || candidate.length != TOKEN_BYTES) {
            return false;
        }
        byte[] matched = null;
        for (byte[] stored : pending.keySet()) {
            if (MessageDigest.isEqual(stored, candidate)) {
                matched = stored;
            }
        }
        if (matched == null) {
            return false;
        }
        pending.remove(matched);
        return true;
    }

    private void pruneExpiredLocked(long now) {
        Iterator<Map.Entry<byte[], Long>> it = pending.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<byte[], Long> entry = it.next();
            if (entry.getValue() <= now) {
                it.remove();
            }
        }
    }

    private static String toHex(byte[] bytes) {
        char[] out = new char[bytes.length * 2];
        final char[] hex = "0123456789abcdef".toCharArray();
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            out[i * 2] = hex[v >>> 4];
            out[i * 2 + 1] = hex[v & 0x0F];
        }
        return new String(out);
    }

    private static byte[] fromHex(String text) {
        if (text == null || (text.length() & 1) != 0 || text.isEmpty()) {
            return null;
        }
        byte[] out = new byte[text.length() / 2];
        for (int i = 0; i < out.length; i++) {
            int hi = Character.digit(text.charAt(i * 2), 16);
            int lo = Character.digit(text.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) {
                return null;
            }
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }
}
