# Gboard-patches Fork 维护指南

> **适用对象**：接手本仓库的 AI Agent 或人类维护者。
> **核心原则**：紧跟母仓库 (`jasonwu1994/Gboard-patches`) 演进；严守**零网络服务/纯离线**隐私红线；保留并维护 **Custom Font & Modern Emoji** 自有功能。

---

## 1. 仓库定位与隐私红线

本仓库 (`Aa-creat/Gboard-patches`) 以 `upstream` (`jasonwu1994/Gboard-patches`) 为主干，剔除所有网络监听与外部脚本执行能力，仅保留纯离线增强与自有字体功能：

| 模块 | 上游 (`upstream`) | 本 Fork | 维护要求 |
| :--- | :---: | :---: | :--- |
| **Web Clipboard / LAN FTP** | 包含 HTTP / FTP 服务 | ❌ 移除 | 禁止引入 `org.apache.ftpserver`、`org.apache.mina`、NanoHTTPD、Netty 等网络库 |
| **QuickJS 网络脚本** | 包含 `.so` 与网络请求 | ❌ 移除 | 禁止 `libgboardpatches_quickjs.so`；Top Row Swipe 仅保留纯文本动作 (`PlainTextAction`) |
| **敏感 Manifest 组件** | 声明后台传输服务 | ❌ 移除 | 禁止声明 `LanFtpService`、`LanFtpTileService`、`ClipboardSyncService`、`WebClipboardTileService` |
| **Custom Font & Modern Emoji** | 无 | ✨ 自有 | 保留字节码补丁、运行时加载与设置入口 |

---

## 2. 自有功能与默认配置

### Custom Font & Modern Emoji
解决定制系统 Emoji 缺失/豆腐块问题，支持动态导入 `.ttf` / `.otf` 与预置字体。
* **补丁**：`patches/.../features/font/GboardCustomFontPatch.kt`、`GboardCustomFontFeatureMarkerPatch.kt`
* **运行时与设置**：`GboardCustomFontRuntime.java`、`GboardCustomFontSettings.java`、`GboardCustomFontSettingsFeature.java`
* **挂载点**：`GboardPatchRegistry.kt`、`RuntimeAbi.kt` (`CUSTOM_FONT_RUNTIME_*`)、`GboardKeyboardLayoutSettingsGroupFeature.java`、`GboardFlagStoreColdStartInitializer.java`

### 定制默认设置（对齐个人备份）
首次安装/无配置时的默认值已按个人备份固化在 `extensions/.../extension/` 各 `*Settings.java` 中：
* **核心功能**：自定义字体默认开启（`emoji_only`）；语言模型默认启用 `pixel_20261027`；设置界面语言默认 `zh-Hant`；启用工具栏数量控制（6 项）、空格键光标触控板、蓝牙麦克风覆盖、高级语音繁中标点、手动隐身模式、英文长按快捷/上滑大写、拉丁地球键忽略间隔 `100ms`；悬浮网页搜索默认高度 `50%`。
* **剪贴板与 OCR**：剪贴板 3 列显示、关闭倒计时与序号、保留上限 `100` 条、自定义保留时长 `1440` 分钟（24h）、单条字数上限 `100,000`；OCR 默认引擎 `chinese`。
* **AI 写作工具**：默认后端 `PRIVATE_INFERENCE_AICORE`。

### 可参考改进（来自 `Akshayykadam/PixelBoard`）
* **Backend Pipeline Selection（推理后端切换/回退）**：在现有 `PRIVATE_INFERENCE_AICORE` 与 `GBOARD_SERVER` 基础上，完善非 Pixel 设备在本地 AICore 不可用时自动/一键回退至 Google 云端推理的机制与状态提示。
* **Rambler 旋转宽限期**：屏幕旋转时增加约 1.5 秒宽限期，防止配置重建直接打断语音听写会话。

---

## 3. 上游同步 SOP

当 `upstream` 发布新版本或适配新版 Gboard 时，按以下步骤同步：

1. **拉取并合并上游**：
   ```powershell
   git fetch upstream --tags
   git checkout main
   git merge upstream/main
   ```
2. **隐私净化审查**：
   * 若上游新增或修改 `lanftp`、`webclipboard`、`quickjs` 相关文件，直接 `git rm -rf` 删除。
   * 检查 `extensions/extension/build.gradle.kts`，确保无 `ftpserver`、`mina` 依赖及 QuickJS 构建任务。
   * 检查 `GboardClipboardSettingsFeature.java`（无 Web Clipboard 入口）与 `GboardTopRowSwipeRuntime.java`（仅纯文本插入）。
   * 确认 `GboardPatchRegistry.kt`、`RuntimeAbi.kt` 与 `GboardKeyboardLayoutSettingsGroupFeature.java` 中的 Custom Font 挂载完好。
3. **目录与校验和同步**：
   * 更新 `patches-list.json` 与 `patches/src/main/resources/gboard/gboard-port-product-catalog.json`（确认 `custom_font` 与兼容版本号完整）。
   * 重新生成 SHA-256（须为纯小写、无 BOM、无尾随换行）：
     ```powershell
     (Get-FileHash -Path "patches\src\main\resources\gboard\gboard-port-product-catalog.json" -Algorithm SHA256).Hash.ToLower() | Out-File -Encoding ascii -NoNewline "patches\src\main\resources\gboard\gboard-port-product-catalog.sha256"
     ```
4. **测试与构建验证**：
   ```powershell
   .\gradlew test --continue
   .\gradlew assemble
   ```
5. **Release 与 Tag 发布规范**：
   * Morphe 客户端依赖 GitHub Release 产物进行实机测试，**每次同步或功能修改后都必须发布 Release**。
   * **严禁打比上游超前的 Tag**：版本号严格跟随 `upstream` 当前最高正式版 Tag（如上游为 `v4.5.0`，本 Fork 亦使用 `v4.5.0`，禁止自行递增为 `v4.5.1` / `v4.6.0`）。
   * **同版本重发复用原 Tag**：若当前版本发现问题需修复重发，直接将原 Tag 强制指向最新 `main` 提交并强推以重新触发 Release 工作流：
     ```powershell
     git push origin main
     git tag -f v4.5.0
     git push -f origin v4.5.0
     ```

---

## 4. 常见避坑

1. **Manifest XML 属性重复 (`Attribute already specified`)**：Gboard split manifest 解包后可能非 namespace-aware，增删属性务必使用 `GboardManifestXmlUtils.kt` 的 `setManifestAndroidAttribute` / `removeManifestAndroidAttribute`。
2. **Catalog 校验失败 (`sha256 mismatch`)**：修改 `gboard-port-product-catalog.json` 后必须立即重算 `gboard-port-product-catalog.sha256`。
3. **Gboard 升级类混淆变化**：若字节码定位失败，在目标 APK dex 中检索核心类（如 `SoftKeyView`、`AutoCenterScaleTextView`、`EmojiView`），向 `GboardCustomFontPatch.kt` 的候选列表（如 `AUTO_CENTER_SCALE_TEXT_VIEW_CANDIDATES`）追加新类名即可。
4. **Release CI 依赖拉取权限**：`.github/workflows/release.yml` 保持使用仓库内置 `secrets.GITHUB_TOKEN` 访问 `MorpheApp/registry`，避免同步上游 `secrets.MORPHE_PACKAGES_TOKEN` 后因个人 PAT 过期导致构建失败。
5. **本地测试 JDK 版本**：运行 `:extensions:extension:testDebugUnitTest`（含 Robolectric）时需使用 JDK 21（如 `D:\Android\.gradle\jdks\eclipse_adoptium-21-amd64-windows.2`），避免默认 JDK 25 触发 ASM `ClassReader` 报错。
