# HarvestBill iOS 版（零成本无签 `.ipa` + SideStore 自签）

本目录为 **HarvestBill** 的独立原生 **SwiftUI** iOS 版本（最低系统 **iOS 17.0**），与现有安卓版和 `farm/` 模块完全隔离。

## 核心能力

- **与安卓版 v2.4.0 共享同一个账本**：完整对齐 `HBENC1:`（GZIP + AES-256-GCM）密文格式、`harvestbill-share://v1/...` 邀请口令、坚果云 WebDAV 分片路径及规范化 SHA-256 全序 LWW 合并算法；安卓创建、iPhone 粘贴口令即可加入双向同步。
- **3 步引导绑定免费坚果云**：适配坚果云最新客户端流程（下载客户端 -> 设置 -> 第三方应用管理生成应用密码），凭据通过 **iOS Keychain** 加密存储。
- **成员支出与 AA 结算**：四维筛选、分类排行、成员支出占比（四舍五入）与最少转账次数 AA 结算方案。
- **iOS 快捷指令 + Apple Vision 离线中文 OCR**：因 iOS 系统不允许无障碍读屏或读取第三方通知，提供原生 `AppIntent`（「识别账单截图并记账」），可绑定「关闭微信/支付宝自动化」「轻点背面两下」或「操作按钮」实现一步离线识图入账；同时支持相册选图识账。
- **纯本地 SwiftData 持久化与 JSON 备份导出**：零自建服务器、零第三方依赖、强制 HTTPS。

## 零成本云端打包（GitHub Actions `macos-15`）

无需购买 Mac 或 \$99 苹果开发者账号，推到公开仓库后：

1. 进入 GitHub 仓库 **Actions -> Build iOS Unsigned IPA -> Run workflow**（或推送标签 `ios-v2.4.0`）。
2. 工作流自动执行：
   - `xcodegen generate` 生成 Xcode 工程
   - `xcodebuild test` 运行 `HarvestBillTests` 单元测试
   - `xcodebuild build`（`CODE_SIGNING_ALLOWED=NO`）编译无签设备包并打包为 `HarvestBill-unsigned.ipa`
3. 在 Actions Artifacts 或对应 Release 下载 `HarvestBill-unsigned.ipa`。

## iPhone 安装方式（SideStore / 自签工具）

1. **SideStore（免费 Apple ID，推荐）**：首次用电脑配对一次后，手机自带本地回环 VPN 每 7 天一键续签；导入 `HarvestBill-unsigned.ipa` 即可安装（也可配合 `sidestore_source.json` 订阅源）。
2. **Sideloadly / Feather / ESign**：同样直接导入 `HarvestBill-unsigned.ipa` 签名安装。

## 隐私与协议说明

- `NSAllowsArbitraryLoads = false`（全局禁止明文 HTTP）。
- 仅在用户主动绑定坚果云共享账本时与用户自己的 HTTPS WebDAV 空间通信，其余功能全程离线运行。
