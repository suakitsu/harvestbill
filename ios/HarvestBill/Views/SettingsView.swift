import PhotosUI
import SwiftData
import SwiftUI
import UIKit

struct SettingsView: View {
    @Environment(\.modelContext) private var context
    @Bindable var viewModel: LedgerViewModel
    let books: [LedgerBook]
    let allTransactions: [BillTransaction]
    let onOpenBookManager: () -> Void

    @State private var selectedPhoto: PhotosPickerItem?
    @State private var exportURL: URL?

    private var activeBook: LedgerBook { viewModel.activeBook(from: books) }
    private var sharedCount: Int { books.filter(\.isShared).count }

    var body: some View {
        ScrollView {
            VStack(spacing: 12) {
                // Header
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("丰收账本 iOS").font(.title3.bold()).foregroundStyle(GlassTheme.inkPrimary)
                        Text("纯本地离线 · 端到端加密共享 · 与安卓版无缝互通")
                            .font(.caption).foregroundStyle(GlassTheme.inkSecondary)
                    }
                    Spacer()
                }
                .padding(.vertical, 6)

                // Shared ledger card
                Button(action: onOpenBookManager) {
                    HStack(spacing: 12) {
                        Image(systemName: "person.2.fill")
                            .foregroundStyle(GlassTheme.primary)
                            .frame(width: 40, height: 40)
                            .background(GlassTheme.primarySoft, in: Circle())
                        VStack(alignment: .leading, spacing: 2) {
                            HStack(spacing: 6) {
                                Text("多人共享账本").font(.subheadline.bold()).foregroundStyle(GlassTheme.inkPrimary)
                                Text(sharedCount > 0 ? "\(sharedCount) 个共享中" : "坚果云加密")
                                    .font(.system(size: 10, weight: .semibold))
                                    .foregroundStyle(sharedCount > 0 ? Color(hex: 0x047857) : GlassTheme.primary)
                                    .padding(.horizontal, 6)
                                    .padding(.vertical, 2)
                                    .background(sharedCount > 0 ? Color(hex: 0xECFDF5) : GlassTheme.primarySoft, in: RoundedRectangle(cornerRadius: 6))
                            }
                            Text("当前：\(activeBook.name) · 3 步绑定坚果云，支持口令加入")
                                .font(.caption2).foregroundStyle(GlassTheme.inkSecondary)
                        }
                        Spacer()
                        Image(systemName: "chevron.right").font(.caption.bold()).foregroundStyle(GlassTheme.inkSecondary)
                    }
                    .padding(14)
                    .glassCard()
                }

                // Shortcuts / Vision OCR card
                VStack(alignment: .leading, spacing: 10) {
                    Label("iOS 快捷指令 + 离线识图记账", systemImage: "doc.viewfinder")
                        .font(.subheadline.bold())
                        .foregroundStyle(GlassTheme.inkPrimary)

                    Text("因 iOS 系统限制不支持无障碍后台监听，推荐使用自带「快捷指令」实现一步自动识图记账：")
                        .font(.caption)
                        .foregroundStyle(GlassTheme.inkSecondary)

                    VStack(alignment: .leading, spacing: 5) {
                        Text("1. 打开系统「快捷指令」-> 底部「自动化」-> 新建（如关闭微信/支付宝时触发，或绑定「轻点背面两下 / 操作按钮」）。")
                        Text("2. 添加动作：「截屏」-> 搜索「丰收账本」-> 选择「识别账单截图并记账」。")
                        Text("3. 全程调用系统 Apple Vision 离线中文 OCR，无需联网。")
                    }
                    .font(.caption2)
                    .foregroundStyle(GlassTheme.inkPrimary)

                    PhotosPicker(selection: $selectedPhoto, matching: .images) {
                        Label("从相册选择账单截图立即识图", systemImage: "photo.on.rectangle")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.white)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 11)
                            .background(GlassTheme.primary, in: RoundedRectangle(cornerRadius: 12))
                    }
                    .onChange(of: selectedPhoto) { _, item in
                        guard let item else { return }
                        Task {
                            if let data = try? await item.loadTransferable(type: Data.self),
                               let image = UIImage(data: data) {
                                viewModel.recognizeAndRecordImage(image, targetBook: activeBook, context: context)
                            }
                            selectedPhoto = nil
                        }
                    }
                }
                .padding(14)
                .glassCard()

                // Export & Privacy card
                VStack(alignment: .leading, spacing: 10) {
                    Label("备份与隐私安全", systemImage: "lock.shield")
                        .font(.subheadline.bold())
                        .foregroundStyle(GlassTheme.inkPrimary)

                    Button {
                        let json = viewModel.exportBackupJSON(books: books, transactions: allTransactions)
                        let url = FileManager.default.temporaryDirectory.appendingPathComponent("harvestbill_ios_backup.json")
                        try? json.data(using: .utf8)?.write(to: url)
                        exportURL = url
                        viewModel.showToast("已生成本地 JSON 备份，点击下方分享保存")
                    } label: {
                        Label("导出 JSON 备份文件", systemImage: "square.and.arrow.up")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(GlassTheme.primary)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 10)
                            .background(GlassTheme.primarySoft, in: RoundedRectangle(cornerRadius: 12))
                    }

                    if let exportURL {
                        ShareLink(item: exportURL) {
                            Label("保存或分享备份文件", systemImage: "folder")
                                .font(.caption.weight(.semibold))
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 8)
                        }
                    }

                    Text("所有敏感凭据（WebDAV 应用密码、共享房间密钥）均通过 iOS Keychain 加密存储，全局强制 HTTPS；无自建服务器、无广告、无埋点。")
                        .font(.caption2)
                        .foregroundStyle(GlassTheme.inkSecondary)
                }
                .padding(14)
                .glassCard()
            }
            .padding(.horizontal, 16)
            .padding(.top, 8)
            .padding(.bottom, 108)
        }
    }
}
