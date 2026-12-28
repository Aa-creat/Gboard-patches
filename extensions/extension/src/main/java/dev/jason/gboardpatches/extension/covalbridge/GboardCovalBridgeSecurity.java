package dev.jason.gboardpatches.extension.covalbridge;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.os.Build;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Locale;

/**
 * Cryptographic and Binder UID/certificate pinning verification for Coval Synergy Bridge.
 */
public final class GboardCovalBridgeSecurity {
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final byte[] SAS_DOMAIN_SEPARATOR =
            "coval-bridge-sas-v1".getBytes(StandardCharsets.UTF_8);

    private GboardCovalBridgeSecurity() {
    }

    public static byte[] generateNonce() {
        byte[] nonce = new byte[16];
        SECURE_RANDOM.nextBytes(nonce);
        return nonce;
    }

    /**
     * Computes a deterministic 4-digit SAS code (0000..9999) from clientNonce, hostNonce,
     * and the verified single-signer SHA-256 certificate fingerprint of Coval.
     */
    public static String computeSas4Digits(
            byte[] clientNonce, byte[] hostNonce, String covalCertSha256) {
        if (clientNonce == null || clientNonce.length == 0
                || hostNonce == null || hostNonce.length == 0
                || covalCertSha256 == null || covalCertSha256.isEmpty()) {
            return null;
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(SAS_DOMAIN_SEPARATOR);
            digest.update(clientNonce);
            digest.update(hostNonce);
            digest.update(covalCertSha256.toLowerCase(Locale.US).getBytes(StandardCharsets.UTF_8));
            byte[] hash = digest.digest();
            int value = ((hash[0] & 0x7F) << 24)
                    | ((hash[1] & 0xFF) << 16)
                    | ((hash[2] & 0xFF) << 8)
                    | (hash[3] & 0xFF);
            return String.format(Locale.US, "%04d", value % 10000);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * Resolves the lowercase hex SHA-256 certificate fingerprint for a package.
     * Rejects packages with multiple signers (fail-closed).
     */
    @SuppressWarnings("deprecation")
    public static String getSingleSignerCertSha256(Context context, String packageName) {
        if (context == null || packageName == null || packageName.isEmpty()) {
            return null;
        }
        try {
            PackageManager pm = context.getPackageManager();
            if (pm == null) {
                return null;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageInfo info = pm.getPackageInfo(
                        packageName, PackageManager.GET_SIGNING_CERTIFICATES);
                SigningInfo signingInfo = info != null ? info.signingInfo : null;
                if (signingInfo == null || signingInfo.hasMultipleSigners()) {
                    return null;
                }
                Signature[] signers = signingInfo.getApkContentsSigners();
                if (signers == null || signers.length != 1 || signers[0] == null) {
                    return null;
                }
                return sha256Hex(signers[0].toByteArray());
            } else {
                PackageInfo info = pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES);
                Signature[] signatures = info != null ? info.signatures : null;
                if (signatures == null || signatures.length != 1 || signatures[0] == null) {
                    return null;
                }
                return sha256Hex(signatures[0].toByteArray());
            }
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * Outbound verification: confirms the pinned Coval package is currently installed AND its
     * live single-signer certificate SHA-256 still matches the pinned fingerprint.
     */
    public static boolean verifyPinnedHostInstalled(Context context) {
        if (context == null) {
            return false;
        }
        String pinnedPackage = GboardCovalBridgeSettings.getPinnedPackage(context);
        String pinnedCert = GboardCovalBridgeSettings.getPinnedCertSha256(context);
        if (pinnedPackage == null || pinnedCert == null || pinnedCert.length() != 64) {
            return false;
        }
        String liveCert = getSingleSignerCertSha256(context, pinnedPackage);
        return liveCert != null && constantTimeEquals(liveCert, pinnedCert);
    }

    /**
     * Returns true when a paired Coval package is installed with a different signer than pinned
     * (indicating uninstall + re-sign/replacement).
     */
    public static boolean isPinnedHostCertMismatched(Context context) {
        if (context == null) {
            return false;
        }
        String pinnedPackage = GboardCovalBridgeSettings.getPinnedPackage(context);
        String pinnedCert = GboardCovalBridgeSettings.getPinnedCertSha256(context);
        if (pinnedPackage == null || pinnedCert == null || pinnedCert.length() != 64) {
            return false;
        }
        String liveCert = getSingleSignerCertSha256(context, pinnedPackage);
        return liveCert != null && !constantTimeEquals(liveCert, pinnedCert);
    }

    /**
     * Gatekeeper verification: confirms {@code callingUid} resolves to the pinned Coval package
     * AND its live single-signer certificate SHA-256 matches the pinned fingerprint.
     */
    public static boolean verifyCallingUidPinned(Context context, int callingUid) {
        if (context == null || callingUid < 0) {
            return false;
        }
        String pinnedPackage = GboardCovalBridgeSettings.getPinnedPackage(context);
        String pinnedCert = GboardCovalBridgeSettings.getPinnedCertSha256(context);
        if (pinnedPackage == null || pinnedCert == null) {
            return false;
        }
        return verifyCallingUidMatches(context, callingUid, pinnedPackage, pinnedCert);
    }

    /**
     * Verifies {@code callingUid} owns {@code expectedPackage} and matches {@code expectedCertSha256}.
     */
    public static boolean verifyCallingUidMatches(
            Context context, int callingUid, String expectedPackage, String expectedCertSha256) {
        if (context == null || callingUid < 0
                || expectedPackage == null || expectedPackage.isEmpty()
                || expectedCertSha256 == null || expectedCertSha256.length() != 64) {
            return false;
        }
        try {
            PackageManager pm = context.getPackageManager();
            if (pm == null) {
                return false;
            }
            String[] packages = pm.getPackagesForUid(callingUid);
            if (packages == null || packages.length == 0) {
                return false;
            }
            boolean packageMatches = false;
            for (String pkg : packages) {
                if (expectedPackage.equals(pkg)) {
                    packageMatches = true;
                    break;
                }
            }
            if (!packageMatches) {
                return false;
            }
            String liveCert = getSingleSignerCertSha256(context, expectedPackage);
            return liveCert != null && constantTimeEquals(liveCert, expectedCertSha256);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static String sha256Hex(byte[] bytes) {
        if (bytes == null) {
            return null;
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(bytes);
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(String.format(Locale.US, "%02x", b & 0xFF));
            }
            return sb.toString();
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null || a.length() != b.length()) {
            return false;
        }
        int diff = 0;
        for (int i = 0; i < a.length(); i++) {
            diff |= a.charAt(i) ^ b.charAt(i);
        }
        return diff == 0;
    }
}
