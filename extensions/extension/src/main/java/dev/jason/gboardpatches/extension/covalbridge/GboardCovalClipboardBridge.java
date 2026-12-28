package dev.jason.gboardpatches.extension.covalbridge;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.net.Uri;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.os.PersistableBundle;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Single-anchor clipboard bridge using standard {@link ClipboardManager}.
 *
 * <p>All image transfers use unlink-after-open {@code cacheDir} temp files + read-only
 * {@link ParcelFileDescriptor} (Android 10..17 universal) with strict {@code try/finally close()}
 * discipline, 15 MiB size cap, 5 s IO deadline, and LRU eviction (20 files / 50 MiB).
 */
final class GboardCovalClipboardBridge {
    private static final String TAG = "GboardPatches";
    private static final String LOG_PREFIX = "[coval-bridge-clip] ";
    private static final String EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE";
    private static final String CLIPBOARD_IMAGE_DIR = "clipboard_image";
    private static final String INCOMING_IMAGE_PREFIX = "coval_in_";
    private static final int MAX_INCOMING_FILES = 20;
    private static final long MAX_INCOMING_BYTES = 50L * 1024L * 1024L;
    private static final long ECHO_WINDOW_MS = 3_000L;

    interface OutgoingHandler {
        boolean isPrivacyBlockedForClipboard();

        void runOnBackground(Runnable task);

        void sendLocalText(String text, long timestampMs);

        void sendLocalImage(String mimeType, ParcelFileDescriptor pfd, long sizeBytes, long timestampMs);
    }

    private final Context appContext;
    private final OutgoingHandler outgoingHandler;
    private final ClipboardManager.OnPrimaryClipChangedListener listener;
    private volatile boolean registered;
    private volatile String lastRemoteHash;
    private volatile long lastRemoteHashMonoMs;
    private volatile String cachedFileProviderAuthority;
    private volatile String cachedFileProviderClassName;

    GboardCovalClipboardBridge(Context appContext, OutgoingHandler outgoingHandler) {
        this.appContext = appContext;
        this.outgoingHandler = outgoingHandler;
        this.listener = this::onPrimaryClipChanged;
    }

    synchronized void register() {
        if (registered || appContext == null) {
            return;
        }
        try {
            ClipboardManager cm = appContext.getSystemService(ClipboardManager.class);
            if (cm != null) {
                cm.addPrimaryClipChangedListener(listener);
                registered = true;
            }
        } catch (Throwable failure) {
            Log.w(TAG, LOG_PREFIX + "failed to register clipboard listener", failure);
        }
    }

    synchronized void unregister() {
        if (!registered || appContext == null) {
            return;
        }
        try {
            ClipboardManager cm = appContext.getSystemService(ClipboardManager.class);
            if (cm != null) {
                cm.removePrimaryClipChangedListener(listener);
            }
        } catch (Throwable ignored) {
            // Unregister must never crash IME teardown.
        } finally {
            registered = false;
        }
    }

    private void onPrimaryClipChanged() {
        if (!GboardCovalBridgeSettings.isEnabled(appContext)
                || !GboardCovalBridgeSettings.isClipboardSyncEnabled(appContext)
                || !GboardCovalBridgeSettings.isPaired(appContext)) {
            return;
        }
        if (outgoingHandler.isPrivacyBlockedForClipboard()) {
            return;
        }
        try {
            ClipboardManager cm = appContext.getSystemService(ClipboardManager.class);
            if (cm == null || !cm.hasPrimaryClip()) {
                return;
            }
            ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) {
                return;
            }
            ClipDescription description = clip.getDescription();
            if (isSensitiveOrRemoteOrigin(description)) {
                return;
            }

            ClipData.Item item = clip.getItemAt(0);
            if (item == null) {
                return;
            }

            Uri uri = item.getUri();
            if (uri != null && "content".equalsIgnoreCase(uri.getScheme())) {
                ContentResolver resolver = appContext.getContentResolver();
                String imageMime = resolver != null
                        ? resolveImageMime(resolver, description, uri)
                        : null;
                if (imageMime != null) {
                    final Uri targetUri = uri;
                    final String targetMime = imageMime;
                    outgoingHandler.runOnBackground(
                            () -> handleOutgoingImage(targetUri, targetMime));
                    return;
                }
            }

            CharSequence text = item.coerceToText(appContext);
            if (text == null || text.length() == 0) {
                return;
            }
            if (text.length() > GboardCovalBridgeContract.MAX_CLIPBOARD_TEXT_CHARS) {
                return;
            }
            String textStr = text.toString();
            String hash = GboardCovalBridgeSecurity.sha256Hex(
                    textStr.getBytes(StandardCharsets.UTF_8));
            if (isRecentRemoteEcho(hash)) {
                return;
            }
            outgoingHandler.sendLocalText(textStr, System.currentTimeMillis());
        } catch (Throwable failure) {
            Log.w(TAG, LOG_PREFIX + "outgoing clipboard read failed", failure);
        }
    }

    private void handleOutgoingImage(Uri uri, String mimeType) {
        ContentResolver resolver = appContext.getContentResolver();
        if (resolver == null || mimeType == null) {
            return;
        }

        File tempFile = null;
        ParcelFileDescriptor pfd = null;
        try {
            tempFile = File.createTempFile("coval_out_", ".bin", appContext.getCacheDir());
            long copied = copyUriToFileBounded(
                    resolver,
                    uri,
                    tempFile,
                    GboardCovalBridgeContract.MAX_CLIPBOARD_IMAGE_BYTES,
                    GboardCovalBridgeContract.IMAGE_IO_TIMEOUT_MS);
            if (copied <= 0L) {
                return;
            }
            pfd = ParcelFileDescriptor.open(tempFile, ParcelFileDescriptor.MODE_READ_ONLY);
            // Unlink immediately after opening so the kernel reclaims storage once both sides close.
            //noinspection ResultOfMethodCallIgnored
            tempFile.delete();
            tempFile = null;
            outgoingHandler.sendLocalImage(mimeType, pfd, copied, System.currentTimeMillis());
        } catch (Throwable failure) {
            Log.w(TAG, LOG_PREFIX + "outgoing image transfer failed", failure);
        } finally {
            closeQuietly(pfd);
            if (tempFile != null && tempFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                tempFile.delete();
            }
        }
    }

    boolean applyRemoteTextClip(String text, long clipSeq) {
        if (appContext == null || text == null
                || text.length() > GboardCovalBridgeContract.MAX_CLIPBOARD_TEXT_CHARS) {
            return false;
        }
        try {
            ClipboardManager cm = appContext.getSystemService(ClipboardManager.class);
            if (cm == null) {
                return false;
            }
            String hash = GboardCovalBridgeSecurity.sha256Hex(
                    text.getBytes(StandardCharsets.UTF_8));
            recordRemoteEcho(hash);

            ClipData clip = ClipData.newPlainText("coval", text);
            PersistableBundle extras = new PersistableBundle();
            extras.putLong(GboardCovalBridgeContract.EXTRA_COVAL_ORIGIN_SEQ, clipSeq);
            clip.getDescription().setExtras(extras);
            cm.setPrimaryClip(clip);
            return true;
        } catch (Throwable failure) {
            Log.w(TAG, LOG_PREFIX + "applyRemoteTextClip failed", failure);
            return false;
        }
    }

    Uri writeRemoteImageToCache(ParcelFileDescriptor pfd, String mimeType, long clipSeq) {
        if (appContext == null || pfd == null) {
            closeQuietly(pfd);
            return null;
        }
        File targetFile = null;
        boolean pfdOwnedByStream = false;
        try {
            File imageDir = new File(appContext.getFilesDir(), CLIPBOARD_IMAGE_DIR);
            if (!imageDir.exists() && !imageDir.mkdirs()) {
                return null;
            }
            String ext = extensionForMime(mimeType);
            targetFile = new File(
                    imageDir,
                    INCOMING_IMAGE_PREFIX + System.currentTimeMillis() + "_" + clipSeq + "." + ext);
            pfdOwnedByStream = true;
            long copied = copyPfdToFileBounded(
                    pfd,
                    targetFile,
                    GboardCovalBridgeContract.MAX_CLIPBOARD_IMAGE_BYTES,
                    GboardCovalBridgeContract.IMAGE_IO_TIMEOUT_MS);
            if (copied <= 0L) {
                //noinspection ResultOfMethodCallIgnored
                targetFile.delete();
                return null;
            }
            Uri uri = buildFileProviderUri(targetFile);
            if (uri == null) {
                Log.w(TAG, LOG_PREFIX + "buildFileProviderUri returned null for " + targetFile.getAbsolutePath());
                if (!targetFile.delete()) {
                    Log.w(TAG, LOG_PREFIX + "failed to delete unmapped clipboard image: " + targetFile.getAbsolutePath());
                }
                return null;
            }
            evictIncomingImagesLru(imageDir, targetFile);
            return uri;
        } catch (Throwable failure) {
            Log.w(TAG, LOG_PREFIX + "writeRemoteImageToCache failed", failure);
            if (targetFile != null && targetFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                targetFile.delete();
            }
            return null;
        } finally {
            if (!pfdOwnedByStream) {
                closeQuietly(pfd);
            }
        }
    }

    boolean applyRemoteImageClip(ParcelFileDescriptor pfd, String mimeType, long clipSeq) {
        Uri uri = writeRemoteImageToCache(pfd, mimeType, clipSeq);
        if (uri == null) {
            return false;
        }
        try {
            ClipboardManager cm = appContext.getSystemService(ClipboardManager.class);
            if (cm == null) {
                return false;
            }
            String safeMime = (mimeType != null && mimeType.startsWith("image/"))
                    ? mimeType : "image/png";
            ClipDescription description = new ClipDescription("coval_image", new String[]{safeMime});
            PersistableBundle extras = new PersistableBundle();
            extras.putLong(GboardCovalBridgeContract.EXTRA_COVAL_ORIGIN_SEQ, clipSeq);
            description.setExtras(extras);
            ClipData clip = new ClipData(description, new ClipData.Item(uri));
            cm.setPrimaryClip(clip);
            return true;
        } catch (Throwable failure) {
            Log.w(TAG, LOG_PREFIX + "applyRemoteImageClip failed", failure);
            return false;
        }
    }

    private Uri buildFileProviderUri(File file) {
        String authority = resolveFileProviderAuthority();
        if (authority == null) {
            return null;
        }
        String providerClassName = cachedFileProviderClassName;
        if (providerClassName != null) {
            Uri uri = invokeGetUriForFileHierarchy(providerClassName, authority, file);
            if (uri != null) {
                return uri;
            }
        }
        String[] providerClasses = new String[]{
                "androidx.core.content.FileProvider",
                "android.support.v4.content.FileProvider"
        };
        for (String className : providerClasses) {
            Uri uri = invokeGetUriForFileHierarchy(className, authority, file);
            if (uri != null) {
                return uri;
            }
        }
        return null;
    }

    private Uri invokeGetUriForFileHierarchy(String className, String authority, File file) {
        Class<?> current;
        try {
            current = Class.forName(className, false, appContext.getClassLoader());
        } catch (Throwable ignored) {
            return null;
        }
        while (current != null && current != Object.class) {
            Method target = findGetUriForFileMethod(current);
            if (target != null) {
                try {
                    target.setAccessible(true);
                    Object result = target.invoke(null, appContext, authority, file);
                    if (result instanceof Uri uri) {
                        return uri;
                    }
                } catch (InvocationTargetException e) {
                    Throwable cause = e.getCause() != null ? e.getCause() : e;
                    Log.w(
                            TAG,
                            LOG_PREFIX + "FileProvider getUriForFile failed on "
                                    + current.getName() + " for authority=" + authority,
                            cause);
                } catch (Throwable failure) {
                    Log.w(
                            TAG,
                            LOG_PREFIX + "FileProvider reflection failed on "
                                    + current.getName() + " for authority=" + authority,
                            failure);
                }
            }
            current = current.getSuperclass();
        }
        return null;
    }

    private static Method findGetUriForFileMethod(Class<?> clazz) {
        try {
            Method exact = clazz.getDeclaredMethod(
                    "getUriForFile", Context.class, String.class, File.class);
            if (Modifier.isStatic(exact.getModifiers()) && exact.getReturnType() == Uri.class) {
                return exact;
            }
        } catch (NoSuchMethodException ignored) {
            // Fall through to signature scan for R8-obfuscated method names.
        }
        Method nonPublicMatch = null;
        for (Method method : clazz.getDeclaredMethods()) {
            if (method.isSynthetic()
                    || method.isBridge()
                    || !Modifier.isStatic(method.getModifiers())
                    || method.getReturnType() != Uri.class) {
                continue;
            }
            Class<?>[] params = method.getParameterTypes();
            if (params.length == 3
                    && params[0] == Context.class
                    && params[1] == String.class
                    && params[2] == File.class) {
                if (Modifier.isPublic(method.getModifiers())) {
                    return method;
                }
                if (nonPublicMatch == null) {
                    nonPublicMatch = method;
                }
            }
        }
        return nonPublicMatch;
    }

    private String resolveFileProviderAuthority() {
        String cached = cachedFileProviderAuthority;
        if (cached != null) {
            return cached;
        }
        try {
            PackageManager pm = appContext.getPackageManager();
            if (pm == null) {
                return null;
            }
            List<ProviderInfo> providers = pm.queryContentProviders(
                    appContext.getPackageName(),
                    appContext.getApplicationInfo().uid,
                    0);
            if (providers == null) {
                return null;
            }
            String exactAuthority = appContext.getPackageName() + ".fileprovider";
            ProviderInfo preferred = null;
            ProviderInfo fallback = null;
            for (ProviderInfo provider : providers) {
                if (provider == null || provider.authority == null) {
                    continue;
                }
                if (exactAuthority.equals(provider.authority)) {
                    preferred = provider;
                    break;
                }
                if (provider.name != null && provider.name.contains("FileProvider")) {
                    String lowerAuth = provider.authority.toLowerCase(Locale.US);
                    if (lowerAuth.contains("swissarmyknife") || lowerAuth.contains("inputaction")) {
                        continue;
                    }
                    if (preferred == null && lowerAuth.endsWith(".fileprovider")) {
                        preferred = provider;
                    } else if (fallback == null) {
                        fallback = provider;
                    }
                }
            }
            ProviderInfo chosen = preferred != null ? preferred : fallback;
            if (chosen != null) {
                cachedFileProviderClassName = chosen.name;
                cachedFileProviderAuthority = chosen.authority;
                return chosen.authority;
            }
            return null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean isSensitiveOrRemoteOrigin(ClipDescription description) {
        if (description == null) {
            return false;
        }
        PersistableBundle extras = description.getExtras();
        if (extras == null) {
            return false;
        }
        if (extras.containsKey(GboardCovalBridgeContract.EXTRA_COVAL_ORIGIN_SEQ)) {
            return true;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && extras.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false)) {
            return true;
        }
        return extras.getBoolean(EXTRA_IS_SENSITIVE, false);
    }


    private static String resolveImageMime(
            ContentResolver resolver, ClipDescription description, Uri uri) {
        if (description != null) {
            for (int i = 0; i < description.getMimeTypeCount(); i++) {
                String mime = description.getMimeType(i);
                if (mime != null && mime.startsWith("image/")) {
                    return mime;
                }
            }
        }
        String resolved = resolver.getType(uri);
        return (resolved != null && resolved.startsWith("image/")) ? resolved : null;
    }

    private static String extensionForMime(String mimeType) {
        if (mimeType == null) {
            return "png";
        }
        String lower = mimeType.toLowerCase(Locale.US);
        if (lower.contains("jpeg") || lower.contains("jpg")) {
            return "jpg";
        }
        if (lower.contains("webp")) {
            return "webp";
        }
        if (lower.contains("gif")) {
            return "gif";
        }
        return "png";
    }

    private static long copyUriToFileBounded(
            ContentResolver resolver, Uri uri, File dest, long maxBytes, long timeoutMs)
            throws IOException {
        try (InputStream in = resolver.openInputStream(uri);
             OutputStream out = new FileOutputStream(dest)) {
            if (in == null) {
                return -1L;
            }
            return copyStreamBounded(in, out, maxBytes, timeoutMs);
        }
    }

    private static long copyPfdToFileBounded(
            ParcelFileDescriptor pfd, File dest, long maxBytes, long timeoutMs)
            throws IOException {
        try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(pfd);
             OutputStream out = new FileOutputStream(dest)) {
            return copyStreamBounded(in, out, maxBytes, timeoutMs);
        }
    }

    private static long copyStreamBounded(
            InputStream in, OutputStream out, long maxBytes, long timeoutMs) throws IOException {
        byte[] buffer = new byte[16 * 1024];
        long total = 0L;
        long deadline = SystemClock.elapsedRealtime() + timeoutMs;
        int read;
        while ((read = in.read(buffer)) != -1) {
            if (SystemClock.elapsedRealtime() > deadline) {
                throw new IOException("Clipboard image IO timeout");
            }
            total += read;
            if (total > maxBytes) {
                throw new IOException("Clipboard image exceeds 15 MiB limit");
            }
            out.write(buffer, 0, read);
        }
        out.flush();
        return total;
    }

    private static void evictIncomingImagesLru(File imageDir, File protectedFile) {
        File[] files = imageDir.listFiles(
                (dir, name) -> name != null && name.startsWith(INCOMING_IMAGE_PREFIX));
        if (files == null || files.length == 0) {
            return;
        }
        Arrays.sort(files, Comparator.comparingLong(File::lastModified));
        long totalBytes = 0L;
        for (File f : files) {
            totalBytes += f.length();
        }
        int remaining = files.length;
        for (File f : files) {
            if (remaining <= MAX_INCOMING_FILES && totalBytes <= MAX_INCOMING_BYTES) {
                break;
            }
            if (f.equals(protectedFile)) {
                continue;
            }
            long len = f.length();
            if (f.delete()) {
                totalBytes -= len;
                remaining--;
            }
        }
    }

    private void recordRemoteEcho(String hash) {
        if (hash != null) {
            lastRemoteHash = hash;
            lastRemoteHashMonoMs = SystemClock.elapsedRealtime();
        }
    }

    private boolean isRecentRemoteEcho(String hash) {
        if (hash == null || lastRemoteHash == null) {
            return false;
        }
        long elapsed = SystemClock.elapsedRealtime() - lastRemoteHashMonoMs;
        return elapsed >= 0L && elapsed <= ECHO_WINDOW_MS && hash.equals(lastRemoteHash);
    }

    static void closeQuietly(ParcelFileDescriptor pfd) {
        if (pfd != null) {
            try {
                pfd.close();
            } catch (Throwable ignored) {
                // Never propagate close errors.
            }
        }
    }
}
