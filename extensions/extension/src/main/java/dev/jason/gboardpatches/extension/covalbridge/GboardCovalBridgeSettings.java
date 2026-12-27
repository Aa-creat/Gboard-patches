package dev.jason.gboardpatches.extension.covalbridge;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Persistent settings and pinned pairing credentials for Coval Synergy Bridge.
 */
public final class GboardCovalBridgeSettings {
    static final String PREFS_NAME = "gboard_coval_bridge_prefs";
    static final String KEY_ENABLED = "coval_bridge_enabled";
    static final String KEY_CLIPBOARD_SYNC_ENABLED = "coval_bridge_clipboard_sync_enabled";
    static final String KEY_ALLOW_PASSWORD_BLIND_TYPING = "coval_bridge_allow_password_blind_typing";
    static final String KEY_DENYLIST_PACKAGES = "coval_bridge_denylist_packages";
    static final String KEY_PINNED_PACKAGE = "coval_bridge_pinned_package";
    static final String KEY_PINNED_CERT_SHA256 = "coval_bridge_pinned_cert_sha256";
    static final String KEY_PAIRED_AT_MS = "coval_bridge_paired_at_ms";

    private GboardCovalBridgeSettings() {
    }

    private static SharedPreferences prefs(Context context) {
        Context app = context.getApplicationContext();
        Context safe = app != null ? app : context;
        return safe.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static boolean isEnabled(Context context) {
        if (context == null) {
            return false;
        }
        try {
            return prefs(context).getBoolean(KEY_ENABLED, true);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void setEnabled(Context context, boolean enabled) {
        if (context == null) {
            return;
        }
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply();
    }

    public static boolean isClipboardSyncEnabled(Context context) {
        if (context == null) {
            return false;
        }
        try {
            return prefs(context).getBoolean(KEY_CLIPBOARD_SYNC_ENABLED, true);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void setClipboardSyncEnabled(Context context, boolean enabled) {
        if (context == null) {
            return;
        }
        prefs(context).edit().putBoolean(KEY_CLIPBOARD_SYNC_ENABLED, enabled).apply();
    }

    public static boolean isPasswordBlindTypingAllowed(Context context) {
        if (context == null) {
            return false;
        }
        try {
            return prefs(context).getBoolean(KEY_ALLOW_PASSWORD_BLIND_TYPING, false);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void setPasswordBlindTypingAllowed(Context context, boolean allowed) {
        if (context == null) {
            return;
        }
        prefs(context).edit().putBoolean(KEY_ALLOW_PASSWORD_BLIND_TYPING, allowed).apply();
    }

    public static String getDenylistRaw(Context context) {
        if (context == null) {
            return "";
        }
        try {
            String raw = prefs(context).getString(KEY_DENYLIST_PACKAGES, "");
            return raw == null ? "" : raw;
        } catch (Throwable ignored) {
            return "";
        }
    }

    public static void setDenylistRaw(Context context, String raw) {
        if (context == null) {
            return;
        }
        String normalized = raw == null ? "" : raw.trim();
        prefs(context).edit().putString(KEY_DENYLIST_PACKAGES, normalized).apply();
    }

    public static Set<String> getDenylistPackages(Context context) {
        String raw = getDenylistRaw(context);
        if (raw.isEmpty()) {
            return Collections.emptySet();
        }
        Set<String> result = new LinkedHashSet<>();
        String[] parts = raw.split("[,;\\s]+");
        for (String part : parts) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                result.add(trimmed);
            }
        }
        return Collections.unmodifiableSet(result);
    }

    public static boolean isPackageDenied(Context context, String packageName) {
        if (context == null || packageName == null || packageName.isEmpty()) {
            return false;
        }
        return getDenylistPackages(context).contains(packageName);
    }

    public static String getPinnedPackage(Context context) {
        if (context == null) {
            return null;
        }
        try {
            String pkg = prefs(context).getString(KEY_PINNED_PACKAGE, null);
            return (pkg == null || pkg.isEmpty()) ? null : pkg;
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static String getPinnedCertSha256(Context context) {
        if (context == null) {
            return null;
        }
        try {
            String sha = prefs(context).getString(KEY_PINNED_CERT_SHA256, null);
            return (sha == null || sha.isEmpty()) ? null : sha.toLowerCase(Locale.US);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static boolean isPaired(Context context) {
        String pkg = getPinnedPackage(context);
        String sha = getPinnedCertSha256(context);
        return pkg != null && !pkg.isEmpty() && sha != null && sha.length() == 64;
    }

    public static boolean savePairing(Context context, String packageName, String certSha256) {
        if (context == null || packageName == null || packageName.isEmpty()
                || certSha256 == null || certSha256.length() != 64) {
            return false;
        }
        String normalizedSha = certSha256.toLowerCase(Locale.US);
        return prefs(context).edit()
                .putString(KEY_PINNED_PACKAGE, packageName)
                .putString(KEY_PINNED_CERT_SHA256, normalizedSha)
                .putLong(KEY_PAIRED_AT_MS, System.currentTimeMillis())
                .commit();
    }

    public static void clearPairing(Context context) {
        if (context == null) {
            return;
        }
        prefs(context).edit()
                .remove(KEY_PINNED_PACKAGE)
                .remove(KEY_PINNED_CERT_SHA256)
                .remove(KEY_PAIRED_AT_MS)
                .commit();
    }

    public static String formatShortFingerprint(String sha256) {
        if (sha256 == null || sha256.length() < 12) {
            return "";
        }
        String upper = sha256.toUpperCase(Locale.US);
        return upper.substring(0, 6) + "…" + upper.substring(upper.length() - 6);
    }
}
