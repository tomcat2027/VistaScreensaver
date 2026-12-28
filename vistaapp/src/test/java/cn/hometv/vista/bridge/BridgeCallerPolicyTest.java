package cn.hometv.vista.bridge;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class BridgeCallerPolicyTest {
    @Test
    public void releaseAllowsOnlySameSignedReleaseLauncher() {
        assertEquals("cn.hometv.launcher", BridgeCallerPolicy.expectedHostPackage(false));
        assertTrue(BridgeCallerPolicy.isAllowed(
                false,
                new String[]{"cn.hometv.launcher"},
                pkg -> "cn.hometv.launcher".equals(pkg)));
        assertFalse(BridgeCallerPolicy.isAllowed(
                false,
                new String[]{"cn.hometv.launcher.debug"},
                pkg -> true));
    }

    @Test
    public void debugAllowsOnlySameSignedDebugLauncher() {
        assertEquals("cn.hometv.launcher.debug", BridgeCallerPolicy.expectedHostPackage(true));
        assertTrue(BridgeCallerPolicy.isAllowed(
                true,
                new String[]{"cn.hometv.launcher.debug"},
                pkg -> "cn.hometv.launcher.debug".equals(pkg)));
        assertFalse(BridgeCallerPolicy.isAllowed(
                true,
                new String[]{"cn.hometv.launcher"},
                pkg -> true));
    }

    @Test
    public void rejectsForeignPackagesMismatchedSignaturesAndSharedUidMixedPackages() {
        assertFalse(BridgeCallerPolicy.isAllowed(
                false,
                new String[]{"com.example.attacker"},
                pkg -> true));
        assertFalse(BridgeCallerPolicy.isAllowed(
                false,
                new String[]{"cn.hometv.launcher"},
                pkg -> false));
        assertFalse(BridgeCallerPolicy.isAllowed(
                false,
                new String[]{"cn.hometv.launcher", "com.example.shared"},
                pkg -> true));
        assertFalse(BridgeCallerPolicy.isAllowed(false, null, pkg -> true));
        assertFalse(BridgeCallerPolicy.isAllowed(false, new String[0], pkg -> true));
        assertFalse(BridgeCallerPolicy.isAllowed(
                false,
                new String[]{"cn.hometv.launcher"},
                null));
    }

    @Test
    public void debugPackageDetectionMatchesSuffix() {
        assertTrue(BridgeCallerPolicy.isDebugPackage("cn.hometv.vista.debug"));
        assertFalse(BridgeCallerPolicy.isDebugPackage("cn.hometv.vista"));
        assertFalse(BridgeCallerPolicy.isDebugPackage(null));
    }
}
