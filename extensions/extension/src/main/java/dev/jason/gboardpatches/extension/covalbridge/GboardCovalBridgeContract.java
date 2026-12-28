package dev.jason.gboardpatches.extension.covalbridge;

import android.os.IBinder;

/**
 * Binary Binder IPC contract (PROTO_V1) shared between Gboard-patches and Coval
 * ({@code dev.coval.app/.ime.CovalGboardBridgeService}).
 *
 * <p>Uses raw {@link IBinder#transact} with explicit interface descriptors so Gboard-patches
 * requires zero AIDL codegen dependencies and remains version-neutral across Gboard builds.
 */
public final class GboardCovalBridgeContract {
    public static final String COVAL_PACKAGE_NAME = "dev.coval.app";
    public static final String COVAL_SERVICE_CLASS = "dev.coval.app.ime.CovalGboardBridgeService";
    public static final String COVAL_BIND_ACTION = "dev.coval.app.action.BIND_GBOARD_BRIDGE";

    public static final String DESCRIPTOR_HOST = "dev.coval.bridge.ICovalBridgeHost";
    public static final String DESCRIPTOR_CALLBACK = "dev.coval.bridge.IGboardBridgeCallback";
    public static final String DESCRIPTOR_PAIR_CALLBACK = "dev.coval.bridge.IPairResultCallback";

    public static final int PROTO_VERSION = 1;

    public static final int CAP_COMMIT_TEXT = 1 << 0;
    public static final int CAP_DISPATCH_KEY = 1 << 1;
    public static final int CAP_EDITOR_ACTION = 1 << 2;
    public static final int CAP_PASTE_FALLBACK = 1 << 3;
    public static final int CAP_HIDE_LEASE = 1 << 4;
    public static final int CAP_CLIPBOARD_TEXT = 1 << 5;
    public static final int CAP_CLIPBOARD_IMAGE_PFD = 1 << 6;
    public static final int CAP_PRIVACY_GATE_V1 = 1 << 7;

    public static final int LOCAL_CAPABILITIES = CAP_COMMIT_TEXT
            | CAP_DISPATCH_KEY
            | CAP_EDITOR_ACTION
            | CAP_PASTE_FALLBACK
            | CAP_HIDE_LEASE
            | CAP_CLIPBOARD_TEXT
            | CAP_CLIPBOARD_IMAGE_PFD
            | CAP_PRIVACY_GATE_V1;

    // Gboard -> Coval (ICovalBridgeHost) transaction codes.
    public static final int TX_HELLO = IBinder.FIRST_CALL_TRANSACTION;
    public static final int TX_REGISTER_CALLBACK = IBinder.FIRST_CALL_TRANSACTION + 1;
    public static final int TX_REPORT_IME_STATE = IBinder.FIRST_CALL_TRANSACTION + 2;
    public static final int TX_PUSH_LOCAL_TEXT = IBinder.FIRST_CALL_TRANSACTION + 3;
    public static final int TX_PUSH_LOCAL_IMAGE = IBinder.FIRST_CALL_TRANSACTION + 4;
    public static final int TX_PAIR_HANDSHAKE = IBinder.FIRST_CALL_TRANSACTION + 5;
    public static final int TX_UNPAIR = IBinder.FIRST_CALL_TRANSACTION + 6;

    // Coval -> Gboard (IGboardBridgeCallback) transaction codes.
    public static final int CB_COMMIT_TEXT = IBinder.FIRST_CALL_TRANSACTION;
    public static final int CB_DISPATCH_KEY = IBinder.FIRST_CALL_TRANSACTION + 1;
    public static final int CB_PERFORM_EDITOR_ACTION = IBinder.FIRST_CALL_TRANSACTION + 2;
    public static final int CB_PASTE_WITH_FALLBACK = IBinder.FIRST_CALL_TRANSACTION + 3;
    public static final int CB_APPLY_REMOTE_TEXT_CLIP = IBinder.FIRST_CALL_TRANSACTION + 4;
    public static final int CB_APPLY_REMOTE_IMAGE_CLIP = IBinder.FIRST_CALL_TRANSACTION + 5;
    public static final int CB_UPDATE_HIDE_LEASE = IBinder.FIRST_CALL_TRANSACTION + 6;
    public static final int CB_RESET_IME_SESSION = IBinder.FIRST_CALL_TRANSACTION + 7;

    // Coval -> Gboard (IPairResultCallback) transaction codes.
    public static final int PAIR_CB_ON_APPROVED = IBinder.FIRST_CALL_TRANSACTION;
    public static final int PAIR_CB_ON_REJECTED = IBinder.FIRST_CALL_TRANSACTION + 1;

    // Platform-neutral logical key codes for CB_DISPATCH_KEY.
    public static final int KEY_BACKSPACE = 1;
    public static final int KEY_DELETE = 2;
    public static final int KEY_ENTER = 3;
    public static final int KEY_TAB = 4;
    public static final int KEY_ESC = 5;
    public static final int KEY_LEFT = 6;
    public static final int KEY_RIGHT = 7;
    public static final int KEY_UP = 8;
    public static final int KEY_DOWN = 9;
    public static final int KEY_HOME = 10;
    public static final int KEY_END = 11;
    public static final int KEY_PAGE_UP = 12;
    public static final int KEY_PAGE_DOWN = 13;
    public static final int KEY_SELECT_ALL = 14;
    public static final int KEY_COPY = 15;
    public static final int KEY_CUT = 16;
    public static final int KEY_PASTE = 17;
    public static final int KEY_UNDO = 18;
    public static final int KEY_REDO = 19;

    // Modifier bitmask for CB_DISPATCH_KEY.
    public static final int MOD_SHIFT = 1 << 0;
    public static final int MOD_CTRL = 1 << 1;
    public static final int MOD_ALT = 1 << 2;
    public static final int MOD_META = 1 << 3;

    // Result status codes for RPC replies.
    public static final int STATUS_OK = 0;
    public static final int STATUS_DENIED_UNPAIRED = 1;
    public static final int STATUS_DENIED_PRIVACY_GATE = 2;
    public static final int STATUS_NO_INPUT_CONNECTION = 3;
    public static final int STATUS_INVALID_ARGUMENT = 4;
    public static final int STATUS_PAYLOAD_TOO_LARGE = 5;
    public static final int STATUS_INTERNAL_ERROR = 6;

    // Clipboard & PFD bounds.
    public static final int MAX_CLIPBOARD_TEXT_CHARS = 256 * 1024;
    public static final long MAX_CLIPBOARD_IMAGE_BYTES = 15L * 1024L * 1024L;
    public static final long IMAGE_IO_TIMEOUT_MS = 5_000L;
    public static final String EXTRA_COVAL_ORIGIN_SEQ = "dev.coval.origin_seq";

    private GboardCovalBridgeContract() {
    }
}
