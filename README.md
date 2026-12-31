<div align="center">

# HarvestBill

**开源、Android + iOS 双端、纯本地优先（Local-First）的自动记账与多人共享加密同步应用**

Android 免 Root 无障碍与通知双引擎 · iOS 原生 SwiftUI 伴侣版 · 离线中文 OCR · 多人共享账本与 AA 结算 · 坚果云 / WebDAV 端到端加密同步 · 四周期定时记账 · AI 语音记账管家 · 2.5D 丰收庄园

[![Latest Release](https://img.shields.io/github/v/release/suakitsu/harvestbill?label=Release&color=2563EB)](https://github.com/suakitsu/harvestbill/releases/latest)
[![Android](https://img.shields.io/badge/Android-API%2026--35%20(8.0--15)-16A34A)](https://developer.android.com/)
[![iOS](https://img.shields.io/badge/iOS-17.0%2B%20SwiftUI%20(无签IPA)-0F172A)](ios/README.md)
[![License: MIT](https://img.shields.io/badge/License-MIT-F59E0B)](LICENSE)
[![Local First](https://img.shields.io/badge/Privacy-100%25%20本地优先%20%7C%20零自建服务器-0F766E)](#隐私与安全承诺)

[下载最新 Android APK](https://github.com/suakitsu/harvestbill/releases/latest/download/harvestbill.apk) · [下载最新 iOS 无签 IPA](https://github.com/suakitsu/harvestbill/releases/latest/download/HarvestBill-unsigned.ipa) · [全部版本 (Releases)](https://github.com/suakitsu/harvestbill/releases) · [iOS 安装指南](ios/README.md) · [开发者文档](docs/DEVELOPMENT.md)

</div>

---

## 项目概览（一表看全）

**HarvestBill** 是一款遵循 **MIT 开源协议** 的个人与多人记账软件，同时提供 **Android 主客户端（Kotlin / Jetpack Compose）** 和 **iOS 原生伴侣客户端（SwiftUI / SwiftData）**。应用本身**没有任何自建后端服务器、统计埋点或广告 SDK**；开启多人共享账本时，账单先在本机经过 **GZIP + AES-256-GCM 端到端加密**，再通过用户自己的**坚果云或任意 HTTPS WebDAV** 按设备分片同步，支持 Android 与 iOS 共用同一共享账本协议与 AA 结算。

| 维度 | 当前状态 | 说明 |
| :--- | :--- | :--- |
| **开源协议** | **MIT License** | 见根目录 [LICENSE](LICENSE)，可自由学习、二次开发与自建部署 |
| **最新发布版本** | **`v2.4.2`** | 同时提供 [harvestbill.apk](https://github.com/suakitsu/harvestbill/releases/latest/download/harvestbill.apk) 与 [HarvestBill-unsigned.ipa](https://github.com/suakitsu/harvestbill/releases/latest/download/HarvestBill-unsigned.ipa) |
| **Android 平台** | **已正式发布** | `minSdk 26` / `targetSdk 35`（Android 8.0–15），免 Root，含完整自动记账与农场模块 |
| **iOS 平台** | **已发布无签测试包** | 最低 **iOS 17.0**，原生 SwiftUI + SwiftData + Vision；无签 `.ipa` 可通过 SideStore / AltStore / Sideloadly / Feather 自签安装 |
| **服务端 / 后端组件** | **无（零自建服务器）** | 100% 本地 SQLite / SwiftData 持久化；多人同步直接走用户自绑定的 HTTPS WebDAV（默认引导坚果云免费版） |
| **多人共享与 AA 结算** | **支持（双端互通）** | 多独立共享账本、AES-256-GCM 端到端加密、设备分片防覆盖、邀请口令加入、成员支出占比与最少转账次数 AA 结算 |
| **离线识图 OCR** | **支持（双端离线）** | Android 内置 ML Kit 中文模型；iOS 调用系统 Apple Vision 离线框架，均不依赖云端 OCR |
| **定时记账 / AI 管家** | **Android 支持** | Android 支持每天/每隔几天/每周/每月四周期定时入账及 OpenAI 兼容（默认 DeepSeek）语音/文字 AI 管家 |
| **数据导出** | **支持** | Android 支持 CSV（UTF-8 BOM）、XLSX 多表报表与 JSON 完整换机备份；iOS 支持 JSON 备份导出 |
| **导入微信 / 支付宝历史账单** | **暂不支持** | 目前仅支持恢复 HarvestBill 导出的 JSON 备份，暂不支持直接解析微信/支付宝官方历史账单 CSV/XLSX |
| **2.5D 丰收庄园** | **Android 可选模块** | 记账与省钱联动游戏化玩法，支持在设置中一键开启或隐藏 |

### Android 与 iOS 平台能力对照

由于 iOS 系统安全沙箱不允许第三方应用开启无障碍读屏或读取其他 App 通知，两端采取各自平台最优的实现路径，并通过相同的加密 WebDAV 协议互通共享账本：

| 功能模块 | Android（`app/`） | iOS 伴侣版（`ios/`） |
| :--- | :---: | :---: |
| 本地离线账本与四维筛选（全部/收入/支出/其他） | 支持（Room SQLite v7） | 支持（SwiftData） |
| 无障碍 + 通知双引擎无感自动记账 | 支持（免 Root） | 系统限制不支持 |
| 外置 JSON 动态规则热更新 | 支持 | 不适用 |
| 离线中文 OCR 识图记账 | 支持（ML Kit + 通知栏/磁贴/摇一摇/相册） | 支持（Apple Vision + 快捷指令 `AppIntent` / 相册） |
| 120Hz 悬浮确认卡 / 静默入账双模式 | 支持 | 不适用 |
| 多人共享账本（坚果云 / HTTPS WebDAV + AES-256-GCM） | 支持 | 支持（与 Android 协议对齐） |
| 成员署名、支出占比与 AA 结算 | 支持 | 支持 |
| 四周期定时记账（每天/隔几天/每周/每月） | 支持 | 暂未内置 |
| AI 语音/文字对话账单管家（自填 Key） | 支持 | 暂未内置 |
| 数据导出与备份 | CSV / XLSX / JSON 导出 + JSON 恢复 | JSON 备份导出 |
| 2.5D 丰收庄园 | 支持（可隐藏） | 不包含 |

> **跨端联调状态说明**：Android 端已完成双独立模拟器连接真实坚果云的双向新增、AA 结算与删除墓碑同步验收；iOS 端已通过 GitHub Actions `macos-15`（Xcode 16.4）编译与模拟器单元测试，并与 Android 静态逐字节对齐 `HBENC1:` 加密格式、分片路径、字段结构与规范化 SHA-256 全序合并规则；真实 iPhone 与 Android 的长期联合实测欢迎在 Issues 反馈。

---

## 界面预览

以下均为 **HarvestBill v2.4.0** 在 Android 模拟环境中的实际渲染截图（演示数据均为脱敏模拟账单）：

### 基础记账与特色功能

<div align="center">

| 账单首页与月度概览 | 四维分类与趋势统计 | 四合一统一记账面板 |
| :---: | :---: | :---: |
| <img src="docs/screenshots/01_ledger_home.png" width="240" alt="账单首页" /> | <img src="docs/screenshots/02_stats_overview.png" width="240" alt="四维统计" /> | <img src="docs/screenshots/03_quick_record_sheet.png" width="240" alt="统一记账面板" /> |
| **四周期定时记账编辑** | **设置中心与定时任务** | **2.5D 丰收庄园** |
| <img src="docs/screenshots/04_scheduled_editor.png" width="240" alt="定时记账编辑器" /> | <img src="docs/screenshots/05_settings_center.png" width="240" alt="设置与定时任务中心" /> | <img src="docs/screenshots/06_harvest_farm.png" width="240" alt="2.5D 丰收庄园" /> |

</div>

### 多人共享账本（端到端加密 · 坚果云 / WebDAV）

<div align="center">

| 账本切换与多人共享管理 | 3 步引导绑定免费坚果云 |
| :---: | :---: |
| <img src="docs/screenshots/07_shared_book_manager.png" width="250" alt="账本与多人共享管理" /> | <img src="docs/screenshots/08_shared_wizard_jianguoyun.png" width="250" alt="3步引导绑定坚果云" /> |
| **双端同步流水与成员署名** | **成员支出占比与 AA 结算** |
| <img src="docs/screenshots/09_shared_ledger_home.png" width="250" alt="双端同步共享账单" /> | <img src="docs/screenshots/10_shared_aa_settlement.png" width="250" alt="成员支出与AA结算" /> |

</div>

---

## 核心特性

### 1. Android 无障碍 + 通知双引擎无感识别，外置规则免发版热更新
- **主流支付与电商全覆盖**：支持微信支付、支付宝（含个人收款码、花呗、余额宝）、QQ 支付与 QQ 红包、京东（白条/银行卡快捷）、淘宝/天猫、美团（美团月付）、抖音/抖省省（抖音月付与银行卡支付）、拼多多、小红书、盒马、山姆、滴滴、云闪付、数字人民币等场景。
- **银行动账通知与短信兜底**：通过系统通知监听捕获微信/支付宝推送、银行 App 动账与系统短信扣款（无需 `READ_SMS` 权限），支持息屏免密代扣。
- **外置 JSON 动态规则引擎**：支持在「设置 → 规则引擎与收支分类」一键检查热更新、导出/导入规则 JSON 或添加自定义小众支付页与银行规则，无需重新发版即可适配新页面。
- **多层防重与防误触守卫**：内置微信聊天页隔离守卫、下单确认页/推荐流截断防护、5 分钟手动忽略冷却、30 分钟同页快照去重、2 分钟同商户冷却及 20 秒跨渠道银行卡尾号自动合并。

### 2. 双端离线中文 OCR 与便捷识图入口
- **Android**：内置离线 **ML Kit Chinese OCR** 模型，无需联网、不依赖 GMS；下拉静音不折叠常驻通知直达「识图记账」，同时支持系统快捷控制中心磁贴、相册选图、摇一摇识屏补记与无障碍空节点自动 OCR 兜底。
- **iOS**：调用系统原生 **Apple Vision** 离线文字识别，提供 **AppIntent 快捷指令（「识别账单截图并记账」）**，可绑定「关闭微信/支付宝自动化」「轻点背面两下」或「操作按钮」一步截屏入账，也支持相册选图识账。

### 3. 四周期定时记账（Android，支持多项并行）
- 适合**每天定时转入支付宝小荷包 / 微信零钱通、每隔几天攒钱、工作日通勤扣款、每月房租与工资到账**等固定周期场景。
- **四种周期**：**每天**、**每隔几天（2–365 天，固定基准日防漂移）**、**每周（支持多选星期一至日及工作日/每周末快捷选择）**、**每月（1–31 日，29–31 日遇小月或二月平闰年自动顺至月末）**。
- **快捷入口**：点击首页右下角 **`+`** → 顶部 **`定时`** 一步新建，内置 5 个常用场景模板；采用双层闹钟 + 多事件补录与事务内确定性指纹防重，同一天绝不重复入账。

### 4. 三层智能分类与 AI 语音对话账单管家（Android）
- **三层本地优先分类**：历史商户精确记忆 → 内置 160+ 中文高频商户词库与自定义包含/正则规则 → 可选 OpenAI 兼容 AI 兜底分类与未知账单脱敏提取（内置冷却防发热）。
- **AI 语音对话记账管家**：首页右下角 **`+`** 长按或从顶部切换 **`语音AI`**，支持自然语言语音/文字多笔拆分记账、账单查询、批量修正与一键撤销。
- **灵活模型接入**：默认支持 DeepSeek 官方接口（`deepseek-chat` / `deepseek-reasoner`），也可自由配置任意 OpenAI 兼容 HTTPS 接口并一键拉取模型列表；API Key 经 Android Keystore AES-GCM 加密仅存本机。

### 5. 120Hz 悬浮确认卡 + 静默入账双模式（Android）
- **悬浮窗确认（推荐）**：付款后顶部弹出原生 `WindowManager` 硬件加速轻浮层，支持原地修改类型/金额/商户/分类/备注、倒计时自动保存与上滑忽略（悬浮窗权限缺失时安全拦截，不静默误入账）。
- **静默自动入账**：后台直接分类写入账本，仅发送一条静音轻提示通知，点击即可微调分类。

### 6. 精确离线账本、四维统计与备份导出
- 采用 `BigDecimal` 与整数分精确计算，最高支持 **12 位整数 + 2 位小数**（千亿级金额无精度损失），支持账单置顶、搜索与重复账单检测。
- 首页与统计页全面支持 **全部 / 收入 / 支出 / 其他** 四维筛选、交互式分类环形图与每日趋势柱状图。
- **导出与备份范围**：Android 支持 **CSV（UTF-8 BOM，Excel 直接打开）**、**XLSX 报表** 与 **JSON 完整换机备份/恢复**（含自定义分类、商户规则、全部账单与定时记账任务）；iOS 支持 **JSON 备份导出**。**暂不支持直接导入微信/支付宝官方导出的历史账单 CSV/XLSX 文件。**

### 7. 2.5D 丰收庄园（Android 可选模块）
- 首页点击「前往农场」以沉浸式缩放转场进入全屏可拖拽、可缩放的 **2.5D 等距庄园大地图**，含农舍小屋、种子集市、丰收粮仓、心愿果树、溪畔许愿井、木桥溪流与 **5×5 耕作区**。
- 记账自动获得晨露与每日首记丰收币（含删账防刷回滚），支持每日预算结余结算、零消费打卡、省钱契约作物与 5 阶段心愿果树；可在「设置 → 高级排查、模拟测试与扩展」一键开启或隐藏入口。

### 8. 多人共享账本（端到端加密 · 坚果云 / 通用 WebDAV · 双端互通）
- **零自建服务器、数据归用户所有**：支持创建情侣日常、家庭账本、室友合租、旅行 AA 等多个独立共享账本，与个人账本完全隔离（个人无感自动记账默认仅入个人账本）。
- **端到端加密分片同步**：每笔共享账单先在本机 GZIP 压缩并经 **AES-256-GCM** 认证加密（`HBENC1:`），再按设备分片上传至用户自己的坚果云或任意 HTTPS WebDAV 网盘（`HarvestBill_Shared/<bookId>/device_<deviceId>.hbenc`），多端并发写入互不覆盖；网盘密码与房间密钥均经 Android Keystore / iOS Keychain 加密存储。
- **3 步引导创建与一键口令加入**：仅需创建人通过坚果云客户端（左下角齿轮「设置 → 第三方应用管理」）生成一次应用密码；之后复制或分享 `harvestbill-share://v1/...` 邀请口令到微信/QQ，其他成员（Android 或 iPhone）无需注册网盘即可导入加入。
- **成员署名、AA 结算与防丢账保护**：账单卡片自动标注成员昵称，统计页展示成员支出占比（四舍五入）与最少转账次数的 AA 结算建议；支持严格全序 LWW 冲突合并（不依赖可变记账时间）、删除墓碑同步、跨设备自定义分类保留及退出共享账本前的未同步改动检测。

---

## 快速安装与首次配置

### Android 安装
1. 前往 [Releases 页面](https://github.com/suakitsu/harvestbill/releases/latest) 下载 `harvestbill.apk` 直接安装（旧版本覆盖安装会自动无损迁移本地数据库，保留全部账单与农场数据）。
2. 打开底部 **设置** 页即可在顶部查看「无感记账健康仪表盘」，按需开启权限：

| 权限项 | 级别 | 用途说明 |
| :--- | :---: | :--- |
| **无障碍服务** | 无感必开 | 识别微信、支付宝、抖音、淘宝、美团、京东等支付成功页 |
| **通知使用权** | 无感必开 | 捕获银行动账短信、微信/支付宝推送与息屏免密代扣 |
| **忽略电池优化** | 无感必开 | 防止锁屏休眠后后台服务被系统回收导致漏记 |
| **悬浮窗权限** | 悬浮确认必开 | 悬浮确认模式下弹出轻浮层核对分类（切换静默模式则可选） |
| **闹钟和提醒** | 定时记账推荐 | Android 12+ 准点触发定时记账（未开启时自动降级为普通闹钟） |

> **小米 HyperOS / MIUI 用户提示**：应用内置「小米 HyperOS 专属解锁与防掉线 4 步向导」，支持一键跳转解锁 Android 13+ 受限制的设置、开启「后台弹出界面」、设置「自启动」与省电策略「无限制」。

### iOS 无签包安装（无需 99 美元苹果开发者账号）
1. 前往 [Releases 页面](https://github.com/suakitsu/harvestbill/releases/latest) 下载 `HarvestBill-unsigned.ipa`（要求 **iOS 17.0+**，SHA-256 见 Release 说明）。
2. 该包为无签 `.ipa`，不能在浏览器直接点击安装，请使用 **SideStore**（推荐，免费 Apple ID 首次配对后可手机端 7 天自续签）、**AltStore**、**Sideloadly** 或 **Feather** 等工具自签安装。
3. 详细说明与快捷指令配置请见 [ios/README.md](ios/README.md)。

---

## 常见问题（FAQ）

**1. 真的有 iOS 版吗？能和安卓共用账单吗？**
有。仓库 `ios/` 目录包含独立原生 **SwiftUI + SwiftData** 伴侣版，已在 GitHub Actions `macos-15`（Xcode 16.4）上完成编译、模拟器单元测试并发布无签安装包 `HarvestBill-unsigned.ipa`。由于 iOS 系统限制，iOS 端不支持无障碍/通知监听，改为通过**快捷指令 + Apple Vision 离线识图**和手动记账录入；但共享账本加密协议（`HBENC1:`、WebDAV 分片路径、邀请口令及合并规则）与 Android 完全对齐，可加入同一个坚果云/WebDAV 共享账本并查看 AA 结算。

**2. 多人共享账本需要作者维护或自己搭建服务器吗？**
不需要。本项目**没有自建后端组件**，采用「自带云盘（Bring Your Own WebDAV）」方案，支持免费坚果云或任意支持 HTTPS 的 WebDAV 服务（如 Nextcloud、Alist、群晖等）。所有数据均先在本机用 AES-256-GCM 加密后上传，网盘服务商也无法查看账单明文。

**3. 支持导入微信 / 支付宝导出的历史账单 CSV/XLSX 吗？**
目前**暂不支持**直接导入微信/支付宝官方历史账单文件；仅支持导出 HarvestBill 自身的 CSV/XLSX/JSON 报表，以及通过 HarvestBill JSON 备份进行完整换机恢复。

**4. 没开通云盘或 AI 接口时，应用是否会联网？**
不会。未主动开启 AI 功能、规则热更新或多人共享账本时，应用全程离线运行；离线 OCR、智能本地词库分类、定时记账与丰收庄园均完全在设备本地完成。

**5. 没有 Mac 或苹果开发者账号怎么自己编译 iOS 安装包？**
仓库自带 [.github/workflows/ios-ipa.yml](.github/workflows/ios-ipa.yml) 工作流，使用免费的 GitHub Actions `macos-15` 环境执行 XcodeGen + `xcodebuild test` + 无签 Release `.ipa` 打包。Fork 仓库后手动触发 **Run workflow** 或推送 `ios-v*` 标签即可生成 `HarvestBill-unsigned.ipa`。

**6. 项目采用什么开源协议？**
**MIT License**（见根目录 [LICENSE](LICENSE)）。

---

## 隐私与安全承诺

- **100% 本地优先**：无自建后端服务器、无统计埋点、无广告 SDK，全部账单、分类规则、定时任务与识别日志仅保存在本机 SQLite（Android）或 SwiftData（iOS）数据库中。
- **默认零网络外发**：未主动开启 AI 功能、规则热更新或多人共享账本时，应用全程离线运行；开启 AI 后仅向用户自行配置的 HTTPS 接口发送脱敏摘要，开启多人共享后仅向用户自行绑定的 HTTPS WebDAV 网盘上传 AES-256-GCM 密文分片。
- **凭据硬件级保护**：Android 端 AI API Key、WebDAV 应用密码与共享房间密钥使用 Android Keystore AES-GCM 加密存储，全局禁用明文 HTTP（`usesCleartextTraffic="false"`），并通过 `backup_rules.xml` / `data_extraction_rules.xml` 将敏感凭据排除在系统云备份之外；iOS 端凭据存储在系统 **Keychain**，且全局设置 `NSAllowsArbitraryLoads = false`。

---

## 本地构建与测试

### Android（JDK 17+ / Android SDK compileSdk 35）

```bash
# 1. 在项目根目录创建 local.properties 并配置本地 Android SDK 路径
# sdk.dir=/path/to/your/android-sdk

# 2. 运行全部单元测试（90 项覆盖解析、防重、定时周期、共享加密同步、应用内更新校验、界面分组与农场核心逻辑）
./gradlew :app:testDebugUnitTest

# 3. 编译 Debug / Release APK
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease
```

Windows PowerShell 示例：

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleRelease
```

Release 产物输出路径：`app/build/outputs/apk/release/harvestbill.apk`

### iOS（macOS + Xcode 16 + XcodeGen，或直接使用 GitHub Actions）

```bash
cd ios
xcodegen generate
xcodebuild test -project HarvestBill.xcodeproj -scheme HarvestBill -configuration Debug CODE_SIGNING_ALLOWED=NO
```

无 Mac 环境可直接使用 [.github/workflows/ios-ipa.yml](.github/workflows/ios-ipa.yml) 在 GitHub Actions `macos-15` 上免费自动测试并打包 `HarvestBill-unsigned.ipa`。

---

## 仓库结构与开发者文档

```text
harvestbill/
├── app/                     # Android 主应用（Kotlin + Jetpack Compose + Room v7）
├── ios/                     # iOS 原生伴侣应用（SwiftUI + SwiftData + Vision + CryptoKit）
├── .github/workflows/       # GitHub Actions macOS 15 无签 IPA 构建与单测工作流
├── docs/                    # 开发者文档与界面实拍截图
├── LICENSE                  # MIT 开源许可证
└── README.md                # 项目总览与快速上手指南
```

如需了解整体架构、数据库 Schema（v7）、外置动态规则编写、多人加密同步协议、新增支付 App 适配或二次开发指南，请参阅：

- [开发者文档与二次拓展指南 (docs/DEVELOPMENT.md)](docs/DEVELOPMENT.md)
- [iOS 伴侣版说明与 SideStore 安装指南 (ios/README.md)](ios/README.md)

---

## 开源美术素材致谢

丰收庄园 2.5D 等距建筑与景观素材来自 **Kenney** 开源素材库（遵循 `CC0 1.0 Universal` 公共领域协议）：

- [Kenney — Sketch Town](https://kenney.nl/assets/sketch-town) & [Sketch Town Expansion](https://kenney.nl/assets/sketch-town-expansion)（CC0 1.0）
- 配套赛璐璐描边作物、心愿果树、风车帆叶、木桥、Q 版小农夫与农场动物为本项目原生矢量绘制

---

## 开源许可证

本项目基于 **[MIT License](LICENSE)** 开源。
