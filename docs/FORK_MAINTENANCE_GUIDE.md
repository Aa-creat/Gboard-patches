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
* **核心功能**：自定义字体默认开启（`emoji_only`）；语言模型默认关闭（开启后各模型默认预设 `pixel_20261027`）；设置界面语言默认 `zh-Hant`；默认启用工具栏数量控制（6 项）、无障碍布局、强制分割键盘、关闭主动建议按钮、空格键光标触控板、蓝牙麦克风覆盖、高级语音（`advanced`）与繁中标点、手动隐身模式、英文长按快捷（快捷操作置于首位 `first`）/上滑大写、拉丁地球键忽略间隔 `100ms`、现代按键触感（按键震动强度控制）；悬浮网页搜索默认开启且初始高度 `50%`；工具栏编辑按钮（`Toolbar Editing Buttons`）与常用片段（`Snippets`）默认关闭（与磨砂玻璃、圆角键盘、第二排工具列、简化计算器、下拉收起键盘、空格键 Logo、注音底排权重保持默认关闭）。
* **剪贴板与 OCR**：剪贴板默认开启、3 列显示、关闭倒计时与序号、保留上限 `100` 条、自定义保留时长 `1440` 分钟（24h）、单条字数上限 `100,000`；OCR 默认引擎 `chinese`。
* **AI 写作工具**：默认开启（全键盘适用），默认后端 `GBOARD_SERVER`（保留本地 AICore 不可用时自动回退至服务端开关默认开启）。

### 可参考改进（来自 `Akshayykadam/PixelBoard`）
* **Backend Pipeline Selection（推理后端切换/回退）**：在现有 `PRIVATE_INFERENCE_AICORE` 与 `GBOARD_SERVER` 基础上，完善非 Pixel 设备在本地 AICore 不可用时自动/一键回退至 Google 云端推理的机制与状态提示。
* **Rambler 旋转宽限期**：屏幕旋转时增加约 1.5 秒宽限期，防止配置重建直接打断语音听写会话。
* **Undo Unlimited（Undo 无上限）**：移除 `UndoStack` 的分块数量与 `65,536` 字符历史缓冲区上限（`GboardUndoUnlimitedPatch.kt`）。
* **Translate Limit Removal（翻译字数限制解除）**：移除 `TranslateKeyboard` 输入框与查询长度限制，并在 `GboardTranslateRuntime.java` 中对超长请求自动分段翻译与拼接（`GboardTranslateLimitPatch.kt`）。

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
   * 检查 `GboardClipboardSettingsFeature.java`（无 Web Clipboard 入口）与 `GboardTopRowPanelRuntime.java` / `GboardTopRowPanelAccessPointContribution.java` / `GboardTopRowSwipeSlotEditorDialog.java`（禁用 QuickJS 脚本执行，仅保留纯文本片段 `PlainTextAction`）。
   * 确认 `GboardPatchRegistry.kt`、`RuntimeAbi.kt` 与 `GboardKeyboardLayoutSettingsGroupFeature.java` 中的 Custom Font 挂载完好。
3. **目录、绑定与校验和同步**：
   * 更新 `patches-list.json`（可通过 `.\gradlew :patches:generatePatchesList` 自动生成）与 `patches/src/main/resources/gboard/gboard-port-product-catalog.json`（确认 `custom_font` 与兼容版本号完整，且不含 `web_clipboard` / `lan_ftp`）。
   * 从 `patches/src/main/resources/gboard/gboard-version-bindings.json` 中剔除已移除模块独有的绑定（如 `web_clipboard_create`，当前有效绑定数为 `236`），并同步更新 `GboardPortProductCatalogContractTest.kt` 与 `TargetBindingCompilerTest.kt`（含 `AUTHORITATIVE_SOURCE_SHA256`）。
   * 重新生成 SHA-256（须为纯小写、无 BOM、无尾随换行）：
     ```powershell
     (Get-FileHash -Path "patches\src\main\resources\gboard\gboard-port-product-catalog.json" -Algorithm SHA256).Hash.ToLower() | Out-File -Encoding ascii -NoNewline "patches\src\main\resources\gboard\gboard-port-product-catalog.sha256"
     ```
   * 刷新设置搜索索引快照（确保移除 `WebClipboard` / `LanFtp` 并纳入 `CustomFont` 等新入口）：
     ```powershell
     .\gradlew :extensions:extension:testDebugUnitTest -PupdateSettingsSearchIndex=true
     ```
4. **测试与构建验证**：
   ```powershell
   .\gradlew :patches:test
   .\gradlew :extensions:extension:lintDebug :patches:assemble
   ```
   > 说明：`:extensions:extension:testDebugUnitTest` 中约 39 项上游默认配置断言（英文默认界面、默认关闭开关等）会因本 Fork 的个人备份默认值（`zh-Hant`、默认开启等）产生预期失败；`:patches:test`（272 项）、`lintDebug` 与 `assemble` 必须 100% 通过。
5. **Release 与 Tag 发布规范**：
   * Morphe 客户端依赖 GitHub Release 产物进行实机测试，**每次同步或功能修改后都必须发布 Release**。
   * **严禁打比上游超前的 Tag**：版本号严格跟随 `upstream` 当前最高正式版 Tag（如当前上游为 `v5.0.1` / Gboard `18.8.3`，本 Fork 亦使用 `v5.0.1`，禁止自行递增为 `v5.0.2` / `v5.1.0`）。
   * **同版本重发复用原 Tag**：若当前版本发现问题需修复重发，直接将原 Tag 强制指向最新 `main` 提交并强推以重新触发 Release 工作流：
     ```powershell
     git push origin main
     git tag -f v5.0.1
     git push -f origin v5.0.1
     ```

---

## 4. 常见避坑

1. **Manifest XML 属性重复 (`Attribute already specified`)**：Gboard split manifest 解包后可能非 namespace-aware，增删属性务必使用 `GboardManifestXmlUtils.kt` 的 `setManifestAndroidAttribute` / `removeManifestAndroidAttribute`。
2. **Catalog / Bindings 校验失败 (`sha256 mismatch` / `REVIEWED_BINDINGS_INVALID`)**：修改 `gboard-port-product-catalog.json` 后必须重算 `gboard-port-product-catalog.sha256`，并确保 `gboard-version-bindings.json` 不含已剔除模块的绑定（如 `web_clipboard_create`）。
3. **Gboard 升级类混淆变化**：若字节码定位失败，在目标 APK dex 中检索核心类（如 `SoftKeyView`、`AutoCenterScaleTextView`、`EmojiView`），向 `GboardCustomFontPatch.kt` 的候选列表（如 `AUTO_CENTER_SCALE_TEXT_VIEW_CANDIDATES`）追加新类名即可（`18.8.3` 已验证上述类名保持不变）。
4. **Release CI 依赖拉取权限**：`.github/workflows/release.yml` 保持使用仓库内置 `secrets.GITHUB_TOKEN` 访问 `MorpheApp/registry`，避免同步上游 `secrets.MORPHE_PACKAGES_TOKEN` 后因个人 PAT 过期导致构建失败。
5. **本地测试 JDK 与镜像**：运行 `:extensions:extension:testDebugUnitTest`（含 Robolectric）时需使用 JDK 21，避免默认 JDK 25 触发 ASM `ClassReader` 报错；若 `repo.maven.apache.org` 触发 `429 Too Many Requests`，可通过 Gradle init-script 将 Maven Central 与 `robolectric.dependency.repo.url` 重定向至 `https://maven-central.storage-download.googleapis.com/maven2/`。
