package cn.hometv.vista.bridge;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;

import androidx.media3.common.util.UnstableApi;

import cn.hometv.vista.BuildConfig;
import cn.hometv.vista.ui.VistaPlayerActivity;

/**
 * Signature-protected launch trampoline for HomeTV.
 *
 * <p>Validates action and authorizes the caller either via {@link BridgeCallerPolicy} on a
 * non-null {@code getCallingPackage()} or by consuming a single-use short-TTL token issued by
 * {@link VistaBridgeProvider} (for {@code NEW_TASK} launches where Android omits
 * {@code callingPackage}). Sanitizes incoming extras via
 * {@link VistaLaunchContract#sanitizeIncoming(Bundle, boolean)}, forwards them inside an explicit
 * intra-package Intent flagged with {@link VistaLaunchContract#EXTRA_TRUSTED_INTERNAL}, and
 * finishes immediately.
 */
@UnstableApi
public final class VistaLaunchActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            Intent incoming = getIntent();
            if (incoming == null
                    || !VistaLaunchContract.ACTION_START_SCREENSAVER.equals(incoming.getAction())) {
                return;
            }
            boolean authorized = VistaLaunchContract.authorizeLaunch(
                    getCallingPackage(),
                    this::isCallingPackageAllowed,
                    incoming.getStringExtra(VistaLaunchContract.EXTRA_LAUNCH_TOKEN),
                    VistaLaunchTokens.shared()::consume);
            if (!authorized) {
                return;
            }
            Bundle sanitized = VistaLaunchContract.sanitizeIncoming(incoming.getExtras(), true);
            Intent target = new Intent(this, VistaPlayerActivity.class);
            target.setPackage(getPackageName());
            target.putExtras(sanitized);
            target.putExtra(VistaLaunchContract.EXTRA_TRUSTED_INTERNAL, true);
            target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            startActivity(target);
        } catch (RuntimeException ignored) {
            // Malformed external parcelables or rejected launches must never crash the trampoline.
        } finally {
            finish();
        }
    }

    private boolean isCallingPackageAllowed(String callingPackage) {
        if (callingPackage == null) {
            return false;
        }
        String ownPackage = getPackageName();
        boolean debugBuild = BuildConfig.DEBUG && BridgeCallerPolicy.isDebugPackage(ownPackage);
        PackageManager pm = getPackageManager();
        return BridgeCallerPolicy.isAllowed(
                debugBuild,
                new String[]{callingPackage},
                pkg -> pm.checkSignatures(ownPackage, pkg) == PackageManager.SIGNATURE_MATCH);
    }
}
