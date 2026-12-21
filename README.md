<div align="center">

# HarvestBill

**面向 Android 的纯本地、免 Root 无感自动记账与智能分类应用**

清爽毛玻璃界面 · 无障碍与通知双引擎 · 多人共享加密同步 · 四周期定时记账 · 2.5D 丰收庄园

[![Latest Release](https://img.shields.io/github/v/release/suakitsu/harvestbill?label=Release&color=2563EB)](https://github.com/suakitsu/harvestbill/releases/latest)
[![Android](https://img.shields.io/badge/Android-API%2026--35-16A34A)](https://developer.android.com/)
[![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7C3AED)](https://kotlinlang.org/)
[![Local First](https://img.shields.io/badge/Storage-100%25%20%E6%9C%AC%E5%9C%B0%E7%A6%BB%E7%BA%BF-0F766E)](#隐私与安全承诺)

[立即下载最新 APK](https://github.com/suakitsu/harvestbill/releases/latest/download/harvestbill.apk) · [查看全部版本](https://github.com/suakitsu/harvestbill/releases) · [开发者与二次拓展指南](docs/DEVELOPMENT.md)

</div>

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

### 1. 无障碍 + 通知双引擎无感识别，外置规则支持免发版热更新
- **主流支付与电商全覆盖**：支持微信支付、支付宝（含个人收款码、花呗、余额宝）、QQ 支付与 QQ 红包、京东（白条/银行卡快捷）、淘宝/天猫、美团（美团月付）、抖音/抖省省（抖音月付与银行卡支付）、拼多多、小红书、盒马、山姆、滴滴、云闪付、数字人民币等场景。
- **银行动账通知与短信兜底**：通过系统通知监听捕获微信/支付宝推送、银行 App 动账与系统短信扣款（无需 `READ_SMS` 权限），支持息屏免密代扣。
- **外置 JSON 动态规则引擎**：支持在「设置 → 规则引擎与收支分类」一键检查热更新、导出/导入规则 JSON 或添加自定义小众支付页与银行规则，无需重新发版即可适配新页面。
- **多层防重与防误触守卫**：内置微信聊天页隔离守卫、下单确认页/推荐流截断防护、5 分钟手动忽略冷却、30 分钟同页快照去重、2 分钟同商户冷却及 20 秒跨渠道银行卡尾号自动合并。

### 2. 离线轻量中文 OCR 与下拉一步识屏
- 内置离线 **ML Kit Chinese OCR** 模型，无需联网、不依赖 Google 服务（GMS），支持 OCR 脏字符与图标粘连清洗。
- **下拉通知栏直达「识图记账」**：常驻守护通知采用静音不折叠渠道（无铃声、无震动、不亮屏），下拉即可直接点击按钮自动收起通知栏并截屏识图。
- **Android 快捷控制中心磁贴**：支持将「识图记账」添加到系统下拉控制中心，任意界面一步触发识屏记账；同时支持相册选图识账、摇一摇识屏补记与无障碍空节点自动 OCR 兜底。

### 3. 四周期定时记账（支持多项并行）
- 适合**每天定时转入支付宝小荷包 / 微信零钱通、每隔几天攒钱、工作日通勤扣款、每月房租与工资到账**等固定周期场景。
- **四种周期**：**每天**、**每隔几天（2–365 天，固定基准日防漂移）**、**每周（支持多选星期一至日及工作日/每周末快捷选择）**、**每月（1–31 日，29–31 日遇小月或二月平闰年自动顺至月末）**。
- **快捷入口**：点击首页右下角 **`+`** → 顶部 **`定时`** 一步新建，内置 5 个常用场景模板；支持「管理已有」直达设置页查看与独立启停。
- **双层闹钟与严格防重**：采用精确闹钟 + 非精确备份闹钟 + 失败自动恢复机制，叠加重启、时间/时区变更、版本更新与前台返回多重补录；事务内确定性指纹防重，同一天绝不重复入账。

### 4. 三层智能分类与 AI 语音对话账单管家
- **三层本地优先分类**：
  1. 历史商户精确记忆（修改一次分类即永久记住，优先级最高）
  2. 内置 160+ 中文高频商户词库与自定义包含/正则规则
  3. 可选 OpenAI 兼容 AI 兜底分类与未知账单脱敏提取（内置冷却防发热）
- **AI 语音对话记账管家**：首页右下角 **`+`** 长按或从顶部切换 **`语音AI`**，支持自然语言语音/文字多笔拆分记账、账单查询、批量修正与一键撤销。
- **灵活模型接入**：默认支持 DeepSeek 官方接口（`deepseek-chat` / `deepseek-reasoner`），也可自由配置任意 OpenAI 兼容 HTTPS 接口并一键拉取模型列表；API Key 经 Android Keystore AES-GCM 加密仅存本机。

### 5. 120Hz 悬浮确认卡 + 静默入账双模式
- **悬浮窗确认（推荐）**：付款后顶部弹出原生 `WindowManager` 硬件加速轻浮层，支持原地修改类型/金额/商户/分类/备注、倒计时自动保存与上滑忽略（悬浮窗权限缺失时安全拦截，不静默误入账）。
- **静默自动入账**：后台直接分类写入账本，仅发送一条静音轻提示通知，点击即可微调分类。

### 6. 完整离线账本、四维统计与换机备份
- 采用 `BigDecimal` 与整数分精确计算，最高支持 **12 位整数 + 2 位小数**（千亿级金额无精度损失），支持账单置顶、搜索与重复账单检测。
- 首页与统计页全面支持 **全部 / 收入 / 支出 / 其他** 四维筛选、交互式分类环形图与每日趋势柱状图。
- 支持 **CSV（UTF-8 BOM，Excel 直接打开）**、**XLSX 报表** 与 **JSON 完整换机备份/恢复**（含自定义分类、商户规则、全部账单与定时记账任务）。

### 7. 2.5D 丰收庄园（记账 × 省钱联动玩法）
- 首页点击「前往农场」以沉浸式缩放转场进入全屏可拖拽、可缩放的 **2.5D 等距庄园大地图**，含农舍小屋、种子集市、丰收粮仓、心愿果树、溪畔许愿井、木桥溪流与 **5×5 耕作区**。
- 记账自动获得晨露与每日首记丰收币（含删账防刷回滚），支持每日预算结余结算、零消费打卡、省钱契约作物与 5 阶段心愿果树；可在「设置 → 高级排查、模拟测试与扩展」一键开启或隐藏入口。

### 8. 多人共享账本（端到端加密 · 坚果云 / 通用 WebDAV）
- **零自建服务器、数据归用户所有**：支持创建情侣日常、家庭账本、室友合租、旅行 AA 等多个独立共享账本，与个人账本完全隔离（个人无感自动记账默认仅入个人账本）。
- **端到端加密分片同步**：每笔共享账单先在本机 GZIP 压缩并经 **AES-256-GCM** 认证加密，再按设备分片上传至用户自己的坚果云或任意 HTTPS WebDAV 网盘（`HarvestBill_Shared/<bookId>/device_<deviceId>.hbenc`），多端并发写入互不覆盖；网盘密码与房间密钥均经 Android Keystore 硬件加密存储。
- **3 步引导创建与一键口令加入**：仅需创建人通过坚果云客户端（左下角齿轮「设置 → 第三方应用管理」）生成一次应用密码；之后复制或分享 `harvestbill-share://v1/...` 邀请口令到微信/QQ，其他成员无需注册网盘，打开 App 自动检测剪贴板一键加入。
- **成员署名、AA 结算与防丢账保护**：账单卡片自动标注成员昵称，统计页展示成员支出占比（四舍五入）与最少转账次数的 AA 结算建议；跨设备自动创建对方自定义分类，支持严格全序冲突合并、删除墓碑同步及退出共享账本前的未同步改动检测。

---

## 快速安装与首次配置

### 1. 下载安装
前往 [Releases 页面](https://github.com/suakitsu/harvestbill/releases/latest) 下载 `harvestbill.apk` 直接安装（旧版本覆盖安装会自动无损迁移本地数据库，保留全部账单与农场数据）。

### 2. 无感记账权限说明

打开底部 **设置** 页即可在顶部查看「无感记账健康仪表盘」，其中核心权限按必要程度清晰标注：

| 权限项 | 级别 | 用途说明 |
| :--- | :---: | :--- |
| **无障碍服务** | 无感必开 | 识别微信、支付宝、抖音、淘宝、美团、京东等支付成功页 |
| **通知使用权** | 无感必开 | 捕获银行动账短信、微信/支付宝推送与息屏免密代扣 |
| **忽略电池优化** | 无感必开 | 防止锁屏休眠后后台服务被系统回收导致漏记 |
| **悬浮窗权限** | 悬浮确认必开 | 悬浮确认模式下弹出轻浮层核对分类（切换静默模式则可选） |
| **闹钟和提醒** | 定时记账推荐 | Android 12+ 准点触发定时记账（未开启时自动降级为普通闹钟） |

> **小米 HyperOS / MIUI 用户提示**：应用内置「小米 HyperOS 专属解锁与防掉线 4 步向导」，支持一键跳转解锁 Android 13+ 受限制的设置、开启「后台弹出界面」、设置「自启动」与省电策略「无限制」。

---

## 隐私与安全承诺

- **100% 本地优先**：无自建后端服务器、无统计埋点、无广告 SDK，全部账单、分类规则、定时任务与识别日志仅保存在本机 SQLite 数据库中。
- **默认零网络外发**：未主动开启 AI 功能、规则热更新或多人共享账本时，应用全程离线运行；开启 AI 后仅向用户自行配置的 HTTPS 接口发送脱敏摘要，开启多人共享后仅向用户自行绑定的 HTTPS WebDAV 网盘上传 AES-256-GCM 密文分片。
- **凭据硬件级保护**：AI API Key、WebDAV 应用密码与共享房间密钥均使用 Android Keystore AES-GCM 加密存储，全局禁用明文 HTTP（`usesCleartextTraffic="false"`），并通过 `backup_rules.xml` / `data_extraction_rules.xml` 将敏感凭据排除在系统云备份之外。

---

## 本地构建与测试

环境要求：**JDK 17+**、**Android SDK（compileSdk 35）**。

```bash
# 1. 在项目根目录创建 local.properties 并配置本地 Android SDK 路径
# sdk.dir=/path/to/your/android-sdk

# 2. 运行全部单元测试（76 项覆盖解析、防重、定时周期、共享加密同步与农场核心逻辑）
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

---

## 开发者文档

如需了解整体架构、数据库 Schema（v7）、外置动态规则编写、多人加密同步协议、新增支付 App 适配或二次开发指南，请参阅：

- [开发者文档与二次拓展指南 (docs/DEVELOPMENT.md)](docs/DEVELOPMENT.md)

---

## 开源美术素材致谢

丰收庄园 2.5D 等距建筑与景观素材来自 **Kenney** 开源素材库（遵循 `CC0 1.0 Universal` 公共领域协议）：

- [Kenney — Sketch Town](https://kenney.nl/assets/sketch-town) & [Sketch Town Expansion](https://kenney.nl/assets/sketch-town-expansion)（CC0 1.0）
- 配套赛璐璐描边作物、心愿果树、风车帆叶、木桥、Q 版小农夫与农场动物为本项目原生矢量绘制
