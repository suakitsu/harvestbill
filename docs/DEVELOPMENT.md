# HarvestBill 开发者文档与二次拓展指南

本文档面向希望阅读 **HarvestBill（v2.4.2，MIT License）** 源码、二次开发、编写外置捕获规则、适配新支付渠道或拓展 Android / iOS 双端同步功能的开发者。

---

## 1. 技术栈与运行环境

| 项目 | 选型 / 版本 |
| :--- | :--- |
| 语言与平台 | Kotlin / Android (`minSdk = 26`, `targetSdk = 35`, `compileSdk = 35`) |
| UI 框架 | Jetpack Compose (Material 3, BOM `2024.10.01`) + 原生 `WindowManager` 硬件加速悬浮窗 |
| 本地存储 | Room (`2.6.1`, SQLite, Schema `version = 7`) + Preferences DataStore (`1.1.1`) |
| 凭据安全 | Android Keystore AES-GCM 加密 + `network_security_config.xml` 强制 HTTPS |
| 离线 OCR | ML Kit Text Recognition Chinese (`16.0.1`, 内置离线模型，不依赖 GMS) |
| 定时调度 | `AlarmManager`（精确主闹钟 + 非精确备份闹钟）+ `BroadcastReceiver` 多事件恢复 |
| 网络与同步 | OkHttp (`4.12.0`，仅用户主动开启 AI、规则热更新或多人共享 WebDAV 同步时按需调用) |
| 依赖注入 | 轻量手动容器，统一在 `AutoLedgerApp` 初始化 |
| 构建与测试 | Gradle 8.11.1 (JDK 17+) / JUnit 4 + `kotlinx-coroutines-test`（90 项单元测试） |

---

## 2. 整体架构与数据流

HarvestBill 的核心数据流由**「多渠道无感捕获」「定时记账引擎」「语音/AI 管家」「手动快记」**四条入口汇聚至 `LedgerRepository` 与 `AutoLedgerDatabase`，并通过 `LedgerChangeListener` 与 `StateFlow` 驱动账单界面、四维统计与 2.5D 丰收庄园实时联动。

```mermaid
flowchart TD
    A1["无障碍服务<br/>AutoLedgerAccessibilityService"] --> P1["内置与外置动态规则解析<br/>WeChat / Alipay / QQ / Ecommerce / DynamicRuleEngine"]
    A2["通知监听服务<br/>PaymentNotificationService"] --> P2["通知与短信解析器<br/>NotificationBillParser"]
    A3["离线 OCR<br/>通知栏直达 / 控制中心磁贴 / 摇一摇 / 相册"] --> P3["通用 OCR 解析器<br/>UniversalOcrBillParser"]
    A4["定时记账调度器<br/>ScheduledBillScheduler + Planner"] --> REPO
    A5["统一快记与语音 AI 管家<br/>QuickRecordSheet / AiVoiceAssistantSheet"] --> REPO

    P1 --> C["统一候选模型: BillCandidate"]
    P2 --> C
    P3 --> C

    C --> COORD["核心调度器<br/>BillCaptureCoordinator"]
    COORD --> DEDUP["多层防重与跨渠道合并<br/>BillDeduplicator"]
    DEDUP -->|DropDuplicate| LOG["捕获日志<br/>capture_logs"]
    DEDUP -->|MergeIntoExisting| REPO["统一数据仓库<br/>LedgerRepository"]
    DEDUP -->|AcceptNew| CLS["三层智能分类<br/>BillClassifier"]

    CLS -->|模式 A: 悬浮确认| OVERLAY["120Hz 悬浮确认卡<br/>ConfirmOverlayManager"]
    CLS -->|模式 B: 静默入账| NOTIF["静音入账通知<br/>NotificationHelper"]

    OVERLAY -->|确认并学习规则| REPO
    NOTIF --> REPO
    REPO --> DB["Room 本地数据库 (v7)<br/>AutoLedgerDatabase"]
    REPO <--> SYNC["端到端加密 WebDAV 同步<br/>SharedLedgerSyncManager"]
    REPO -->|LedgerChangeListener| FARM["2.5D 丰收庄园引擎<br/>FarmEngine"]
    DB --> VM["响应式状态层<br/>MainViewModel (StateFlow)"]
    VM --> UI["Compose 3-Tab + 独立 '+' 界面<br/>账单 / 统计 / 设置"]
```

---

## 3. 代码目录与核心模块速查

源码根目录：`app/src/main/java/com/pocket/autoledger/`

### 3.1 应用入口与导航容器
- `AutoLedgerApp.kt`：全局单例容器（`database`、`settingsStore`、`farmEngine`、`repository`、`ocrEngine`、`aiClient`、`classifier`、`coordinator`、`debugOverlayManager`），启动时初始化通知渠道、动态规则、数据库并触发到期定时记账同步。
- `MainActivity.kt`：单 Activity 架构，承载 3-Tab 磨砂胶囊底栏（**账单 / 统计 / 设置**，缺失必开权限时设置图标自动亮红点）+ 右侧独立圆形 **`+`** 按钮（轻点打开四合一记账面板，长按直达语音 AI），以及 2.5D 丰收庄园沉浸式全屏转场。

### 3.2 数据层 (`data/`、`export/`)
- `data/model/Enums.kt`：核心枚举与 `MoneyFormat`（金额统一采用 `Long` 单位分存储，`BigDecimal` 解析，上限 `999,999,999,999.99` 元）：
  - `TransactionType`：`EXPENSE("支出")`、`INCOME("收入")`、`TRANSFER("其他")`
  - `PaymentChannel`：微信、支付宝、QQ、京东、淘宝、美团、抖音、拼多多、云闪付、银行卡、手动、其他
  - `CaptureSource`：`MANUAL`、`ACCESSIBILITY`、`NOTIFICATION`、`OCR`、`VOICE`、`AI_CHAT`、`SCHEDULED`
  - `ScheduleFrequency`：`DAILY("每天")`、`INTERVAL("每隔几天")`、`WEEKLY("每周")`、`MONTHLY("每月")`
- `data/db/Entities.kt` & `ChatEntities.kt` & `Daos.kt`：核心账本表、定时任务表、AI 对话历史表与 DAO 查询。
- `data/db/DefaultSeedData.kt`：内置收支分类与 160+ 中文高频商户规则。
- `data/db/AutoLedgerDatabase.kt`：Room `version = 7`，提供幂等平滑迁移链 `MIGRATION_1_2` → `MIGRATION_6_7` 与 `ensureSeeded()`。
- `data/repository/LedgerRepository.kt`：统一数据门面，负责事务化账单读写、多账本隔离查询、同步 UUID 维护与确定性 LWW 合并、重复账单扫描、定时任务原子执行与防重、商户规则学习、CSV 与 JSON 备份/恢复。
- `data/prefs/SettingsStore.kt`：DataStore 设置存储，暴露 `LocalKeystoreCipher` 以 Android Keystore AES-GCM 加密存储 AI API Key、WebDAV 密码与共享房间密钥。
- `export/LedgerExportEngine.kt`：支持 CSV（UTF-8 BOM）与 XLSX 多工作表报表导出（大额聚合使用 `BigInteger` 防止溢出）。

### 3.2.1 多人共享与端到端加密同步 (`sync/`)
- `sync/SharedSyncCrypto.kt`：GZIP 压缩 + AES-256-GCM 认证加密（`HBENC1:<iv>:<ct>`，双向 8 MB 密文 / 16 MB 明文上限）与邀请口令编解码（`harvestbill-share://v1/...`，强制 HTTPS）。
- `sync/SharedBookMergeEngine.kt`：快照 JSON 编解码、严格全序冲突比较器（`max(updatedAt, deletedAt)` → 墓碑优先 → `originDeviceId` → 规范化 SHA-256，不依赖可变业务记账时间）及最少转账次数 AA 结算算法。
- `sync/WebDavSyncTransport.kt`：可插拔 `SharedSyncTransport` 接口与 OkHttp HTTPS WebDAV 实现（禁用跨站重定向、流式有界读取、`MKCOL` 405 二次校验、坚果云友好错误提示与 `WebDavHttpException` 状态码）。
- `sync/SharedLedgerSyncManager.kt`：互斥锁保护的同步编排器（同源 Origin 变更校验、包含本机远端分片的合并拉取、坏分片隔离、目录缺失 `404/409` 自动补建重试）。

### 3.3 自动识别、动态规则与定时引擎 (`parser/`、`ocr/`、`service/`)
- `parser/DynamicRuleEngine.kt` + `assets/default_capture_rules.json`：外置 JSON 规则引擎，支持内置默认规则、本地自定义规则覆盖以及 HTTPS 远程规则热更新。
- `parser/BillCandidate.kt` & `CaptureEvidence.kt`：统一候选账单模型与抓包证据脱敏清洗工具。
- `parser/WeChatScreenParser.kt`、`AlipayScreenParser.kt`、`QQScreenParser.kt`、`EcommerceScreenParser.kt`：覆盖主流钱包与 14+ 电商/生活 App 的支付结果页解析，内置聊天页守卫与推荐流截断。
- `parser/NotificationBillParser.kt`：通知栏监听解析（微信/支付宝/电商/16+ 银行 App + 系统短信动账通知）。
- `parser/NaturalLanguageBillParser.kt`：离线自然语言记账解析（支持多笔拆分、日期与金额表达解析）。
- `parser/UnmatchedBillAiFallback.kt`：未知账单脱敏 AI 兜底提取（含前置交易特征过滤与冷却防发热）。
- `parser/BillDeduplicator.kt`：多层防重与 20 秒跨渠道尾号合并引擎。
- `ocr/OfflineOcrEngine.kt` & `UniversalOcrBillParser.kt`：ML Kit 中文离线 OCR（含采样像素预算防 OOM）与通用语义解析。
- `service/AutoLedgerAccessibilityService.kt`、`PaymentNotificationService.kt`、`BillCaptureCoordinator.kt`：无障碍采集、通知监听与总控协调器。
- `service/KeepAliveForegroundService.kt` & `OcrQuickTileService.kt` & `ShakeTriggerManager.kt`：静音不折叠常驻通知、Android 系统快捷控制中心磁贴（`TileService`）、摇一摇识屏与多事件 `BootReceiver`（开机、时间/时区变更、覆盖升级）。
- `service/ScheduledBillPlanner.kt` & `ScheduledBillScheduler.kt`：
  - 纯 Kotlin 可测调度引擎：支持 `DAILY` / `INTERVAL`（2–365 天固定 `anchorDate` 节律）/ `WEEKLY`（7 位星期掩码）/ `MONTHLY`（1–31 日自动按当月天数与平闰年截断）。
  - 双层 `AlarmManager` 调度（精确主闹钟 + 抗撤权非精确备份闹钟 + 异常恢复重试 + 单轮 60 笔分批防广播超时）。

### 3.4 智能分类、悬浮窗与界面层 (`classifier/`、`overlay/`、`ui/`、`util/`、`farm/`)
- `classifier/BillClassifier.kt` & `AiCategoryClient.kt`：三层分类流水线与 OpenAI 兼容流式/非流式客户端（默认 DeepSeek 官方 `deepseek-chat` / `deepseek-reasoner`）。
- `overlay/ConfirmOverlayManager.kt` & `DebugDumpOverlayManager.kt`：原生 `WindowManager` 120Hz 硬件加速悬浮确认卡（含 `FLAG_SECURE` 隐私防录屏、空分类保护）与调试抓包悬浮球。
- `ui/MainViewModel.kt`：统一响应式状态层（账单筛选、四维统计、AI 管家会话与撤销栈、权限健康、规则状态与定时记账管理）。
- `ui/screens/LedgerScreen.kt`、`StatsScreen.kt`、`SettingsScreen.kt`：三页核心界面（设置页已整合原自动中心，含健康仪表盘、必开权限标红、HyperOS 4 步向导、定时记账卡片与 5 组折叠设置）。
- `ui/components/`：`QuickRecordSheet.kt`（顶部 `手动 | 语音AI | 识图 | 定时` 四合一入口 + 目标共享账本提示 + 计算器）、`SharedBookManagerSheet.kt`（多账本切换、3 步坚果云引导创建、剪贴板自动检测口令加入、内联错误提示、退出未同步改动保护）、`ScheduledBillEditorSheet.kt`（四周期定时器与快捷模板）、`AiVoiceAssistantSheet.kt`、`GlassSegmentedControl.kt`、`InAppFloatingAiOrb.kt`、`BrandMark.kt`。
- `farm/`：独立 2.5D 丰收庄园模块（通过 `LedgerChangeListener` 订阅账单变更，与核心记账解耦）。
- `util/HyperOsHelper.kt` & `NotificationHelper.kt` & `VoiceRecognizerHelper.kt` & `AppUpdateManager.kt`：小米 HyperOS 权限检测跳转、静音不折叠守护通知（`auto_ledger_keep_alive_v3`）、系统语音识别封装，以及手动应用内更新检查、SHA-256 与签名证书校验、APK 安装唤起。

### 3.5 iOS 原生伴侣端 (`ios/` & `.github/workflows/ios-ipa.yml`)
独立于 Android 与 `farm/` 模块，采用 **SwiftUI + SwiftData + CryptoKit + Vision + AppIntents** 实现，最低系统 **iOS 17.0**，使用 **XcodeGen**（`ios/project.yml`）管理工程并通过 GitHub Actions `macos-15` 免费构建无签 `.ipa`（支持 SideStore / AltStore / Sideloadly / Feather 自签安装）：
- `ios/HarvestBill/Models/LedgerModels.swift`：SwiftData 数据模型（`LedgerBook`、`BillTransaction`）、复合唯一键与严格 `Int64` 分金额校验。
- `ios/HarvestBill/Sync/`：`SharedSyncCrypto.swift`（`HBENC1:` + `libz` GZIP + `CryptoKit` AES-256-GCM）、`SharedBookMergeEngine.swift`（严格全序 LWW + 规范化 SHA-256 + AA 结算）、`WebDavSyncTransport.swift`、`SharedLedgerSyncManager.swift`、`KeychainStore.swift`。
- `ios/HarvestBill/OCR/BillOcrParser.swift` & `Intents/RecordBillFromScreenshotIntent.swift`：Apple Vision 离线中文 OCR 与 iOS 快捷指令 `AppIntent`。
- `ios/HarvestBill/ViewModels/LedgerViewModel.swift` & `Views/`：三页胶囊导航、账本管理与 3 步坚果云向导、AA 结算与 JSON 备份导出。
- `ios/HarvestBillTests/SharedSyncTests.swift`：iOS 单元测试（5 项核心同步与解析校验用例）。
- 完整安装与构建说明见 [ios/README.md](../ios/README.md)。

### 3.6 备份与导入/导出边界
- **Android 导出**：支持 CSV（UTF-8 BOM）、XLSX 多表报表与 JSON 完整换机备份。
- **iOS 导出**：支持 JSON 备份导出。
- **导入范围**：目前支持导入/恢复 HarvestBill 自有 JSON 备份，**暂不支持直接导入微信/支付宝官方导出的历史账单 CSV/XLSX**。

---

## 4. 数据库 Schema 说明

数据库文件名：`auto_ledger.db`（当前 **`version = 7`**，完整支持 `v1 → v7` 无损平滑迁移）。

| 表名 | 核心字段 | 主要索引 | 说明 |
| :--- | :--- | :--- | :--- |
| `categories` | `id`, `name`, `type`, `iconKey`, `colorHex`, `sortOrder`, `isSystem` | `UNIQUE(name, type)` | 收支分类字典，支持系统预置与自定义 |
| `ledger_books` | `bookId`, `name`, `isShared`, `memberNickname`, `syncTransport`, `webdavUrl`, `webdavUsername`, `encryptedPassword`, `encryptedRoomKey`, `lastSyncAt`, `lastSyncStatus`, `createdAt`, `updatedAt` | `UNIQUE(bookId)` | 多账本与共享同步配置表（默认内置 `personal`） |
| `transactions` | `id`, `amountCents`, `type`, `categoryId`, `categoryName`, `merchant`, `paymentChannel`, `paymentMethod`, `note`, `timestamp`, `captureSource`, `rawSummary`, `fingerprint`, `isPinned`, `bookId`, `syncUuid`, `memberName`, `originDeviceId`, `updatedAt`, `deletedAt` | `INDEX(timestamp)`, `INDEX(fingerprint, timestamp)`, `INDEX(bookId, deletedAt, timestamp)`, `INDEX(syncUuid)` | 账单主表；`amountCents` 为整数分，共享账本采用 `deletedAt` 软删除墓碑 |
| `merchant_rules` | `id`, `keyword`, `matchMode`, `categoryId`, `categoryName`, `transactionType`, `priority`, `source`, `hitCount`, `updatedAt` | `UNIQUE(keyword, matchMode, transactionType)` | 商户分类学习记忆与关键词/正则规则 |
| `capture_logs` | `id`, `timestamp`, `source`, `packageName`, `status`, `summary`, `rawText` | `INDEX(timestamp)` | 识别/合并/忽略/定时执行/抓包日志（保留最新 200 条） |
| `scheduled_bills` | `id`, `title`, `amountCents`, `type`, `categoryId`, `categoryName`, `paymentChannel`, `note`, `frequency`, `weekdaysMask`, `dayOfMonth`, `intervalDays`, `anchorDate`, `hour`, `minute`, `enabled`, `nextTriggerDate`, `lastExecutedDate`, `createdAt`, `updatedAt` | `INDEX(enabled, hour, minute)` | 定时记账任务表（支持每天/每隔几天/每周/每月） |
| `ai_chat_sessions` / `ai_chat_messages` | `id`, `sessionId`, `mode`, `title`, `isUser`, `text`, `payloadJson`, `timestamp` | `INDEX(updatedAt)`, `INDEX(sessionId, timestamp)` | AI 账单管家历史会话与消息记录 |
| `farm_*`（5 张表） | `farm_profile`, `farm_plots`, `farm_inventory`, `farm_reward_ledger`, `farm_saving_records` | 唯一引用键与时间索引 | 2.5D 丰收庄园独立存储表 |

> **数据库升级提醒**：新增表或字段时，请递增 `AutoLedgerDatabase` 的 `version` 并补充幂等 `Migration(N, N+1)`，核对 `AutoLedgerDatabase_Impl.java` 生成的表结构，确保覆盖安装不破坏用户本地数据。

---

## 5. 二次开发与拓展指南

### 5.1 优先通过外置 JSON 规则适配新支付页或银行通知
无需改代码发版即可适配新渠道：
1. 在「设置 → 高级排查、模拟测试与扩展」开启调试浮球，抓取目标支付成功页节点文本或查看识别日志。
2. 在「设置 → 规则引擎与收支分类 → 管理抓取规则」中添加简易规则或导出/导入 JSON（格式参考 `app/src/main/assets/default_capture_rules.json`）。
3. 如需内置到源码中，直接更新 `assets/default_capture_rules.json` 并补充 `BillParserAndDedupTest.kt` 回归用例。

### 5.2 适配复杂专用解析器
1. 通用电商/生活 App 可在 `EcommerceScreenParser.kt` 扩充包名与渠道映射；复杂页面可独立新建 `XxxScreenParser.kt` 并接入 `AutoLedgerAccessibilityService.kt`。
2. 通知栏/银行短信模板在 `NotificationBillParser.kt` 维护，注意避免将「可用额度」等真实动账关键词误加入营销拦截词。

### 5.3 扩展记账后联动（Webhook / WebDAV / 多端同步）
推荐直接实现 `LedgerChangeListener` 接口（参考 `FarmEngine` 在 `AutoLedgerApp.kt` 中的注册方式），即可统一监听手动、自动、AI 管家与定时记账的增删改事件，且不阻塞本地 SQLite 写入。

### 5.4 扩展定时记账周期或玩法
- 所有周期日期运算收敛在无 Android 依赖的 `ScheduledBillPlanner.kt` 中，便于纯 JVM 单元测试验证。
- 调度层 `ScheduledBillScheduler.kt` 采用单主闹钟 + 抗撤权非精确备份闹钟架构，执行层 `LedgerRepository.executeDueScheduledBills()` 在 Room 事务内实时重读任务并通过 `scheduled_<taskId>_<yyyy-MM-dd>` 确定性指纹防重。

### 5.5 定制 UI 主题与悬浮窗注意事项
- 全局采用 Liquid-Glass 清爽色板（`ui/theme/Theme.kt`），坚持**零 Emoji**、纯矢量图标规范；分段切换统一复用 `GlassSegmentedControl.kt`。
- 修改 `ConfirmOverlayManager.kt` 时需保持初始 `FLAG_NOT_FOCUSABLE or FLAG_HARDWARE_ACCELERATED or FLAG_SECURE`，按需切入焦点拉起键盘，避免高频回调触发 `requestLayout()`。

---

## 6. 本地开发、测试与真机调试

```bash
# 运行全部 90 项 Android 单元测试（解析与规则 48 + 定时周期 13 + 农场 9 + 共享同步 9 + 界面分组 6 + 更新校验 5）
./gradlew :app:testDebugUnitTest

# 编译 Debug / Release APK
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease

# iOS 端（macOS + Xcode 16 + XcodeGen，或由 .github/workflows/ios-ipa.yml 自动执行 5 项单测与无签打包）
cd ios && xcodegen generate
xcodebuild test -project HarvestBill.xcodeproj -scheme HarvestBill -configuration Debug CODE_SIGNING_ALLOWED=NO
```

真机 ADB 调试：

```bash
# 覆盖安装（完整保留已有账单与权限）
adb install -r app/build/outputs/apk/release/harvestbill.apk

# 过滤应用日志
adb logcat -s AutoLedger:D ScheduledBillScheduler:D AndroidRuntime:E
```

---

## 7. 开发约定与隐私安全红线

- **金额精度**：所有业务层与数据库金额一律使用 `Long`（单位：分）与 `BigDecimal` 解析，严禁使用 `Float`/`Double` 存库或计算汇总。
- **零隐私泄露**：严禁在代码、测试样例、文档截图或提交记录中写入真实人名、银行卡号、手机号、API Key 或个人敏感信息。
- **纯本地优先**：任何联网能力（AI、规则热更新或未来扩展同步）均须默认关闭并由用户显式开启。
- **单测门禁**：提交前请确保 `./gradlew :app:testDebugUnitTest :app:compileReleaseKotlin` 0 错误通过。
