import SwiftData
import SwiftUI
import UIKit

private enum BookSheetMode {
    case list
    case createWizard
    case join
    case edit
}

struct SharedBookManagerSheet: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.modelContext) private var context

    @Bindable var viewModel: LedgerViewModel
    let books: [LedgerBook]

    @State private var mode: BookSheetMode = .list
    @State private var wizardStep = 1
    @State private var createName = "情侣日常"
    @State private var createNickname = ""
    @State private var createUrl = WebDavSyncTransport.jianguoyunBaseUrl
    @State private var createUsername = ""
    @State private var createPassword = ""
    @State private var showCustomUrl = false
    @State private var wizardError: String?
    @State private var createdBook: LedgerBook?
    @State private var createdInviteMsg: String?

    @State private var joinNickname = ""
    @State private var joinInvite = ""
    @State private var joinError: String?
    @State private var detectedClipInvite: String?

    @State private var editingBook: LedgerBook?
    @State private var editName = ""
    @State private var editNickname = ""
    @State private var editUrl = ""
    @State private var editUsername = ""
    @State private var editPassword = ""
    @State private var editError: String?

    @State private var pendingDeleteBook: LedgerBook?
    @State private var pendingDeleteDirty = false
    @State private var isWorking = false

    private var activeBook: LedgerBook { viewModel.activeBook(from: books) }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 12) {
                    switch mode {
                    case .list: listView
                    case .createWizard: createWizardView
                    case .join: joinView
                    case .edit: editView
                    }
                }
                .padding(16)
            }
            .background(GlassTheme.canvasBg)
            .navigationTitle(navTitle)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(mode == .list ? "关闭" : "返回") {
                        switch mode {
                        case .list: dismiss()
                        case .createWizard:
                            if wizardStep == 2 { wizardStep = 1 } else { mode = .list }
                        default: mode = .list
                        }
                    }
                }
            }
            .alert(
                "退出共享账本「\(pendingDeleteBook?.name ?? "")」？",
                isPresented: Binding(get: { pendingDeleteBook != nil }, set: { if !$0 { pendingDeleteBook = nil } })
            ) {
                if pendingDeleteDirty, let target = pendingDeleteBook {
                    Button("先同步再退出") {
                        isWorking = true
                        Task {
                            defer { isWorking = false }
                            do {
                                _ = try await viewModel.syncManager.syncBook(target, context: context)
                                viewModel.deleteSharedBookLocally(target, context: context)
                                pendingDeleteBook = nil
                            } catch {
                                viewModel.showToast("同步失败，已保留本地数据")
                            }
                        }
                    }
                }
                Button(pendingDeleteDirty ? "放弃改动并退出" : "确认退出", role: .destructive) {
                    if let target = pendingDeleteBook {
                        viewModel.deleteSharedBookLocally(target, context: context)
                    }
                    pendingDeleteBook = nil
                }
                Button("取消", role: .cancel) { pendingDeleteBook = nil }
            } message: {
                Text(pendingDeleteDirty
                     ? "检测到本机仍有未上传至网盘的记账改动，建议先同步再退出以免丢失。"
                     : "将移除本机上该共享账本及本地流水，不会删除网盘中其他成员已同步的记录。")
            }
        }
    }

    private var navTitle: String {
        switch mode {
        case .list: return "账本与多人共享"
        case .createWizard:
            return wizardStep == 1 ? "新建共享账本 · 1/3" : (wizardStep == 2 ? "绑定坚果云 · 2/3" : "创建成功 · 3/3")
        case .join: return "通过邀请口令加入"
        case .edit: return "编辑共享账本"
        }
    }

    private var listView: some View {
        VStack(spacing: 12) {
            HStack(spacing: 10) {
                Button {
                    wizardStep = 1
                    wizardError = nil
                    showCustomUrl = false
                    createUrl = WebDavSyncTransport.jianguoyunBaseUrl
                    createdBook = nil
                    createdInviteMsg = nil
                    mode = .createWizard
                } label: {
                    Label("新建共享账本", systemImage: "plus")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.white)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 12)
                        .background(GlassTheme.primary, in: RoundedRectangle(cornerRadius: 14))
                }

                Button {
                    joinInvite = ""
                    joinError = nil
                    if let clip = UIPasteboard.general.string, clip.contains("harvestbill-share://v1/") {
                        detectedClipInvite = clip
                    } else {
                        detectedClipInvite = nil
                    }
                    mode = .join
                } label: {
                    Label("口令加入", systemImage: "key.fill")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(GlassTheme.primary)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 12)
                        .background(GlassTheme.cardSolid, in: RoundedRectangle(cornerRadius: 14))
                        .overlay(RoundedRectangle(cornerRadius: 14).stroke(GlassTheme.primary.opacity(0.45), lineWidth: 1))
                }
            }

            let displayBooks = books.contains(where: { $0.bookId == LedgerBook.personalBookId })
                ? books : [LedgerBook.personalDefault()] + books

            ForEach(displayBooks, id: \.bookId) { book in
                bookCard(book)
            }

            HStack(alignment: .top, spacing: 8) {
                Image(systemName: "lock.shield.fill").foregroundStyle(GlassTheme.primary).font(.footnote)
                Text("端到端 AES-256-GCM 加密：账单先在本机加密压缩，再按设备分片存入你自己的免费坚果云空间，与安卓版完全互通，不经任何第三方服务器。")
                    .font(.caption2)
                    .foregroundStyle(GlassTheme.inkSecondary)
            }
            .padding(12)
            .glassCard(cornerRadius: 16)
        }
    }

    private func bookCard(_ book: LedgerBook) -> some View {
        let selected = book.bookId == activeBook.bookId
        let syncing = viewModel.syncingBookIds.contains(book.bookId)
        return VStack(spacing: 10) {
            HStack(spacing: 10) {
                Image(systemName: book.isShared ? "person.2.fill" : "person.fill")
                    .font(.subheadline)
                    .foregroundStyle(book.isShared ? GlassTheme.primary : GlassTheme.inkPrimary)
                    .frame(width: 40, height: 40)
                    .background(book.isShared ? GlassTheme.primarySoft : Color(hex: 0xF1F5F9), in: Circle())
                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 6) {
                        Text(book.name).font(.subheadline.bold()).foregroundStyle(GlassTheme.inkPrimary)
                        Text(book.isShared ? "加密共享" : "本地个人")
                            .font(.system(size: 10, weight: .semibold))
                            .foregroundStyle(book.isShared ? Color(hex: 0x047857) : GlassTheme.inkSecondary)
                            .padding(.horizontal, 6)
                            .padding(.vertical, 2)
                            .background(book.isShared ? Color(hex: 0xECFDF5) : Color(hex: 0xF1F5F9), in: RoundedRectangle(cornerRadius: 6))
                    }
                    Text(book.isShared ? "昵称：\(book.memberNickname.isEmpty ? "我" : book.memberNickname)" : "仅存本机，个人记账默认归入此账本")
                        .font(.caption2)
                        .foregroundStyle(GlassTheme.inkSecondary)
                    if book.isShared && !book.lastSyncStatus.isEmpty {
                        Text(book.lastSyncStatus)
                            .font(.caption2)
                            .foregroundStyle(book.lastSyncStatus.hasPrefix("同步失败") ? GlassTheme.expenseRed : GlassTheme.incomeGreen)
                            .lineLimit(1)
                    }
                }
                Spacer()
                if selected {
                    Image(systemName: "checkmark.circle.fill").foregroundStyle(GlassTheme.primary).font(.title3)
                }
            }
            .contentShape(Rectangle())
            .onTapGesture {
                viewModel.selectBook(book, context: context)
                dismiss()
            }

            if book.isShared {
                Divider()
                HStack(spacing: 8) {
                    Button {
                        viewModel.syncBook(book, context: context, silent: false)
                    } label: {
                        Label(syncing ? "同步中…" : "立即同步", systemImage: "arrow.triangle.2.circlepath")
                            .font(.caption.weight(.semibold))
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 7)
                            .background(GlassTheme.primarySoft, in: RoundedRectangle(cornerRadius: 10))
                    }
                    .disabled(syncing)

                    Button {
                        if let msg = try? viewModel.syncManager.buildInviteMessage(for: book) {
                            UIPasteboard.general.string = msg
                            viewModel.showToast("邀请口令已复制，发给微信伙伴即可加入")
                        }
                    } label: {
                        Label("邀请口令", systemImage: "doc.on.doc")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(Color(hex: 0x047857))
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 7)
                            .background(Color(hex: 0xECFDF5), in: RoundedRectangle(cornerRadius: 10))
                    }

                    Button {
                        editingBook = book
                        editName = book.name
                        editNickname = book.memberNickname
                        editUrl = book.webdavUrl
                        editUsername = book.webdavUsername
                        editPassword = ""
                        editError = nil
                        mode = .edit
                    } label: {
                        Image(systemName: "pencil").padding(8).foregroundStyle(GlassTheme.inkSecondary)
                    }

                    Button(role: .destructive) {
                        pendingDeleteDirty = viewModel.hasUnsyncedChanges(book, context: context)
                        pendingDeleteBook = book
                    } label: {
                        Image(systemName: "trash").padding(8).foregroundStyle(GlassTheme.expenseRed)
                    }
                }
            }
        }
        .padding(14)
        .background(selected ? GlassTheme.cardSolid : GlassTheme.cardBg)
        .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 20, style: .continuous)
                .stroke(selected ? GlassTheme.primary : GlassTheme.cardBorder, lineWidth: selected ? 1.4 : 0.9)
        )
    }

    private var createWizardView: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 6) {
                stepPill(num: 1, title: "1 起名")
                stepPill(num: 2, title: "2 绑坚果云")
                stepPill(num: 3, title: "3 发口令")
            }

            if wizardStep == 1 {
                Text("先给你们的共享账本起个名字，并设置你的成员昵称（用于账单署名和 AA 结算）。")
                    .font(.caption)
                    .foregroundStyle(GlassTheme.inkSecondary)

                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(["情侣日常", "家庭账本", "室友合租", "旅行AA"], id: \.self) { preset in
                            Button { createName = preset } label: {
                                Text(preset)
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(createName == preset ? .white : GlassTheme.inkPrimary)
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 7)
                                    .background(createName == preset ? GlassTheme.primary : GlassTheme.cardSolid, in: Capsule())
                            }
                        }
                    }
                }

                TextField("共享账本名称", text: $createName)
                    .padding(12).glassCard(cornerRadius: 14)
                TextField("我的成员昵称（如：小王）", text: $createNickname)
                    .padding(12).glassCard(cornerRadius: 14)

                Button {
                    wizardStep = 2
                    wizardError = nil
                } label: {
                    Text("下一步：绑定免费坚果云")
                        .font(.subheadline.bold())
                        .foregroundStyle(.white)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 14)
                        .background(GlassTheme.primary, in: RoundedRectangle(cornerRadius: 14))
                }
                .disabled(createName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            } else if wizardStep == 2 {
                VStack(alignment: .leading, spacing: 10) {
                    Text("跟着 2 步拿到坚果云「应用密码」（完全免费）")
                        .font(.subheadline.bold())
                    Text("1. 坚果云网页版已移除「添加应用密码」按钮，请免费注册并在手机 App 或电脑客户端里操作。")
                        .font(.caption2).foregroundStyle(GlassTheme.inkSecondary)
                    HStack(spacing: 8) {
                        Link("去免费注册", destination: URL(string: WebDavSyncTransport.jianguoyunSignupUrl)!)
                            .font(.caption.weight(.semibold))
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 8)
                            .background(GlassTheme.primarySoft, in: RoundedRectangle(cornerRadius: 10))
                        Link("下载客户端", destination: URL(string: WebDavSyncTransport.jianguoyunDownloadUrl)!)
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.white)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 8)
                            .background(GlassTheme.primary, in: RoundedRectangle(cornerRadius: 10))
                    }
                    Divider()
                    Text("2. 客户端「设置 -> 第三方应用管理 -> 添加应用」，名称填 HarvestBill，复制生成的 16 位应用密码（非登录密码）。")
                        .font(.caption2).foregroundStyle(GlassTheme.inkSecondary)
                    Button {
                        UIPasteboard.general.string = "HarvestBill"
                        viewModel.showToast("已复制应用名 HarvestBill")
                    } label: {
                        Label("复制应用名：HarvestBill", systemImage: "doc.on.doc")
                            .font(.caption.weight(.semibold))
                            .padding(.horizontal, 10)
                            .padding(.vertical, 6)
                            .background(GlassTheme.primarySoft, in: RoundedRectangle(cornerRadius: 8))
                    }
                }
                .padding(14)
                .glassCard(cornerRadius: 16)

                TextField("坚果云注册邮箱", text: $createUsername)
                    .textInputAutocapitalization(.never)
                    .keyboardType(.emailAddress)
                    .padding(12).glassCard(cornerRadius: 14)

                HStack {
                    SecureField("刚复制的 16 位应用密码", text: $createPassword)
                    Button {
                        if let clip = UIPasteboard.general.string { createPassword = clip.trimmingCharacters(in: .whitespacesAndNewlines) }
                    } label: {
                        Image(systemName: "doc.on.clipboard").foregroundStyle(GlassTheme.primary)
                    }
                }
                .padding(12).glassCard(cornerRadius: 14)

                DisclosureGroup("高级选项：使用其他 HTTPS WebDAV 网盘", isExpanded: $showCustomUrl) {
                    TextField(WebDavSyncTransport.jianguoyunBaseUrl, text: $createUrl)
                        .textInputAutocapitalization(.never)
                        .keyboardType(.URL)
                        .padding(10)
                        .background(GlassTheme.cardSolid, in: RoundedRectangle(cornerRadius: 10))
                }
                .font(.caption)
                .foregroundStyle(GlassTheme.inkSecondary)

                if let err = wizardError {
                    errorBanner(err)
                }

                Button {
                    wizardError = nil
                    isWorking = true
                    Task {
                        defer { isWorking = false }
                        do {
                            let book = try await viewModel.syncManager.createSharedBook(
                                name: createName,
                                nickname: createNickname,
                                webdavUrl: createUrl.isEmpty ? WebDavSyncTransport.jianguoyunBaseUrl : createUrl,
                                username: createUsername,
                                password: createPassword,
                                context: context
                            )
                            createPassword = ""
                            viewModel.activeBookId = book.bookId
                            createdBook = book
                            createdInviteMsg = try? viewModel.syncManager.buildInviteMessage(for: book)
                            wizardStep = 3
                        } catch {
                            wizardError = error.localizedDescription
                        }
                    }
                } label: {
                    HStack {
                        if isWorking { ProgressView().tint(.white) }
                        Text(isWorking ? "正在验证并创建…" : "验证并一键创建共享账本")
                            .font(.subheadline.bold())
                    }
                    .foregroundStyle(.white)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 14)
                    .background(GlassTheme.primary, in: RoundedRectangle(cornerRadius: 14))
                }
                .disabled(isWorking || createUsername.isEmpty || createPassword.isEmpty)
            } else {
                VStack(alignment: .leading, spacing: 6) {
                    Label("共享账本「\(createdBook?.name ?? createName)」创建成功", systemImage: "checkmark.circle.fill")
                        .font(.subheadline.bold())
                        .foregroundStyle(Color(hex: 0x065F46))
                    Text("将下方口令发给伙伴（安卓和 iPhone 均互通），对方无需注册坚果云，粘贴即可一起记账。")
                        .font(.caption)
                        .foregroundStyle(Color(hex: 0x047857))
                }
                .padding(14)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(Color(hex: 0xECFDF5), in: RoundedRectangle(cornerRadius: 16))

                if let msg = createdInviteMsg {
                    Button {
                        UIPasteboard.general.string = msg
                        viewModel.showToast("邀请口令已复制，发到微信/QQ 即可")
                    } label: {
                        Label("一键复制邀请口令", systemImage: "doc.on.doc")
                            .font(.subheadline.bold())
                            .foregroundStyle(.white)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 13)
                            .background(GlassTheme.primary, in: RoundedRectangle(cornerRadius: 14))
                    }

                    ShareLink(item: msg) {
                        Label("直接分享到微信 / QQ", systemImage: "square.and.arrow.up")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(GlassTheme.primary)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 12)
                            .background(GlassTheme.cardSolid, in: RoundedRectangle(cornerRadius: 14))
                            .overlay(RoundedRectangle(cornerRadius: 14).stroke(GlassTheme.primary.opacity(0.45), lineWidth: 1))
                    }
                }

                Button("完成并开始记账") { dismiss() }
                    .font(.subheadline.weight(.semibold))
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 8)
            }
        }
    }

    private var joinView: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("无需注册坚果云！直接粘贴对方发来的整段微信消息或口令（支持与安卓版互加）。")
                .font(.caption)
                .foregroundStyle(GlassTheme.inkSecondary)

            if let detected = detectedClipInvite, joinInvite.isEmpty {
                Button {
                    joinInvite = detected
                    joinError = nil
                } label: {
                    Label("检测到剪贴板里的共享口令，点此一键填入", systemImage: "doc.on.clipboard.fill")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(Color(hex: 0x047857))
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(12)
                        .background(Color(hex: 0xECFDF5), in: RoundedRectangle(cornerRadius: 12))
                }
            }

            TextField("我的成员昵称（如：小美）", text: $joinNickname)
                .padding(12).glassCard(cornerRadius: 14)

            TextEditor(text: $joinInvite)
                .frame(minHeight: 110)
                .padding(8)
                .glassCard(cornerRadius: 14)
                .onChange(of: joinInvite) { _, _ in joinError = nil }

            if let err = joinError { errorBanner(err) }

            HStack(spacing: 10) {
                Button {
                    if let clip = UIPasteboard.general.string, !clip.isEmpty {
                        joinInvite = clip
                        joinError = nil
                    } else {
                        joinError = "剪贴板为空，请先复制邀请口令"
                    }
                } label: {
                    Label("粘贴剪贴板", systemImage: "doc.on.clipboard")
                        .font(.subheadline.weight(.semibold))
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 12)
                        .glassCard(cornerRadius: 14)
                }

                Button {
                    joinError = nil
                    isWorking = true
                    Task {
                        defer { isWorking = false }
                        do {
                            let (book, res) = try await viewModel.syncManager.joinSharedBookByInvite(
                                rawInvite: joinInvite,
                                nickname: joinNickname,
                                context: context
                            )
                            viewModel.activeBookId = book.bookId
                            viewModel.showToast("已加入「\(book.name)」· \(res.summaryText())")
                            dismiss()
                        } catch {
                            joinError = error.localizedDescription
                        }
                    }
                } label: {
                    HStack {
                        if isWorking { ProgressView().tint(.white) }
                        Text("加入并同步").font(.subheadline.bold())
                    }
                    .foregroundStyle(.white)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 12)
                    .background(GlassTheme.primary, in: RoundedRectangle(cornerRadius: 14))
                }
                .disabled(isWorking || joinInvite.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            }
        }
    }

    private var editView: some View {
        VStack(alignment: .leading, spacing: 12) {
            if let book = editingBook {
                TextField("账本名称", text: $editName).padding(12).glassCard(cornerRadius: 14)
                TextField("我的成员昵称", text: $editNickname).padding(12).glassCard(cornerRadius: 14)
                TextField("WebDAV 地址", text: $editUrl).textInputAutocapitalization(.never).padding(12).glassCard(cornerRadius: 14)
                TextField("WebDAV 账号", text: $editUsername).textInputAutocapitalization(.never).padding(12).glassCard(cornerRadius: 14)
                SecureField("新应用密码（留空保持不变）", text: $editPassword).padding(12).glassCard(cornerRadius: 14)
                if let err = editError { errorBanner(err) }
                Button {
                    editError = nil
                    isWorking = true
                    Task {
                        defer { isWorking = false }
                        do {
                            try await viewModel.syncManager.updateBookProfile(
                                book: book,
                                newName: editName,
                                newNickname: editNickname,
                                newUrl: editUrl,
                                newUsername: editUsername,
                                newPassword: editPassword,
                                context: context
                            )
                            viewModel.showToast("已保存配置")
                            mode = .list
                        } catch {
                            editError = error.localizedDescription
                        }
                    }
                } label: {
                    Text(isWorking ? "正在保存…" : "保存修改")
                        .font(.subheadline.bold())
                        .foregroundStyle(.white)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 14)
                        .background(GlassTheme.primary, in: RoundedRectangle(cornerRadius: 14))
                }
                .disabled(isWorking || editName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            }
        }
    }

    private func stepPill(num: Int, title: String) -> some View {
        let active = wizardStep == num
        let done = wizardStep > num
        return Text(title)
            .font(.caption.bold())
            .foregroundStyle(active ? .white : (done ? Color(hex: 0x047857) : GlassTheme.inkSecondary))
            .frame(maxWidth: .infinity)
            .padding(.vertical, 7)
            .background(active ? GlassTheme.primary : (done ? Color(hex: 0xECFDF5) : Color(hex: 0xE2E8F0)), in: RoundedRectangle(cornerRadius: 10))
    }

    private func errorBanner(_ message: String) -> some View {
        Text(message)
            .font(.caption)
            .foregroundStyle(GlassTheme.expenseRed)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(10)
            .background(Color(hex: 0xFEF2F2), in: RoundedRectangle(cornerRadius: 12))
            .overlay(RoundedRectangle(cornerRadius: 12).stroke(Color(hex: 0xFECACA), lineWidth: 0.8))
    }
}
