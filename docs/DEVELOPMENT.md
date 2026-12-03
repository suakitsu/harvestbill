# HarvestBill 开发者文档与二次拓展指南

本文档面向希望阅读 **HarvestBill** 源码、二次开发、适配新支付渠道或拓展新玩法（如同步、预算、多账本、机器人推送、插件化主题等）的开发者。

---

## 1. 技术栈与运行环境

| 项目 | 选型 / 版本 |
| :--- | :--- |
| 语言与平台 | Kotlin / Android (`minSdk = 26`, `targetSdk = 35`, `compileSdk = 35`) |
| UI 框架 | Jetpack Compose (Material 3, BOM `2024.10.01`) + 原生 `WindowManager` 硬件加速悬浮窗 |
| 本地存储 | Room (`2.6.1`, SQLite) + Preferences DataStore (`1.1.1`) |
| 离线 OCR | ML Kit Text Recognition Chinese (`16.0.1`, 内置离线模型，不依赖 GMS) |
| 网络层 | OkHttp (`4.12.0`，仅用户手动开启 AI 兜底分类时按需调用) |
| 依赖注入 | 轻量手动容器，统一在 `AutoLedgerApp` 初始化，无复杂编译期框架负担 |
| 构建与测试 | Gradle 8.11.1 (JDK 17+) / JUnit 4 + `kotlinx-coroutines-test` |

---

## 2. 整体架构与数据流

HarvestBill 的核心思想是 **「采集层 -> 标准化候选账单 -> 去重合并 -> 三层分类 -> 交互确认/入账 -> 本地持久化 -> 响应式 UI」**。

```mermaid
flowchart TD
    A1["无障碍服务<br/>AutoLedgerAccessibilityService"] --> P1["语义解析器<br/>WeChat / Alipay / Ecommerce"]
    A2["通知监听服务<br/>PaymentNotificationService"] --> P2["通知与短信解析器<br/>NotificationBillParser"]
    A3["离线 OCR<br/>相册识图 / 摇一摇 / 悬浮球 / 空节点兜底"] --> P3["通用 OCR 解析器<br/>UniversalOcrBillParser"]
    A4["手动快记<br/>QuickRecordSheet"] --> DB

    P1 --> C["统一模型: BillCandidate"]
    P2 --> C
    P3 --> C

    C --> COORD["核心调度器<br/>BillCaptureCoordinator"]
    COORD --> DEDUP["多层防重与跨渠道合并<br/>BillDeduplicator"]
    DEDUP -->|DropDuplicate| LOG["写入捕获日志<br/>capture_logs"]
    DEDUP -->|MergeIntoExisting| DB["Room 本地数据库<br/>AutoLedgerDatabase"]
    DEDUP -->|AcceptNew| CLS["三层智能分类<br/>BillClassifier"]

    CLS -->|模式 A: 悬浮窗确认| OVERLAY["120Hz 悬浮确认卡<br/>ConfirmOverlayManager"]
    CLS -->|模式 B: 静默入账| NOTIF["通知提醒<br/>NotificationHelper"]

    OVERLAY -->|确认并学习规则| DB
    NOTIF --> DB
    DB --> VM["响应式状态层<br/>MainViewModel (StateFlow)"]
    VM --> UI["Compose 界面<br/>账单 / 统计 / 自动 / 设置"]
```

---

## 3. 代码目录与核心模块速查

源码根目录：`app/src/main/java/com/pocket/autoledger/`

### 3.1 应用入口与容器
- `AutoLedgerApp.kt`：全局单例容器（`database`、`settingsStore`、`repository`、`ocrEngine`、`aiClient`、`classifier`、`coordinator`、`debugOverlayManager`）。新增全局模块（如同步引擎、Webhook 分发器）时优先在此装配。
- `MainActivity.kt`：单 Activity 架构，承载 4 个主 Tab（账单 / 统计 / 自动 / 设置）、悬浮毛玻璃底栏（弹簧滑块）与中央快捷记账按钮。

### 3.2 数据层 (`data/`)
- `data/model/Enums.kt`：核心枚举与金额格式化工具 `MoneyFormat`（金额统一用 `Long` 类型**分**存储，严禁使用 `Float/Double` 存库）。
  - `TransactionType`：`EXPENSE("支出")`、`INCOME("收入")`、`TRANSFER("其他")`（数据库枚举名保留 `TRANSFER` 兼容老数据，UI 层展示为「其他」）。
  - `PaymentChannel`：支付渠道枚举（微信、支付宝、京东、淘宝、美团、抖音、拼多多、云闪付、银行卡、手动等）。
  - `CaptureSource`：`ACCESSIBILITY`、`NOTIFICATION`、`OCR`、`MANUAL`。
- `data/db/Entities.kt`：Room 4 张核心表定义。
- `data/db/Daos.kt`：各表 DAO 与统计聚合投影 `CategoryTotal`（支持单类型与全类型聚合）。
- `data/db/DefaultSeedData.kt`：内置分类与 160+ 中文商户关键词词库。
- `data/db/AutoLedgerDatabase.kt`：数据库实例与幂等初始化逻辑 `ensureSeeded()`（升级新增系统分类会自动 `IGNORE` 补齐）。
- `data/repository/LedgerRepository.kt`：所有数据读写、规则学习、CSV（带 UTF-8 BOM）与 JSON 备份/恢复的统一门面。
- `data/prefs/SettingsStore.kt`：所有开关与 AI 配置的 DataStore 封装。

### 3.3 自动识别与解析层 (`parser/`、`ocr/`、`service/`)
- `parser/BillCandidate.kt`：所有自动识别渠道的统一输出模型，含指纹构造 `buildFingerprint()` 与通用文本/金额清洗工具 `ParserUtils`（含 OCR 脏字符清洗 `stripOcrArtifacts()`）。
- `parser/WeChatScreenParser.kt`：微信支付成功页、红包、转账与账单详情语义解析，内置严格微信聊天页守卫。
- `parser/AlipayScreenParser.kt`：支付宝付款成功、个人收款码转账（归为支出并清洗支付方式括号尾注）与账单详情解析。
- `parser/EcommerceScreenParser.kt`：京东、淘宝、美团、抖音、拼多多、小红书、盒马、山姆、滴滴、高德、携程、12306、云闪付、数字人民币等 14+ App 支付结果页解析，内置「猜你喜欢/推荐流截断」防抓错推荐商品价格。
- `parser/NotificationBillParser.kt`：通知栏监听解析（微信/支付宝/电商/16+ 银行 App + 系统短信 `com.android.mms` 动账通知），自动过滤验证码与营销短信。
- `ocr/OfflineOcrEngine.kt`：ML Kit 中文离线 OCR 封装（支持 `Uri` 与 `Bitmap`）。
- `ocr/UniversalOcrBillParser.kt`：通用 OCR 账单解析器（先走专用解析器，再走通用语义启发式，内置 `normalizeOcrAmountLine()` 清洗图标粘连错误如 `4¥150.00 -> ¥150.00`）。
- `parser/BillDeduplicator.kt`：核心防重与跨渠道合并引擎。
- `service/AutoLedgerAccessibilityService.kt`：无障碍事件防抖、当前 Activity 跟踪、节点树采集、空节点 OCR 兜底、摇一摇触发与手动抓包入口。
- `service/PaymentNotificationService.kt`：`NotificationListenerService` 封装。
- `service/BillCaptureCoordinator.kt`：自动记账总控中心，串起权限开关校验 -> 弹窗活跃锁 -> 去重/合并 -> 分类 -> 悬浮窗或静默入账 -> 规则学习。
- `service/KeepAliveForegroundService.kt` / `ShakeTriggerManager.kt`：保活前台服务与摇一摇加速度监听。

### 3.4 智能分类层 (`classifier/`)
- `classifier/BillClassifier.kt`：三层分类流水线：
  1. `USER_MEMORY`：用户历史修改学到的精确商户规则（优先级 100）
  2. `RULE_KEYWORD`：内置词库与自定义包含/正则规则（优先级 50~95）
  3. `AI_FALLBACK`：前两层未命中时调用可选 AI 兜底，并将高置信结果反写为 `AI_LEARNED` 规则（优先级 80）
- `classifier/AiCategoryClient.kt`：OpenAI 兼容接口客户端，支持 DeepSeek 官方默认（`deepseek-flash` / `deepseek-v4-pro`）与任意第三方 Base URL + `GET /models` 模型列表拉取。

### 3.5 悬浮窗与界面层 (`overlay/`、`ui/`、`util/`)
- `overlay/ConfirmOverlayManager.kt`：纯 `WindowManager` 硬件加速悬浮确认卡（无焦点抢占开窗、按需拉起键盘、GPU `SCALE_X` 倒计时条、滑动胶囊切换类型、1:1 上滑忽略手势、原地修改类型/金额/商户/分类/备注）。
- `overlay/DebugDumpOverlayManager.kt`：开发者调试悬浮球（一键 OCR 识屏 + 一键抓取无障碍节点树入日志）。
- `ui/MainViewModel.kt`：统一 UI 状态（`BillTypeFilter`、`MonthlySummary`、`displayedTransactions`、`categoryTotals`、`permissionHealth` 等）。
- `ui/screens/`：`LedgerScreen.kt`（首页账单）、`StatsScreen.kt`（四维统计与交互图表）、`AutoCenterScreen.kt`（自动记账开关、HyperOS 向导、模拟测试与日志）、`SettingsScreen.kt`（AI 配置、规则库、分类管理、导入导出）。
- `ui/components/`：
  - `GlassSegmentedControl.kt`：通用毛玻璃弹簧滑动分段胶囊。
  - `QuickRecordSheet.kt`：带加减计算器的快速记一笔/编辑弹窗。
  - `BrandMark.kt`：纯矢量几何 Brand Logo（零位图/零 Emoji）。
- `ui/theme/Theme.kt`：清爽毛玻璃配色系统与分类矢量图标映射表。
- `util/HyperOsHelper.kt` & `NotificationHelper.kt`：小米 HyperOS 权限检测与直达跳转工具、静默入账通知构造。

---

## 4. 数据库 Schema 说明

数据库文件名：`auto_ledger.db`（当前 `version = 1`）。

| 表名 | 核心字段 | 唯一/查询索引 | 说明 |
| :--- | :--- | :--- | :--- |
| `categories` | `id`, `name`, `type`, `iconKey`, `colorHex`, `sortOrder`, `isSystem` | `UNIQUE(name, type)` | 分类字典，支持系统预置与自定义 |
| `transactions` | `id`, `amountCents`, `type`, `categoryId`, `categoryName`, `merchant`, `paymentChannel`, `paymentMethod`, `note`, `timestamp`, `captureSource`, `rawSummary`, `fingerprint` | `INDEX(timestamp)`, `INDEX(fingerprint, timestamp)` | 账单主表；`amountCents` 单位为分 |
| `merchant_rules` | `id`, `keyword`, `matchMode`, `categoryId`, `categoryName`, `transactionType`, `priority`, `source`, `hitCount`, `updatedAt` | `UNIQUE(keyword, matchMode, transactionType)` | 商户自动分类记忆与关键词规则 |
| `capture_logs` | `id`, `timestamp`, `source`, `packageName`, `status`, `summary`, `rawText` | `INDEX(timestamp)` | 识别/合并/忽略/调试抓包日志（自动保留最新 200 条） |

> **数据库升级提醒**：如果你新增表或字段（如多账本 `ledgerId`、预算表 `budgets`），请务必升级 `AutoLedgerDatabase` 的 `version` 并提供 `Migration(1, 2)`，避免覆盖安装时破坏用户已有本地账单数据。

---

## 5. 二次开发与拓展玩法指南

下面列出最常见的 7 类拓展玩法与精确代码切入点。

### 玩法 1：适配新的支付 / 电商 / 生活 App（无障碍解析器）

1. **真机采集页面节点**：在 App「自动」页开启「调试悬浮球」，打开目标 App 的支付成功页，点击悬浮球抓包，回到「自动 -> 识别日志」复制完整节点文本。
2. **注册目标包名**：
   - 通用电商/生活类：直接在 `EcommerceScreenParser.kt` 的 `SUPPORTED_PACKAGES`（或对应映射表）中加入包名及 `PaymentChannel`（必要时在 `Enums.kt` 补充新渠道枚举）。
   - 独立复杂逻辑类：参考 `AlipayScreenParser.kt` 新建 `XxxScreenParser.kt`，输入 `List<String>`，输出 `BillCandidate?`。
3. **注册无障碍过滤**：
   - 在 `AutoLedgerAccessibilityService.kt` 的 `isSupported` 与 `when` 分支接入新解析器。
   - 同步检查 `app/src/main/res/xml/accessibility_service_config.xml`（如果限定了 `packageNames`，需同步添加或保持全包监听由代码过滤）。
4. **编写单元测试**：在 `app/src/test/java/com/pocket/autoledger/parser/BillParserAndDedupTest.kt` 中粘贴脱敏后的页面文本节点，验证正常页能准确提取、下单确认页/推荐流不会误触发。

### 玩法 2：扩展银行短信 / 通知栏模板

- 编辑 `parser/NotificationBillParser.kt`：
  - 在包名白名单或银行关键词列表中补充新银行/支付机构；
  - 确保验证码、额度营销、广告推送被 `IGNORE_HINTS` 拦截（注意不要用过宽泛的单词如 `"额度"`，以免误杀含 `"可用额度"` 的真实信用卡消费短信）；
  - 返回 `BillCandidate(source = CaptureSource.NOTIFICATION, ...)` 后，会自动享受 `BillDeduplicator` 的 20 秒跨渠道合并能力（例如把京东页面和招商银行尾号短信自动合成同一笔完整账单）。

### 玩法 3：扩展记账后的自动化联动（Webhook / 机器人 / Notion / WebDAV 同步）

最佳钩子位置在 **`LedgerRepository.kt`**（覆盖手动记账与自动记账）或 **`BillCaptureCoordinator.saveDirectly()`**（仅自动捕获）：

1. 在 `SettingsStore.kt` 的 `AppSettings` 与 `Keys` 中新增配置项（例如 `webhookUrl`、`webdavUrl`、`syncEnabled`）。
2. 新建扩展包如 `com.pocket.autoledger.sync` 或 `com.pocket.autoledger.webhook`，利用现有 `OkHttpClient` 异步上报或同步 JSON。
3. 在 `AutoLedgerApp.kt` 实例化你的扩展服务，并在 `LedgerRepository.insertTransaction()` / `updateTransaction()` / `deleteTransaction()` 后触发异步事件流（建议用 `SharedFlow<TransactionEvent>` 解耦，避免阻塞本地落库）。
4. 在 `SettingsScreen.kt` 新增对应设置卡片与一键测试按钮。

### 玩法 4：定制 AI 分类策略或新增 AI 财务助手玩法

- **微调分类 Prompt**：直接修改 `classifier/AiCategoryClient.kt` 中的 system/user prompt，例如支持让 AI 同时输出「标签（如可报销/出差/情绪消费）」或「标准化商户名」。
- **新增 AI 月度复盘 / 消费建议**：复用 `AiCategoryClient` 的 Base URL / API Key / Model 配置，将 `LedgerRepository` 聚合后的月度 `CategoryTotal` 脱敏摘要发送给模型，在 `StatsScreen.kt` 新增「AI 月度复盘卡片」。
- **隐私红线**：向外部模型发送数据时仅传脱敏摘要，切勿上传用户本地路径、真实姓名或敏感备注。

### 玩法 5：拓展预算管理、多账本、周期订阅或资产账户

- **月度/分类预算提醒**：
  - 在 `Entities.kt` 新增 `BudgetEntity(month, categoryId, limitCents)`；
  - 在 `LedgerScreen.kt` 顶部毛玻璃总览卡展示剩余预算进度条；
  - 在 `BillCaptureCoordinator.saveDirectly()` 入账后检查当月累计是否超预算，超额时通过 `NotificationHelper` 发出提醒。
- **周期账单（房租/会员自动续费）**：
  - 引入 `WorkManager` 每日定时检查周期模板表并写入 `LedgerRepository`。
- **多账本 / 报销标记**：
  - 在 `TransactionEntity` 扩展 `bookId` 或 `tags`（JSON 字符串），在 `MainViewModel` 暴露切换 `StateFlow` 即可无缝联动首页与统计页。

### 玩法 6：定制 UI 主题皮肤与交互组件

- **视觉规范**：当前默认采用清爽简约毛玻璃（`Theme.kt` 中的 `Glass*` 色板），全局坚持**零 Emoji**、纯矢量图标设计。
- **复用动效组件**：
  - 凡是 2~4 项切换场景，直接复用 `ui/components/GlassSegmentedControl.kt`，自动获得弹簧物理滑块与色彩渐变。
  - 若想扩展多主题/暗黑模式，可将 `Theme.kt` 的顶层颜色常量升级为 `CompositionLocalProvider(LocalGlassPalette provides ...)`，并同步将当前主色透传给 `ConfirmOverlayManager`。
- **修改顶部悬浮弹窗注意**：`ConfirmOverlayManager.kt` 为原生 `WindowManager` 视图（不依赖 Activity/Compose 生命周期），修改交互时务必保持：
  - 初始携带 `FLAG_NOT_FOCUSABLE or FLAG_HARDWARE_ACCELERATED` 防止抢焦点卡顿；
  - 点击 `EditText` 时再按需移除 `FLAG_NOT_FOCUSABLE` 拉起键盘；
  - 动效优先使用 `ViewPropertyAnimator` / `ObjectAnimator` 操作 `translationY`、`alpha`、`scaleX`，避免在高频回调中触发 `requestLayout()`。

### 玩法 7：新增桌面小组件（Glance Widget）或报销单导出

- **桌面今日支出/快记小组件**：直接查询 `AutoLedgerDatabase.getInstance(context).transactionDao()`，点击「+」可通过 DeepLink/Intent 唤起 `MainActivity` 并直接展开 `QuickRecordSheet`。
- **自定义导出格式（如 Beancount / Markdown / 报销 PDF）**：参考 `LedgerRepository.exportCsv()` 新增导出方法，并在 `SettingsScreen.kt` 绑定 `ActivityResultContracts.CreateDocument`。

---

## 6. 防重与防误触设计原理（避坑必读）

二次开发解析器或触发逻辑时，理解以下三道保护可以大幅降低误记/重记：

1. **微信聊天页全链路隔离**：
   - `AutoLedgerAccessibilityService` 监控 `TYPE_WINDOW_STATE_CHANGED` 的 Activity 类名，禁止在 `ChattingUI`、`LauncherUI`、`SnsTimeLineUI` 等页面转场瞬间触发静默自动 OCR。
   - `WeChatScreenParser` 与 `UniversalOcrBillParser` 均校验聊天页特征（语音/键盘/表情/通话栏）及独立回执锚点，避免聊天记录里的历史转账气泡误触发。
2. **OCR 图标粘连清洗**：
   - 支付气泡里的勾选圆圈、边框竖线常被 OCR 粘连成 `4¥150.00` 或 `|转账`，统一由 `UniversalOcrBillParser.normalizeOcrAmountLine()` 与 `ParserUtils.stripOcrArtifacts()` 预处理。
3. **四层防重与跨渠道合并 (`BillDeduplicator`)**：
   - **手动忽略冷却（5 分钟）**：用户在悬浮窗点「忽略」或上滑关闭后，短时间内不再重复弹出；
   - **完全相同页面快照冷却（30 分钟）**：重复打开同一账单/聊天页不会二次识别；
   - **同商户重复浏览窗口（2 分钟，内存 + 数据库双校验）**：即使页面时间微变也能拦住重复弹窗；
   - **跨渠道合并窗口（20 秒）**：电商成功页与银行动账短信在 20 秒内到达时，自动合并商户名与精确银行卡尾号为同一笔账单。

---

## 7. 本地开发、测试与调试命令

### 7.1 环境准备
在项目根目录创建 `local.properties`（已被 `.gitignore` 忽略，切勿提交）：

```properties
sdk.dir=/path/to/your/android-sdk
```

### 7.2 常用 Gradle 命令

```bash
# 运行全部 JVM 单元测试（推荐每次改解析器/防重逻辑后必跑）
./gradlew testDebugUnitTest --no-daemon

# 编译 Debug APK（产物位于 app/build/outputs/apk/debug/app-debug.apk）
./gradlew assembleDebug --no-daemon
```

Windows PowerShell 示例：

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug --no-daemon
```

### 7.3 真机调试技巧（尤其针对小米 HyperOS）
- **应用内免真付款联调**：进入「自动」页底部，使用内置的微信 / 支付宝 / 京东 / 美团模拟付款按钮，可直接测试悬浮弹窗动效、分类规则与统计刷新。
- **ADB 快速安装与查看日志**：

```bash
# 覆盖安装（保留已有本地账单数据与无障碍配置）
adb install -r app/build/outputs/apk/debug/app-debug.apk

# 过滤应用日志
adb logcat -s AutoLedger:D AndroidRuntime:E
```

- **小米 HyperOS 权限清单**：Android 13+ 安装侧载 APK 后，需在「应用信息 -> 右上角允许受限制的设置」解锁无障碍权限，并开启「悬浮窗 + 后台弹出界面 + 自启动 + 省电策略无限制」。

---

## 8. 开发约定与隐私安全规范

- **金额精度**：所有业务层与数据库金额一律使用 `Long`（单位：分），展示层统一调用 `MoneyFormat`。
- **零隐私泄露**：严禁在代码、测试样例、注释或日志提交中写入真实人名、银行卡号、手机号、API Key 或本地绝对路径；测试数据请使用脱敏占位符（如「示例好友」「示例商户」）。
- **保持纯本地优先**：新增云同步、AI 或 Webhook 等网络功能时，默认关闭，必须由用户主动配置并开启。
- **分支与提交**：仓库维护单一 `main` 分支，提交前请确保 `./gradlew testDebugUnitTest assembleDebug` 全部通过。
