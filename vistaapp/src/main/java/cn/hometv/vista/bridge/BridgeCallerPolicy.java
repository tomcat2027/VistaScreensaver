package cn.hometv.vista.bridge;

import java.util.function.Predicate;

/**
 * Fail-closed caller allowlist for the same-signature Vista bridge.
 *
 * <p>Debug plugins ({@code cn.hometv.vista.debug}) accept only {@code cn.hometv.launcher.debug};
 * release plugins ({@code cn.hometv.vista}) accept only {@code cn.hometv.launcher}. Every package
 * sharing the caller UID must match the expected host package and pass {@code SIGNATURE_MATCH}.
 */
public final class BridgeCallerPolicy {
    public static final String RELEASE_HOST_PACKAGE = "cn.hometv.launcher";
    public static final String DEBUG_HOST_PACKAGE = "cn.hometv.launcher.debug";

    private BridgeCallerPolicy() {
    }

    /** Returns the sole authorized host package for the given plugin build flavor. */
    public static String expectedHostPackage(boolean debugBuild) {
        return debugBuild ? DEBUG_HOST_PACKAGE : RELEASE_HOST_PACKAGE;
    }

    /** Returns {@code true} when {@code packageName} carries the {@code .debug} test suffix. */
    public static boolean isDebugPackage(String packageName) {
        return packageName != null && packageName.endsWith(".debug");
    }

    /**
     * Validates that every package associated with the calling UID equals the expected host
     * package and matches the plugin signing certificate.
     */
    public static boolean isAllowed(
            boolean debugBuild, String[] packages, Predicate<String> signatureMatches) {
        if (packages == null || packages.length == 0 || signatureMatches == null) {
            return false;
        }
        String expected = expectedHostPackage(debugBuild);
        for (String pkg : packages) {
            if (!expected.equals(pkg) || !signatureMatches.test(pkg)) {
                return false;
            }
        }
        return true;
    }
}
