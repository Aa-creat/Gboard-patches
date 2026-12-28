package dev.jason.gboardpatches.extension.covalbridge;

import java.util.Locale;

/**
 * Self-contained localized strings (Simplified Chinese, Traditional Chinese, English)
 * for Coval Synergy Bridge, keeping upstream {@code gboard_settings_strings.xml} conflict-free.
 */
final class GboardCovalBridgeStrings {
    private GboardCovalBridgeStrings() {
    }

    private static int langBucket() {
        Locale locale = Locale.getDefault();
        if (locale == null) {
            return 0;
        }
        String lang = locale.getLanguage();
        if (!"zh".equalsIgnoreCase(lang)) {
            return 0; // English
        }
        String script = locale.getScript();
        if ("Hant".equalsIgnoreCase(script)) {
            return 2; // Traditional Chinese
        }
        if ("Hans".equalsIgnoreCase(script)) {
            return 1; // Simplified Chinese
        }
        String country = locale.getCountry();
        if ("TW".equalsIgnoreCase(country)
                || "HK".equalsIgnoreCase(country)
                || "MO".equalsIgnoreCase(country)) {
            return 2;
        }
        return 1;
    }

    private static String pick(String en, String zhHans, String zhHant) {
        return switch (langBucket()) {
            case 1 -> zhHans;
            case 2 -> zhHant;
            default -> en;
        };
    }

    static String title() {
        return pick("Coval Synergy Bridge", "Coval 协同桥接", "Coval 協同橋接");
    }

    static String summary() {
        return pick(
                "Zero-network Binder bridge for Coval cross-device IME input and clipboard sync.",
                "零网络权限本地 Binder 桥接，实现 Coval 跨端输入法协同与剪贴板同步。",
                "零網路權限本機 Binder 橋接，實現 Coval 跨端輸入法協同與剪貼簿同步。");
    }

    static String apLabel() {
        return pick("Coval Bridge", "Coval 协同", "Coval 協同");
    }

    static String sectionCore() {
        return pick("Bridge Controls", "核心开关", "核心開關");
    }

    static String sectionPairing() {
        return pick("Device Pairing", "信任配对", "信任配對");
    }

    static String sectionPrivacy() {
        return pick("Privacy Gate", "隐私门禁", "隱私門禁");
    }

    static String statusDisabled() {
        return pick("Disabled", "已关闭", "已關閉");
    }

    static String statusDisabledSummary() {
        return pick(
                "Turn on Coval Synergy Bridge to connect to Coval locally via Binder.",
                "开启后可通过本机 Binder 与 Coval 安全协同。",
                "開啟後可透過本機 Binder 與 Coval 安全協同。");
    }

    static String statusConnected() {
        return pick("Connected to Coval", "已连接 Coval", "已連線 Coval");
    }

    static String statusPairedIdle() {
        return pick("Paired (Idle)", "已配对（待机）", "已配對（待機）");
    }

    static String statusPinnedPrefix() {
        return pick("Pinned SHA-256: ", "已钉扎签名指纹：", "已釘扎簽章指紋：");
    }

    static String statusUnpaired() {
        return pick("Not Paired", "未配对", "未配對");
    }

    static String statusUnpairedSummary() {
        return pick(
                "Open the Coval pairing screen, then tap Coval Bridge in the 4-grid menu or tap Pair below.",
                "请先打开 Coval 配对页，再点击键盘四宫格中的「Coval 协同」或下方「发起配对」。",
                "請先開啟 Coval 配對頁，再點擊鍵盤四宮格中的「Coval 協同」或下方「發起配對」。");
    }

    static String enabledTitle() {
        return pick("Enable Coval Synergy Bridge", "启用 Coval 协同桥接", "啟用 Coval 協同橋接");
    }

    static String enabledSummary() {
        return pick(
                "Allow pinned local Binder communication with Coval (dev.coval.app).",
                "允许与已钉扎签名的 Coval（dev.coval.app）进行本机 Binder 通信。",
                "允許與已釘扎簽章的 Coval（dev.coval.app）進行本機 Binder 通訊。");
    }

    static String clipboardTitle() {
        return pick("Sync clipboard with Coval", "与 Coval 同步剪贴板", "與 Coval 同步剪貼簿");
    }

    static String clipboardSummary() {
        return pick(
                "Forward local text and images (up to 15 MiB) while filtering sensitive clips and incognito mode.",
                "同步文字与 15 MiB 内图片，自动过滤敏感内容与隐身模式。",
                "同步文字與 15 MiB 內圖片，自動過濾敏感內容與無痕模式。");
    }

    static String pairTitle() {
        return pick("Pair with Coval", "发起 Coval 配对", "發起 Coval 配對");
    }

    static String pairSummary() {
        return pick(
                "Start two-tap SAS handshake and confirm trust inside Coval.",
                "生成 4 位核验短码并在 Coval 前台点击「确认信任」完成绑定。",
                "產生 4 位核驗短碼並在 Coval 前景點擊「確認信任」完成綁定。");
    }

    static String unpairTitle() {
        return pick("Unpair Coval", "解除 Coval 配对", "解除 Coval 配對");
    }

    static String unpairSummary() {
        return pick(
                "Revoke pinned certificate and disconnect immediately.",
                "清除已钉扎证书指纹并立即断开连接。",
                "清除已釘扎憑證指紋並立即斷開連線。");
    }

    static String passwordTitle() {
        return pick(
                "Allow remote input in password fields",
                "允许在密码框接受远程盲打",
                "允許在密碼框接受遠端盲打");
    }

    static String passwordSummary() {
        return pick(
                "Off by default. Blocks remote typing into password inputs unless explicitly opted in.",
                "默认关闭，开启后才允许在密码输入框接收远程键盘输入。",
                "預設關閉，開啟後才允許在密碼輸入框接收遠端鍵盤輸入。");
    }

    static String denylistTitle() {
        return pick("App denylist", "应用黑名单", "應用黑名單");
    }

    static String denylistEmpty() {
        return pick(
                "No blocked apps. Tap to add package names separated by commas.",
                "暂无屏蔽应用，点击可输入需要跳过协同的包名（逗号分隔）。",
                "暫無封鎖應用，點擊可輸入需要略過協同的套件名稱（逗號分隔）。");
    }

    static String denylistHint() {
        return "com.example.bank, com.example.vault";
    }
}
