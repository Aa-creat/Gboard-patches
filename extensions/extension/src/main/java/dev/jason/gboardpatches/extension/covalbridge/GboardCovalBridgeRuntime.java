package dev.jason.gboardpatches.extension.covalbridge;

import android.app.KeyguardManager;
import android.content.ClipDescription;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.inputmethodservice.InputMethodService;
import android.net.Uri;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.os.SystemClock;
import android.text.InputType;
import android.util.Log;
import android.view.KeyEvent;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputContentInfo;
import android.widget.Toast;

import java.lang.ref.WeakReference;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import dev.jason.gboardpatches.extension.manualincognito.GboardManualIncognitoRuntime;
import dev.jason.gboardpatches.extension.settings.GboardPatchesFeatureAvailability;

/**
 * Core runtime for the zero-network Coval Synergy Bridge inside Gboard.
 *
 * <p>Bound-client-only architecture: Gboard exposes zero exported components and binds exclusively
 * to {@code dev.coval.app/.ime.CovalGboardBridgeService} over Android Binder.
 */
public final class GboardCovalBridgeRuntime {
    private static final String TAG = "GboardPatches";
    private static final String LOG_PREFIX = "[coval-bridge] ";
    private static final long[] BINDING_DIED_BACKOFF_MS = new long[]{5_000L, 30_000L, 300_000L};
    private static final int IO_QUEUE_CAPACITY = 8;

    private static final Object LOCK = new Object();
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    private static volatile Context appContext;
    private static volatile WeakReference<InputMethodService> activeServiceRef =
            new WeakReference<>(null);
    private static volatile EditorInfo activeEditorInfo;
    private static volatile boolean inputActive;
    private static volatile IBinder remoteHost;
    private static volatile boolean bound;
    private static volatile int negotiatedProtoVersion;
    private static volatile long hideSoftInputUntilMonoMs;
    private static volatile String lastPairingSas;

    private static final long PAIRING_TIMEOUT_MS = 65_000L;

    private static final AtomicInteger bindingDiedAttempts = new AtomicInteger(0);
    private static final AtomicLong nextBindAllowedMonoMs = new AtomicLong(0L);
    private static final AtomicBoolean pairingInFlight = new AtomicBoolean(false);
    private static final AtomicLong pairingStartedMonoMs = new AtomicLong(0L);

    private static GboardCovalClipboardBridge clipboardBridge;
    private static ExecutorService ioExecutor;

    private static final CallbackStub CALLBACK_STUB = new CallbackStub();

    private static final ServiceConnection SERVICE_CONNECTION = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            remoteHost = service;
            bindingDiedAttempts.set(0);
            nextBindAllowedMonoMs.set(0L);
            enqueueIo(() -> performHandshakeAndRegister(service));
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            // Let AMS auto-reconnect on temporary process restart; clear active remote handle.
            remoteHost = null;
            negotiatedProtoVersion = 0;
            hideSoftInputUntilMonoMs = 0L;
            clearPairingInFlight();
        }

        @Override
        public void onBindingDied(ComponentName name) {
            remoteHost = null;
            negotiatedProtoVersion = 0;
            hideSoftInputUntilMonoMs = 0L;
            clearPairingInFlight();
            unbindQuietly();
            int attempt = bindingDiedAttempts.getAndIncrement();
            if (attempt < BINDING_DIED_BACKOFF_MS.length) {
                nextBindAllowedMonoMs.set(
                        SystemClock.elapsedRealtime() + BINDING_DIED_BACKOFF_MS[attempt]);
            } else {
                nextBindAllowedMonoMs.set(Long.MAX_VALUE);
            }
        }

        @Override
        public void onNullBinding(ComponentName name) {
            remoteHost = null;
            negotiatedProtoVersion = 0;
            unbindQuietly();
        }
    };

    private GboardCovalBridgeRuntime() {
    }

    // -------------------------------------------------------------------------
    // Lifecycle entry points invoked from RuntimeAbi
    // -------------------------------------------------------------------------

    public static void onInputStarting(Object inputMethodService, EditorInfo editorInfo) {
        try {
            if (!(inputMethodService instanceof InputMethodService service)) {
                return;
            }
            ensureInitialized(service);
            activeServiceRef = new WeakReference<>(service);
            activeEditorInfo = editorInfo;
            inputActive = true;

            Context ctx = appContext;
            if (!isFeatureActive(ctx)) {
                return;
            }
            if (GboardCovalBridgeSettings.isPaired(ctx)) {
                maybeBindIfAllowed(ctx, false);
                enqueueReportImeState(true, editorInfo);
            }
        } catch (Throwable failure) {
            Log.w(TAG, LOG_PREFIX + "onInputStarting failed", failure);
        }
    }

    public static void onInputViewStarting(Object inputMethodService, EditorInfo editorInfo) {
        try {
            if (!(inputMethodService instanceof InputMethodService service)) {
                return;
            }
            ensureInitialized(service);
            activeServiceRef = new WeakReference<>(service);
            if (editorInfo != null) {
                activeEditorInfo = editorInfo;
            }
            inputActive = true;
            if (isHideSoftInputLeaseActive()) {
                service.requestHideSelf(0);
            }
        } catch (Throwable failure) {
            Log.w(TAG, LOG_PREFIX + "onInputViewStarting failed", failure);
        }
    }

    public static void onInputFinishing(Object inputMethodService) {
        try {
            inputActive = false;
            activeEditorInfo = null;
            enqueueReportImeState(false, null);
        } catch (Throwable failure) {
            Log.w(TAG, LOG_PREFIX + "onInputFinishing failed", failure);
        }
    }

    public static void onInputViewFinishing(Object inputMethodService) {
        try {
            if (!inputActive) {
                hideSoftInputUntilMonoMs = 0L;
            }
        } catch (Throwable ignored) {
        }
    }

    public static void onInputWindowHidden(Object inputMethodService) {
        try {
            if (!inputActive) {
                enqueueReportImeState(false, null);
            }
        } catch (Throwable ignored) {
        }
    }

    public static void onServiceDestroy(Object inputMethodService) {
        try {
            inputActive = false;
            activeEditorInfo = null;
            hideSoftInputUntilMonoMs = 0L;
            activeServiceRef = new WeakReference<>(null);
            synchronized (LOCK) {
                if (clipboardBridge != null) {
                    clipboardBridge.unregister();
                }
            }
            unbindQuietly();
        } catch (Throwable ignored) {
        }
    }

    public static boolean shouldShowInputView(boolean stockResult) {
        if (!stockResult) {
            return false;
        }
        return !isHideSoftInputLeaseActive();
    }

    // -------------------------------------------------------------------------
    // Public status & UI triggers (4-grid Access Point + Mod Settings)
    // -------------------------------------------------------------------------

    public static boolean isConnected() {
        return remoteHost != null && remoteHost.isBinderAlive() && negotiatedProtoVersion > 0;
    }

    public static String getLastPairingSas() {
        return lastPairingSas;
    }

    public static void resetBackoffAndReconnect(Context context) {
        if (context == null) {
            return;
        }
        ensureInitialized(context);
        bindingDiedAttempts.set(0);
        nextBindAllowedMonoMs.set(0L);
        if (isFeatureActive(appContext) && GboardCovalBridgeSettings.isPaired(appContext)) {
            maybeBindIfAllowed(appContext, true);
        }
    }

    public static void notifyConnectedStatus(Context context) {
        if (context == null) {
            return;
        }
        ensureInitialized(context);
        showToast(appContext, "Coval Synergy Bridge connected");
    }

    public static void disconnectAndUnpair(Context context) {
        if (context == null) {
            return;
        }
        ensureInitialized(context);
        IBinder host = remoteHost;
        if (host != null) {
            enqueueIo(() -> sendUnpair(host));
        }
        GboardCovalBridgeSettings.clearPairing(appContext);
        hideSoftInputUntilMonoMs = 0L;
        lastPairingSas = null;
        clearPairingInFlight();
        unbindQuietly();
    }

    private static void clearPairingInFlight() {
        pairingInFlight.set(false);
        pairingStartedMonoMs.set(0L);
    }

    /**
     * Initiates the zero-self-approval two-tap pairing handshake with Coval.
     *
     * <p>Gboard generates a fresh nonce, calls {@code TX_PAIR_HANDSHAKE} with an
     * {@code IPairResultCallback} Binder, and displays the 4-digit SAS code. Coval owns the
     * foreground user confirmation button and invokes {@code onPairApproved} only after an explicit
     * user tap inside Coval.
     */
    public static void triggerPairingFromUi(Context context) {
        if (context == null) {
            return;
        }
        ensureInitialized(context);
        Context ctx = appContext;
        if (!isFeatureActive(ctx)) {
            showToast(ctx, "Coval Synergy Bridge is disabled");
            return;
        }
        String covalCert = GboardCovalBridgeSecurity.getSingleSignerCertSha256(
                ctx, GboardCovalBridgeContract.COVAL_PACKAGE_NAME);
        if (covalCert == null) {
            showToast(ctx, "Coval app (dev.coval.app) not installed or invalid signature");
            return;
        }
        long nowMono = SystemClock.elapsedRealtime();
        long startedAt = pairingStartedMonoMs.get();
        if (pairingInFlight.get() && startedAt > 0L && (nowMono - startedAt) >= PAIRING_TIMEOUT_MS) {
            clearPairingInFlight();
        }
        if (!pairingInFlight.compareAndSet(false, true)) {
            String sas = lastPairingSas;
            if (sas != null) {
                commitPairingCodeToCovalEditorIfFocused(sas);
                showToast(ctx, "Coval pairing code: " + sas + " — confirm in Coval");
            } else {
                showToast(ctx, "Coval pairing already in progress");
            }
            return;
        }
        pairingStartedMonoMs.set(nowMono);

        bindingDiedAttempts.set(0);
        nextBindAllowedMonoMs.set(0L);
        maybeBindIfAllowed(ctx, true);

        enqueueIo(() -> {
            boolean awaitingApproval = false;
            try {
                IBinder host = waitForHostBinder(2_500L);
                if (host == null) {
                    showToast(ctx, "Unable to reach Coval service. Open Coval pairing screen first.");
                    return;
                }
                byte[] clientNonce = GboardCovalBridgeSecurity.generateNonce();
                PairResultCallbackStub pairCallback = new PairResultCallbackStub(ctx, covalCert);

                Parcel data = Parcel.obtain();
                Parcel reply = Parcel.obtain();
                try {
                    data.writeInterfaceToken(GboardCovalBridgeContract.DESCRIPTOR_HOST);
                    data.writeInt(GboardCovalBridgeContract.PROTO_VERSION);
                    data.writeString(ctx.getPackageName());
                    data.writeByteArray(clientNonce);
                    data.writeStrongBinder(pairCallback);
                    if (!host.transact(GboardCovalBridgeContract.TX_PAIR_HANDSHAKE, data, reply, 0)) {
                        showToast(ctx, "Coval pairing handshake failed");
                        return;
                    }
                    reply.readException();
                    int status = reply.readInt();
                    byte[] hostNonce = reply.createByteArray();
                    if (status != GboardCovalBridgeContract.STATUS_OK || hostNonce == null) {
                        showToast(ctx, "Open Coval pairing screen and try again");
                        return;
                    }
                    String sas = GboardCovalBridgeSecurity.computeSas4Digits(
                            clientNonce, hostNonce, covalCert);
                    lastPairingSas = sas;
                    awaitingApproval = true;
                    if (sas != null) {
                        commitPairingCodeToCovalEditorIfFocused(sas);
                        showToast(ctx, "Coval pairing code: " + sas + " — confirm in Coval");
                    }
                } finally {
                    data.recycle();
                    reply.recycle();
                }
            } catch (Throwable failure) {
                Log.w(TAG, LOG_PREFIX + "pairing handshake failed", failure);
                showToast(ctx, "Coval pairing failed");
            } finally {
                if (!awaitingApproval) {
                    clearPairingInFlight();
                }
            }
        });
    }

    // -------------------------------------------------------------------------
    // Internal initialization & Binder client plumbing
    // -------------------------------------------------------------------------

    private static void ensureInitialized(Context context) {
        if (context == null) {
            return;
        }
        synchronized (LOCK) {
            if (appContext == null) {
                Context app = context.getApplicationContext();
                appContext = app != null ? app : context;
            }
            if (ioExecutor == null) {
                ioExecutor = new ThreadPoolExecutor(
                        1,
                        1,
                        30L,
                        TimeUnit.SECONDS,
                        new ArrayBlockingQueue<>(IO_QUEUE_CAPACITY),
                        runnable -> {
                            Thread thread = new Thread(runnable, "CovalBridgeIo");
                            thread.setDaemon(true);
                            return thread;
                        },
                        (rejected, executor) -> {
                            if (executor.isShutdown()) {
                                releaseIfResourceRunnable(rejected);
                                return;
                            }
                            Runnable dropped = executor.getQueue().poll();
                            releaseIfResourceRunnable(dropped);
                            if (!executor.getQueue().offer(rejected)) {
                                releaseIfResourceRunnable(rejected);
                            }
                        });
            }
            if (clipboardBridge == null) {
                clipboardBridge = new GboardCovalClipboardBridge(
                        appContext,
                        new GboardCovalClipboardBridge.OutgoingHandler() {
                            @Override
                            public boolean isPrivacyBlockedForClipboard() {
                                return isPrivacyGateBlocked(activeEditorInfo, true);
                            }

                            @Override
                            public void runOnBackground(Runnable task) {
                                enqueueIo(task);
                            }

                            @Override
                            public void sendLocalText(String text, long timestampMs) {
                                enqueueIo(() -> pushLocalTextToHost(text, timestampMs));
                            }

                            @Override
                            public void sendLocalImage(
                                    String mimeType,
                                    ParcelFileDescriptor pfd,
                                    long sizeBytes,
                                    long timestampMs) {
                                pushLocalImageToHost(mimeType, pfd, sizeBytes, timestampMs);
                            }
                        });
            }
            if (isFeatureActive(appContext)) {
                clipboardBridge.register();
            }
        }
    }

    private static boolean isFeatureActive(Context context) {
        return context != null
                && GboardPatchesFeatureAvailability.hasFeature(
                        context, GboardPatchesFeatureAvailability.FEATURE_COVAL_BRIDGE)
                && GboardCovalBridgeSettings.isEnabled(context);
    }

    private static void maybeBindIfAllowed(Context context, boolean force) {
        if (context == null) {
            return;
        }
        synchronized (LOCK) {
            if (bound && remoteHost != null && remoteHost.isBinderAlive()) {
                return;
            }
            if (GboardCovalBridgeSettings.isPaired(context)
                    && !pairingInFlight.get()
                    && !verifyOutboundPinnedHost(context)) {
                return;
            }
            long now = SystemClock.elapsedRealtime();
            if (!force && now < nextBindAllowedMonoMs.get()) {
                return;
            }
            Intent intent = new Intent(GboardCovalBridgeContract.COVAL_BIND_ACTION);
            intent.setComponent(new ComponentName(
                    GboardCovalBridgeContract.COVAL_PACKAGE_NAME,
                    GboardCovalBridgeContract.COVAL_SERVICE_CLASS));
            try {
                boolean ok = context.bindService(
                        intent, SERVICE_CONNECTION, Context.BIND_AUTO_CREATE);
                bound = ok;
            } catch (Throwable failure) {
                bound = false;
                Log.w(TAG, LOG_PREFIX + "bindService failed", failure);
            }
        }
    }

    private static void unbindQuietly() {
        synchronized (LOCK) {
            if (!bound || appContext == null) {
                bound = false;
                return;
            }
            try {
                appContext.unbindService(SERVICE_CONNECTION);
            } catch (Throwable ignored) {
                // Service may already be unbound.
            } finally {
                bound = false;
            }
        }
    }

    private static IBinder waitForHostBinder(long timeoutMs) {
        long deadline = SystemClock.elapsedRealtime() + timeoutMs;
        while (SystemClock.elapsedRealtime() < deadline) {
            IBinder host = remoteHost;
            if (host != null && host.isBinderAlive()) {
                return host;
            }
            SystemClock.sleep(50L);
        }
        return remoteHost;
    }

    private static void enqueueIo(Runnable task) {
        if (task == null) {
            return;
        }
        ExecutorService executor = ioExecutor;
        if (executor == null) {
            releaseIfResourceRunnable(task);
            return;
        }
        try {
            executor.execute(task);
        } catch (Throwable ignored) {
            releaseIfResourceRunnable(task);
        }
    }

    private static void releaseIfResourceRunnable(Runnable task) {
        if (task instanceof ResourceRunnable resourceTask) {
            resourceTask.releaseOnDrop();
        }
    }

    private static boolean verifyOutboundPinnedHost(Context ctx) {
        if (ctx == null || !GboardCovalBridgeSettings.isPaired(ctx)) {
            return false;
        }
        if (GboardCovalBridgeSecurity.verifyPinnedHostInstalled(ctx)) {
            return true;
        }
        if (GboardCovalBridgeSecurity.isPinnedHostCertMismatched(ctx)) {
            Log.w(TAG, LOG_PREFIX + "Pinned host certificate mismatch; clearing pairing");
            GboardCovalBridgeSettings.clearPairing(ctx);
        }
        remoteHost = null;
        negotiatedProtoVersion = 0;
        hideSoftInputUntilMonoMs = 0L;
        unbindQuietly();
        return false;
    }

    private static void performHandshakeAndRegister(IBinder host) {
        Context ctx = appContext;
        if (ctx == null || host == null || !host.isBinderAlive()) {
            return;
        }
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(GboardCovalBridgeContract.DESCRIPTOR_HOST);
            data.writeInt(GboardCovalBridgeContract.PROTO_VERSION);
            data.writeInt(GboardCovalBridgeContract.LOCAL_CAPABILITIES);
            data.writeString(ctx.getPackageName());
            if (!host.transact(GboardCovalBridgeContract.TX_HELLO, data, reply, 0)) {
                return;
            }
            reply.readException();
            int serverProto = reply.readInt();
            if (serverProto <= 0) {
                return;
            }
            negotiatedProtoVersion = Math.min(GboardCovalBridgeContract.PROTO_VERSION, serverProto);
        } catch (Throwable failure) {
            Log.w(TAG, LOG_PREFIX + "TX_HELLO failed", failure);
            return;
        } finally {
            data.recycle();
            reply.recycle();
        }

        if (!verifyOutboundPinnedHost(ctx)) {
            return;
        }

        Parcel regData = Parcel.obtain();
        Parcel regReply = Parcel.obtain();
        try {
            regData.writeInterfaceToken(GboardCovalBridgeContract.DESCRIPTOR_HOST);
            regData.writeStrongBinder(CALLBACK_STUB);
            if (host.transact(
                    GboardCovalBridgeContract.TX_REGISTER_CALLBACK, regData, regReply, 0)) {
                regReply.readException();
            }
        } catch (Throwable failure) {
            Log.w(TAG, LOG_PREFIX + "TX_REGISTER_CALLBACK failed", failure);
        } finally {
            regData.recycle();
            regReply.recycle();
        }
    }

    private static void enqueueReportImeState(boolean focused, EditorInfo editorInfo) {
        Context ctx = appContext;
        if (ctx == null || !GboardCovalBridgeSettings.isPaired(ctx)) {
            return;
        }
        final int inputType = editorInfo != null ? editorInfo.inputType : 0;
        final int imeOptions = editorInfo != null ? editorInfo.imeOptions : 0;
        final boolean privacyBlocked = isPrivacyGateBlocked(editorInfo, false);
        enqueueIo(() -> {
            if (!verifyOutboundPinnedHost(ctx)) {
                return;
            }
            IBinder host = remoteHost;
            if (host == null || !host.isBinderAlive()) {
                return;
            }
            Parcel data = Parcel.obtain();
            try {
                data.writeInterfaceToken(GboardCovalBridgeContract.DESCRIPTOR_HOST);
                data.writeInt(focused ? 1 : 0);
                data.writeInt(inputType);
                data.writeInt(imeOptions);
                data.writeInt(privacyBlocked ? 1 : 0);
                host.transact(
                        GboardCovalBridgeContract.TX_REPORT_IME_STATE,
                        data,
                        null,
                        IBinder.FLAG_ONEWAY);
            } catch (Throwable ignored) {
            } finally {
                data.recycle();
            }
        });
    }

    private static void pushLocalTextToHost(String text, long timestampMs) {
        if (!verifyOutboundPinnedHost(appContext)) {
            return;
        }
        IBinder host = remoteHost;
        if (host == null || !host.isBinderAlive()) {
            return;
        }
        Parcel data = Parcel.obtain();
        try {
            data.writeInterfaceToken(GboardCovalBridgeContract.DESCRIPTOR_HOST);
            data.writeString(text);
            data.writeLong(timestampMs);
            host.transact(
                    GboardCovalBridgeContract.TX_PUSH_LOCAL_TEXT,
                    data,
                    null,
                    IBinder.FLAG_ONEWAY);
        } catch (Throwable ignored) {
        } finally {
            data.recycle();
        }
    }

    private static void pushLocalImageToHost(
            String mimeType, ParcelFileDescriptor pfd, long sizeBytes, long timestampMs) {
        if (!verifyOutboundPinnedHost(appContext)) {
            return;
        }
        IBinder host = remoteHost;
        if (host == null || !host.isBinderAlive() || pfd == null) {
            return;
        }
        Parcel data = Parcel.obtain();
        try {
            data.writeInterfaceToken(GboardCovalBridgeContract.DESCRIPTOR_HOST);
            data.writeString(mimeType);
            data.writeLong(sizeBytes);
            data.writeLong(timestampMs);
            data.writeParcelable(pfd, 0);
            host.transact(
                    GboardCovalBridgeContract.TX_PUSH_LOCAL_IMAGE,
                    data,
                    null,
                    IBinder.FLAG_ONEWAY);
        } catch (Throwable ignored) {
        } finally {
            data.recycle();
        }
    }

    private static void sendUnpair(IBinder host) {
        Parcel data = Parcel.obtain();
        try {
            data.writeInterfaceToken(GboardCovalBridgeContract.DESCRIPTOR_HOST);
            host.transact(GboardCovalBridgeContract.TX_UNPAIR, data, null, IBinder.FLAG_ONEWAY);
        } catch (Throwable ignored) {
        } finally {
            data.recycle();
        }
    }

    // -------------------------------------------------------------------------
    // 4-Layer Local Privacy Gate
    // -------------------------------------------------------------------------

    static boolean isPrivacyGateBlocked(EditorInfo editorInfo, boolean isClipboardPath) {
        Context ctx = appContext;
        if (ctx == null) {
            return true;
        }
        // Layer 1: Keyguard locked.
        try {
            KeyguardManager km = ctx.getSystemService(KeyguardManager.class);
            if (km != null && km.isKeyguardLocked()) {
                return true;
            }
        } catch (Throwable ignored) {
        }

        // Layer 2: Manual incognito & IME_FLAG_NO_PERSONALIZED_LEARNING block clipboard sync
        // only; IME typing remains allowed in incognito tabs (still governed by Layers 1/3/4).
        try {
            if (isClipboardPath && GboardManualIncognitoRuntime.applyIncognitoPredicate(false)) {
                return true;
            }
        } catch (Throwable ignored) {
        }

        // Layer 3: Foreground package denylist.
        if (editorInfo != null && editorInfo.packageName != null
                && GboardCovalBridgeSettings.isPackageDenied(ctx, editorInfo.packageName)) {
            return true;
        }

        // Layer 4: Password / sensitive input fields.
        if (editorInfo != null && isPasswordInputType(editorInfo.inputType)) {
            if (isClipboardPath || !GboardCovalBridgeSettings.isPasswordBlindTypingAllowed(ctx)) {
                return true;
            }
        }
        if (isClipboardPath && editorInfo != null
                && (editorInfo.imeOptions & EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0) {
            return true;
        }
        return false;
    }

    static boolean isPasswordInputType(int inputType) {
        int cls = inputType & InputType.TYPE_MASK_CLASS;
        int variation = inputType & InputType.TYPE_MASK_VARIATION;
        if (cls == InputType.TYPE_CLASS_TEXT) {
            return variation == InputType.TYPE_TEXT_VARIATION_PASSWORD
                    || variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    || variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD;
        }
        if (cls == InputType.TYPE_CLASS_NUMBER) {
            return variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD;
        }
        return false;
    }

    private static boolean isHideSoftInputLeaseActive() {
        long until = hideSoftInputUntilMonoMs;
        if (until <= 0L) {
            return false;
        }
        if (!isConnected()) {
            hideSoftInputUntilMonoMs = 0L;
            return false;
        }
        return SystemClock.elapsedRealtime() < until;
    }

    // -------------------------------------------------------------------------
    // Main-thread InputConnection execution
    // -------------------------------------------------------------------------

    private static void executeCommitText(String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        if (isPrivacyGateBlocked(activeEditorInfo, false)) {
            return;
        }
        InputMethodService service = activeServiceRef.get();
        InputConnection ic = service != null ? service.getCurrentInputConnection() : null;
        if (ic == null) {
            return;
        }
        ic.finishComposingText();
        ic.commitText(text, 1);
    }

    private static void executeDispatchKey(int keyCode, int mods) {
        if (isPrivacyGateBlocked(activeEditorInfo, false)) {
            return;
        }
        InputMethodService service = activeServiceRef.get();
        InputConnection ic = service != null ? service.getCurrentInputConnection() : null;
        if (ic == null) {
            return;
        }
        switch (keyCode) {
            case GboardCovalBridgeContract.KEY_BACKSPACE: {
                CharSequence selected = ic.getSelectedText(0);
                if (selected != null && selected.length() > 0) {
                    ic.commitText("", 1);
                } else {
                    ic.deleteSurroundingText(1, 0);
                }
                return;
            }
            case GboardCovalBridgeContract.KEY_DELETE: {
                CharSequence selected = ic.getSelectedText(0);
                if (selected != null && selected.length() > 0) {
                    ic.commitText("", 1);
                } else {
                    ic.deleteSurroundingText(0, 1);
                }
                return;
            }
            case GboardCovalBridgeContract.KEY_ENTER: {
                EditorInfo info = activeEditorInfo;
                boolean shiftHeld = (mods & GboardCovalBridgeContract.MOD_SHIFT) != 0;
                boolean isMultiLine = info != null
                        && (info.inputType & InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0;
                int action = info != null ? (info.imeOptions & EditorInfo.IME_MASK_ACTION) : 0;
                boolean noEnterAction = info != null
                        && (info.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0;
                if (shiftHeld || (isMultiLine && noEnterAction)
                        || action == EditorInfo.IME_ACTION_NONE
                        || action == EditorInfo.IME_ACTION_UNSPECIFIED) {
                    ic.commitText("\n", 1);
                } else {
                    ic.performEditorAction(action);
                }
                return;
            }
            case GboardCovalBridgeContract.KEY_TAB:
                ic.commitText("\t", 1);
                return;
            case GboardCovalBridgeContract.KEY_SELECT_ALL:
                ic.performContextMenuAction(android.R.id.selectAll);
                return;
            case GboardCovalBridgeContract.KEY_COPY:
                ic.performContextMenuAction(android.R.id.copy);
                return;
            case GboardCovalBridgeContract.KEY_CUT:
                ic.performContextMenuAction(android.R.id.cut);
                return;
            case GboardCovalBridgeContract.KEY_PASTE:
                ic.performContextMenuAction(android.R.id.paste);
                return;
            case GboardCovalBridgeContract.KEY_UNDO:
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    ic.performContextMenuAction(android.R.id.undo);
                }
                return;
            case GboardCovalBridgeContract.KEY_REDO:
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    ic.performContextMenuAction(android.R.id.redo);
                }
                return;
            default: {
                int androidKey = mapLogicalToAndroidKey(keyCode);
                if (androidKey != KeyEvent.KEYCODE_UNKNOWN) {
                    int metaState = mapLogicalModsToMetaState(mods);
                    long now = SystemClock.uptimeMillis();
                    ic.sendKeyEvent(new KeyEvent(
                            now, now, KeyEvent.ACTION_DOWN, androidKey, 0, metaState));
                    ic.sendKeyEvent(new KeyEvent(
                            now, now, KeyEvent.ACTION_UP, androidKey, 0, metaState));
                }
            }
        }
    }

    private static void executePerformEditorAction(int actionCode) {
        if (isPrivacyGateBlocked(activeEditorInfo, false)) {
            return;
        }
        InputMethodService service = activeServiceRef.get();
        InputConnection ic = service != null ? service.getCurrentInputConnection() : null;
        if (ic != null) {
            ic.performEditorAction(actionCode);
        }
    }

    private static void executePasteWithFallback(
            String mimeType, String textFallback, Uri cachedImageUri) {
        if (isPrivacyGateBlocked(activeEditorInfo, false)) {
            return;
        }
        InputMethodService service = activeServiceRef.get();
        InputConnection ic = service != null ? service.getCurrentInputConnection() : null;
        if (ic == null) {
            return;
        }
        // Step 1: commitContent for image/* when supported.
        if (cachedImageUri != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1) {
            String safeMime = (mimeType != null && mimeType.startsWith("image/"))
                    ? mimeType : "image/png";
            try {
                ClipDescription desc = new ClipDescription("coval_image", new String[]{safeMime});
                InputContentInfo contentInfo = new InputContentInfo(cachedImageUri, desc, null);
                if (ic.commitContent(
                        contentInfo, InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, null)) {
                    return;
                }
            } catch (Throwable ignored) {
                // Fall through to standard paste.
            }
        }
        // Step 2: android.R.id.paste.
        if (ic.performContextMenuAction(android.R.id.paste)) {
            return;
        }
        // Step 3: text fallback.
        if (textFallback != null && !textFallback.isEmpty()) {
            ic.finishComposingText();
            ic.commitText(textFallback, 1);
        }
    }

    private static void executeUpdateHideLease(long hideDurationMs) {
        if (hideDurationMs <= 0L) {
            hideSoftInputUntilMonoMs = 0L;
            return;
        }
        hideSoftInputUntilMonoMs = SystemClock.elapsedRealtime() + hideDurationMs;
        InputMethodService service = activeServiceRef.get();
        if (service != null) {
            service.requestHideSelf(0);
        }
    }

    private static void executeResetImeSession() {
        hideSoftInputUntilMonoMs = 0L;
        InputMethodService service = activeServiceRef.get();
        InputConnection ic = service != null ? service.getCurrentInputConnection() : null;
        if (ic != null) {
            ic.finishComposingText();
        }
    }

    private static int mapLogicalToAndroidKey(int keyCode) {
        return switch (keyCode) {
            case GboardCovalBridgeContract.KEY_ESC -> KeyEvent.KEYCODE_ESCAPE;
            case GboardCovalBridgeContract.KEY_LEFT -> KeyEvent.KEYCODE_DPAD_LEFT;
            case GboardCovalBridgeContract.KEY_RIGHT -> KeyEvent.KEYCODE_DPAD_RIGHT;
            case GboardCovalBridgeContract.KEY_UP -> KeyEvent.KEYCODE_DPAD_UP;
            case GboardCovalBridgeContract.KEY_DOWN -> KeyEvent.KEYCODE_DPAD_DOWN;
            case GboardCovalBridgeContract.KEY_HOME -> KeyEvent.KEYCODE_MOVE_HOME;
            case GboardCovalBridgeContract.KEY_END -> KeyEvent.KEYCODE_MOVE_END;
            case GboardCovalBridgeContract.KEY_PAGE_UP -> KeyEvent.KEYCODE_PAGE_UP;
            case GboardCovalBridgeContract.KEY_PAGE_DOWN -> KeyEvent.KEYCODE_PAGE_DOWN;
            default -> KeyEvent.KEYCODE_UNKNOWN;
        };
    }

    private static int mapLogicalModsToMetaState(int mods) {
        int meta = 0;
        if ((mods & GboardCovalBridgeContract.MOD_SHIFT) != 0) {
            meta |= KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON;
        }
        if ((mods & GboardCovalBridgeContract.MOD_CTRL) != 0) {
            meta |= KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON;
        }
        if ((mods & GboardCovalBridgeContract.MOD_ALT) != 0) {
            meta |= KeyEvent.META_ALT_ON | KeyEvent.META_ALT_LEFT_ON;
        }
        if ((mods & GboardCovalBridgeContract.MOD_META) != 0) {
            meta |= KeyEvent.META_META_ON | KeyEvent.META_META_LEFT_ON;
        }
        return meta;
    }

    private static void commitPairingCodeToCovalEditorIfFocused(String sas) {
        if (sas == null || sas.isEmpty()) {
            return;
        }
        MAIN_HANDLER.post(() -> {
            try {
                EditorInfo info = activeEditorInfo;
                if (info == null
                        || !GboardCovalBridgeContract.COVAL_PACKAGE_NAME.equals(info.packageName)
                        || isPrivacyGateBlocked(info, false)) {
                    return;
                }
                boolean isNumericField =
                        (info.inputType & InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_NUMBER;
                InputMethodService service = activeServiceRef.get();
                InputConnection ic = service != null ? service.getCurrentInputConnection() : null;
                if (ic == null) {
                    return;
                }
                ic.finishComposingText();
                CharSequence beforeSeq = ic.getTextBeforeCursor(33, 0);
                CharSequence afterSeq = ic.getTextAfterCursor(33, 0);
                if (beforeSeq == null || afterSeq == null) {
                    return;
                }
                String existing = beforeSeq.toString() + afterSeq.toString();
                if (!existing.isEmpty()) {
                    if (!isNumericField || existing.length() > 6) {
                        return;
                    }
                    for (int i = 0; i < existing.length(); i++) {
                        char ch = existing.charAt(i);
                        if (ch < '0' || ch > '9') {
                            return;
                        }
                    }
                    ic.deleteSurroundingText(beforeSeq.length(), afterSeq.length());
                } else if (!isNumericField) {
                    return;
                }
                ic.commitText(sas, 1);
            } catch (Throwable ignored) {
            }
        });
    }

    private static void showToast(Context context, String message) {
        if (context == null || message == null) {
            return;
        }
        MAIN_HANDLER.post(() -> {
            try {
                InputMethodService service = activeServiceRef.get();
                Context toastContext = service != null ? service : context;
                Toast.makeText(toastContext, message, Toast.LENGTH_LONG).show();
            } catch (Throwable ignored) {
            }
        });
    }

    // -------------------------------------------------------------------------
    // Gatekeeper Binder stubs
    // -------------------------------------------------------------------------

    private static final class CallbackStub extends Binder {
        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                throws RemoteException {
            if (code == INTERFACE_TRANSACTION) {
                if (reply != null) {
                    reply.writeString(GboardCovalBridgeContract.DESCRIPTOR_CALLBACK);
                }
                return true;
            }
            Context ctx = appContext;
            if (!isFeatureActive(ctx)
                    || !GboardCovalBridgeSecurity.verifyCallingUidPinned(
                            ctx, Binder.getCallingUid())) {
                if (reply != null) {
                    reply.writeNoException();
                    reply.writeInt(GboardCovalBridgeContract.STATUS_DENIED_UNPAIRED);
                }
                return true;
            }

            data.enforceInterface(GboardCovalBridgeContract.DESCRIPTOR_CALLBACK);
            switch (code) {
                case GboardCovalBridgeContract.CB_COMMIT_TEXT: {
                    String text = data.readString();
                    MAIN_HANDLER.post(() -> executeCommitText(text));
                    writeOk(reply);
                    return true;
                }
                case GboardCovalBridgeContract.CB_DISPATCH_KEY: {
                    int keyCode = data.readInt();
                    int mods = data.readInt();
                    MAIN_HANDLER.post(() -> executeDispatchKey(keyCode, mods));
                    writeOk(reply);
                    return true;
                }
                case GboardCovalBridgeContract.CB_PERFORM_EDITOR_ACTION: {
                    int actionCode = data.readInt();
                    MAIN_HANDLER.post(() -> executePerformEditorAction(actionCode));
                    writeOk(reply);
                    return true;
                }
                case GboardCovalBridgeContract.CB_PASTE_WITH_FALLBACK: {
                    String mimeType = data.readString();
                    String textFallback = data.readString();
                    long clipSeq = data.readLong();
                    ParcelFileDescriptor pfd = readParcelFileDescriptor(data);
                    enqueueIo(new PfdTask(pfd) {
                        @Override
                        protected void runWithPfd(ParcelFileDescriptor ownedPfd) {
                            Uri uri = null;
                            if (ownedPfd != null && clipboardBridge != null) {
                                uri = clipboardBridge.writeRemoteImageToCache(
                                        ownedPfd, mimeType, clipSeq);
                            } else {
                                GboardCovalClipboardBridge.closeQuietly(ownedPfd);
                            }
                            final Uri finalUri = uri;
                            MAIN_HANDLER.post(() -> executePasteWithFallback(
                                    mimeType, textFallback, finalUri));
                        }
                    });
                    writeOk(reply);
                    return true;
                }
                case GboardCovalBridgeContract.CB_APPLY_REMOTE_TEXT_CLIP: {
                    String text = data.readString();
                    long clipSeq = data.readLong();
                    if (GboardCovalBridgeSettings.isClipboardSyncEnabled(ctx)
                            && clipboardBridge != null) {
                        MAIN_HANDLER.post(() -> clipboardBridge.applyRemoteTextClip(text, clipSeq));
                    }
                    writeOk(reply);
                    return true;
                }
                case GboardCovalBridgeContract.CB_APPLY_REMOTE_IMAGE_CLIP: {
                    String mimeType = data.readString();
                    long clipSeq = data.readLong();
                    ParcelFileDescriptor pfd = readParcelFileDescriptor(data);
                    if (GboardCovalBridgeSettings.isClipboardSyncEnabled(ctx)
                            && clipboardBridge != null) {
                        enqueueIo(new PfdTask(pfd) {
                            @Override
                            protected void runWithPfd(ParcelFileDescriptor ownedPfd) {
                                clipboardBridge.applyRemoteImageClip(ownedPfd, mimeType, clipSeq);
                            }
                        });
                    } else {
                        GboardCovalClipboardBridge.closeQuietly(pfd);
                    }
                    writeOk(reply);
                    return true;
                }
                case GboardCovalBridgeContract.CB_UPDATE_HIDE_LEASE: {
                    long durationMs = data.readLong();
                    MAIN_HANDLER.post(() -> executeUpdateHideLease(durationMs));
                    writeOk(reply);
                    return true;
                }
                case GboardCovalBridgeContract.CB_RESET_IME_SESSION: {
                    MAIN_HANDLER.post(GboardCovalBridgeRuntime::executeResetImeSession);
                    writeOk(reply);
                    return true;
                }
                default:
                    return super.onTransact(code, data, reply, flags);
            }
        }

        private static void writeOk(Parcel reply) {
            if (reply != null) {
                reply.writeNoException();
                reply.writeInt(GboardCovalBridgeContract.STATUS_OK);
            }
        }

        @SuppressWarnings("deprecation")
        private static ParcelFileDescriptor readParcelFileDescriptor(Parcel data) {
            if (data.readInt() == 0) {
                return null;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                return data.readParcelable(
                        ParcelFileDescriptor.class.getClassLoader(), ParcelFileDescriptor.class);
            }
            return data.readParcelable(ParcelFileDescriptor.class.getClassLoader());
        }
    }

    private static final class PairResultCallbackStub extends Binder {
        private final Context context;
        private final String expectedCertSha256;

        PairResultCallbackStub(Context context, String expectedCertSha256) {
            this.context = context;
            this.expectedCertSha256 = expectedCertSha256;
        }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                throws RemoteException {
            if (code == INTERFACE_TRANSACTION) {
                if (reply != null) {
                    reply.writeString(GboardCovalBridgeContract.DESCRIPTOR_PAIR_CALLBACK);
                }
                return true;
            }
            if (!GboardCovalBridgeSecurity.verifyCallingUidMatches(
                    context,
                    Binder.getCallingUid(),
                    GboardCovalBridgeContract.COVAL_PACKAGE_NAME,
                    expectedCertSha256)) {
                return true;
            }
            data.enforceInterface(GboardCovalBridgeContract.DESCRIPTOR_PAIR_CALLBACK);
            if (code == GboardCovalBridgeContract.PAIR_CB_ON_APPROVED) {
                clearPairingInFlight();
                boolean saved = GboardCovalBridgeSettings.savePairing(
                        context,
                        GboardCovalBridgeContract.COVAL_PACKAGE_NAME,
                        expectedCertSha256);
                if (saved) {
                    IBinder host = remoteHost;
                    if (host != null) {
                        enqueueIo(() -> performHandshakeAndRegister(host));
                    }
                    showToast(context, "Coval Synergy Bridge paired");
                }
                return true;
            }
            if (code == GboardCovalBridgeContract.PAIR_CB_ON_REJECTED) {
                clearPairingInFlight();
                lastPairingSas = null;
                showToast(context, "Coval pairing cancelled");
                return true;
            }
            return super.onTransact(code, data, reply, flags);
        }
    }

    private interface ResourceRunnable extends Runnable {
        void releaseOnDrop();
    }

    private abstract static class PfdTask implements ResourceRunnable {
        private final ParcelFileDescriptor pfd;
        private final AtomicBoolean claimed = new AtomicBoolean(false);

        PfdTask(ParcelFileDescriptor pfd) {
            this.pfd = pfd;
        }

        @Override
        public final void run() {
            if (claimed.compareAndSet(false, true)) {
                runWithPfd(pfd);
            }
        }

        @Override
        public final void releaseOnDrop() {
            if (claimed.compareAndSet(false, true)) {
                GboardCovalClipboardBridge.closeQuietly(pfd);
            }
        }

        protected abstract void runWithPfd(ParcelFileDescriptor ownedPfd);
    }
}
