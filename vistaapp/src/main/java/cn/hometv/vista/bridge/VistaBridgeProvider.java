package cn.hometv.vista.bridge;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;

import cn.hometv.vista.BuildConfig;
import cn.hometv.vista.data.VistaCatalog;
import cn.hometv.vista.data.VistaSettings;
import cn.hometv.vista.playback.VistaPlaybackProfile;
import cn.hometv.vista.playback.VistaPlaybackProfile.DisplayCapabilities;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

/**
 * Call-only same-signature bridge provider.
 *
 * <p>Every {@link #call} validates the calling UID's packages and signing certificate via
 * {@link BridgeCallerPolicy}. All table-style operations remain explicitly unsupported.
 */
public final class VistaBridgeProvider extends ContentProvider {
    private static final String METHOD_PING = "ping";
    private static final String METHOD_GET_CAPABILITIES = "getCapabilities";
    private static final String METHOD_ISSUE_LAUNCH_TOKEN = "issueLaunchToken";
    private static final String CACHE_DIR_NAME = "vista_media";
    private static final int MAX_ASSET_BYTES = 2 * 1024 * 1024;
    private static final int MAX_CACHE_SCAN_DEPTH = 2;
    private static final int MAX_CACHE_SCAN_FILES = 4096;

    private volatile int cachedClipCount = -1;

    @Override
    public boolean onCreate() {
        return true;
    }

    static void checkCallingSignature(Context context) {
        if (context == null) {
            throw new SecurityException("Bridge unavailable");
        }
        PackageManager pm = context.getPackageManager();
        String ownPackage = context.getPackageName();
        boolean debugBuild = BuildConfig.DEBUG && BridgeCallerPolicy.isDebugPackage(ownPackage);
        try {
            String[] packages = pm.getPackagesForUid(Binder.getCallingUid());
            boolean allowed = BridgeCallerPolicy.isAllowed(
                    debugBuild,
                    packages,
                    pkg -> pm.checkSignatures(ownPackage, pkg) == PackageManager.SIGNATURE_MATCH);
            if (!allowed) {
                throw new SecurityException("Untrusted bridge caller");
            }
        } catch (RuntimeException unavailable) {
            if (unavailable instanceof SecurityException) {
                throw unavailable;
            }
            throw new SecurityException("Untrusted bridge caller", unavailable);
        }
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        Context context = getContext();
        checkCallingSignature(context);
        long identity = Binder.clearCallingIdentity();
        try {
            if (METHOD_PING.equals(method)) {
                Bundle pong = new Bundle();
                pong.putBoolean("ok", true);
                return pong;
            }
            if (METHOD_GET_CAPABILITIES.equals(method)) {
                return buildCapabilities(context.getApplicationContext());
            }
            if (METHOD_ISSUE_LAUNCH_TOKEN.equals(method)) {
                Bundle issued = new Bundle();
                issued.putString(
                        VistaLaunchContract.KEY_LAUNCH_TOKEN,
                        VistaLaunchTokens.shared().issue());
                return issued;
            }
            throw new IllegalArgumentException("Unknown bridge method");
        } finally {
            Binder.restoreCallingIdentity(identity);
        }
    }

    private Bundle buildCapabilities(Context appContext) {
        VistaSettings settings = VistaSettings.from(appContext);
        DisplayCapabilities display = VistaPlaybackProfile.detectDisplayCapabilities(
                VistaPlaybackProfile.resolveDisplay(appContext, null));
        long[] cacheStats = inspectCacheDirBestEffort(resolveCacheDir(appContext));

        Bundle result = new Bundle();
        result.putInt("versionCode", BuildConfig.VERSION_CODE);
        result.putString("versionName", BuildConfig.VERSION_NAME);
        result.putInt("cachedCount", (int) Math.min(Integer.MAX_VALUE, cacheStats[0]));
        result.putLong("cachedBytes", cacheStats[1]);
        result.putInt("clipCount", readClipCount(appContext));
        result.putString("selectedPreset", settings.overlayPreset());
        result.putBoolean("supportsHdr", display.supportsHdr);
        result.putBoolean("supportsDv", display.supportsDolbyVision);
        return result;
    }

    private int readClipCount(Context appContext) {
        int current = cachedClipCount;
        if (current >= 0) {
            return current;
        }
        int parsed = 0;
        try (InputStream in = appContext.getAssets().open(VistaCatalog.BUNDLED_ASSET_PATH);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int total = 0;
            int read;
            while ((read = in.read(buf)) != -1) {
                total += read;
                if (total > MAX_ASSET_BYTES) {
                    return 0;
                }
                out.write(buf, 0, read);
            }
            parsed = VistaCatalog.parseJson(out.toString(StandardCharsets.UTF_8.name()))
                    .clips().size();
            cachedClipCount = parsed;
        } catch (IOException | RuntimeException ignored) {
            return 0;
        }
        return parsed;
    }

    private static File resolveCacheDir(Context appContext) {
        File base = appContext.getCacheDir();
        if (base == null) {
            base = appContext.getExternalFilesDir(null);
        }
        return base != null ? new File(base, CACHE_DIR_NAME) : null;
    }

    /**
     * Best-effort non-blocking on-disk cache scan without opening {@code SimpleCache} or
     * contending with active playback/download locks. Returns {@code [distinctEntries, bytes]}.
     */
    private static long[] inspectCacheDirBestEffort(File dir) {
        long[] stats = new long[]{0L, 0L};
        if (dir == null || !dir.isDirectory()) {
            return stats;
        }
        Set<String> ids = new HashSet<>();
        int[] visited = new int[]{0};
        scanDir(dir, 0, ids, stats, visited);
        stats[0] = ids.size();
        return stats;
    }

    private static void scanDir(
            File dir, int depth, Set<String> ids, long[] stats, int[] visited) {
        if (depth > MAX_CACHE_SCAN_DEPTH || visited[0] >= MAX_CACHE_SCAN_FILES) {
            return;
        }
        File[] children = dir.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            if (visited[0] >= MAX_CACHE_SCAN_FILES) {
                return;
            }
            visited[0]++;
            if (child.isDirectory()) {
                scanDir(child, depth + 1, ids, stats, visited);
            } else if (child.isFile()) {
                String name = child.getName();
                if (name.endsWith(".exo")) {
                    stats[1] += Math.max(0L, child.length());
                    int dot = name.indexOf('.');
                    if (dot > 0) {
                        ids.add(name.substring(0, dot));
                    }
                }
            }
        }
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        throw new UnsupportedOperationException();
    }

    @Override
    public String getType(Uri uri) {
        throw new UnsupportedOperationException();
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException();
    }
}
