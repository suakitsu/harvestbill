import SwiftData
import SwiftUI

struct LedgerHomeView: View {
    @Environment(\.modelContext) private var context
    @Bindable var viewModel: LedgerViewModel
    let books: [LedgerBook]
    let allTransactions: [BillTransaction]
    let onOpenBookManager: () -> Void
    let onEditTransaction: (BillTransaction) -> Void

    @State private var showSearch = false

    private var activeBook: LedgerBook { viewModel.activeBook(from: books) }
    private var monthTxs: [BillTransaction] {
        viewModel.filteredMonthTransactions(allTransactions, bookId: activeBook.bookId)
    }
    private var summary: MonthlySummary { viewModel.computeSummary(monthTxs) }
    private var displayedTxs: [BillTransaction] {
        let q = viewModel.searchQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let base: [BillTransaction]
        if q.isEmpty {
            base = monthTxs
        } else {
            base = allTransactions.filter {
                $0.deletedAtMs == 0 && $0.bookId == activeBook.bookId && (
                    $0.merchant.lowercased().contains(q) ||
                    $0.categoryName.lowercased().contains(q) ||
                    $0.note.lowercased().contains(q) ||
                    $0.memberName.lowercased().contains(q)
                )
            }
        }
        guard let targetType = viewModel.ledgerFilter.txType else { return base }
        return base.filter { $0.type == targetType.rawValue }
    }

    var body: some View {
        ScrollView {
            LazyVStack(spacing: 12) {
                // Header: month switcher + search
                HStack {
                    HStack(spacing: 4) {
                        Button { viewModel.prevMonth() } label: {
                            Image(systemName: "chevron.left").font(.footnote.bold()).padding(6)
                        }
                        Text(viewModel.monthTitle)
                            .font(.subheadline.bold())
                            .foregroundStyle(GlassTheme.inkPrimary)
                        Button { viewModel.nextMonth() } label: {
                            Image(systemName: "chevron.right").font(.footnote.bold()).padding(6)
                        }
                    }
                    .foregroundStyle(GlassTheme.inkPrimary)
                    .padding(.horizontal, 6)
                    .padding(.vertical, 3)
                    .glassCard(cornerRadius: 20)

                    Spacer()

                    Button {
                        withAnimation { showSearch.toggle() }
                        if !showSearch { viewModel.searchQuery = "" }
                    } label: {
                        Image(systemName: showSearch ? "xmark" : "magnifyingglass")
                            .font(.system(size: 14, weight: .semibold))
                            .foregroundStyle(GlassTheme.inkPrimary)
                            .frame(width: 34, height: 34)
                            .glassCard(cornerRadius: 17)
                    }
                }

                // Active book switcher & sync button
                HStack {
                    Button(action: onOpenBookManager) {
                        HStack(spacing: 5) {
                            Image(systemName: activeBook.isShared ? "person.2.fill" : "person.fill")
                                .font(.caption)
                            Text(activeBook.name + (activeBook.isShared ? " · 共享" : ""))
                                .font(.caption.weight(.semibold))
                            Image(systemName: "chevron.down")
                                .font(.caption2.bold())
                        }
                        .foregroundStyle(activeBook.isShared ? GlassTheme.primary : GlassTheme.inkPrimary)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 7)
                        .background(activeBook.isShared ? GlassTheme.primarySoft : GlassTheme.cardBg, in: Capsule())
                        .overlay(Capsule().stroke(activeBook.isShared ? GlassTheme.primary.opacity(0.35) : GlassTheme.cardBorder, lineWidth: 0.9))
                    }

                    Spacer()

                    if activeBook.isShared {
                        let syncing = viewModel.syncingBookIds.contains(activeBook.bookId)
                        Button {
                            viewModel.syncBook(activeBook, context: context, silent: false)
                        } label: {
                            HStack(spacing: 5) {
                                if syncing {
                                    ProgressView().controlSize(.mini)
                                } else {
                                    Image(systemName: "arrow.triangle.2.circlepath").font(.caption)
                                }
                                Text(syncing ? "同步中…" : "立即同步").font(.caption.weight(.semibold))
                            }
                            .foregroundStyle(GlassTheme.primary)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 7)
                            .glassCard(cornerRadius: 18)
                        }
                        .disabled(syncing)
                    } else {
                        Button(action: onOpenBookManager) {
                            HStack(spacing: 4) {
                                Image(systemName: "person.2").font(.caption)
                                Text("多人共享").font(.caption.weight(.medium))
                            }
                            .foregroundStyle(GlassTheme.inkSecondary)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 7)
                            .glassCard(cornerRadius: 18)
                        }
                    }
                }

                if showSearch {
                    TextField("搜索商户、分类、成员或备注…", text: $viewModel.searchQuery)
                        .textFieldStyle(.plain)
                        .padding(12)
                        .glassCard(cornerRadius: 16)
                }

                // Hero Summary Card
                VStack(alignment: .leading, spacing: 12) {
                    HStack {
                        Text("本月总支出")
                            .font(.caption.weight(.medium))
                            .foregroundStyle(GlassTheme.inkSecondary)
                        Spacer()
                        Text("共 \(monthTxs.count) 笔")
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(GlassTheme.primary)
                            .padding(.horizontal, 9)
                            .padding(.vertical, 4)
                            .background(GlassTheme.primarySoft, in: Capsule())
                    }
                    Text("¥\(MoneyFormat.centsToYuanString(summary.expenseCents))")
                        .font(.system(size: 34, weight: .bold, design: .rounded))
                        .foregroundStyle(GlassTheme.inkPrimary)
                    HStack(spacing: 8) {
                        miniStatTile(title: "本月收入", value: "+¥\(MoneyFormat.centsToYuanString(summary.incomeCents))", color: GlassTheme.incomeGreen)
                        miniStatTile(title: "其他记录", value: "¥\(MoneyFormat.centsToYuanString(summary.otherCents))", color: GlassTheme.transferSlate)
                        miniStatTile(title: "本月结余", value: "¥\(MoneyFormat.centsToYuanString(summary.balanceCents))", color: GlassTheme.primary)
                    }
                }
                .padding(18)
                .background(
                    LinearGradient(
                        colors: [Color(hex: 0xEEF5FF), .white],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    )
                )
                .clipShape(RoundedRectangle(cornerRadius: 26, style: .continuous))
                .overlay(
                    RoundedRectangle(cornerRadius: 26, style: .continuous)
                        .stroke(Color.white, lineWidth: 1.2)
                )
                .shadow(color: GlassTheme.primary.opacity(0.08), radius: 14, y: 6)

                // 4-Way Segmented Filter
                Picker("账单筛选", selection: $viewModel.ledgerFilter) {
                    ForEach(BillTypeFilter.allCases) { f in
                        Text(f.label).tag(f)
                    }
                }
                .pickerStyle(.segmented)

                if displayedTxs.isEmpty {
                    VStack(spacing: 8) {
                        Image(systemName: "tray")
                            .font(.system(size: 34))
                            .foregroundStyle(GlassTheme.primary.opacity(0.45))
                        Text("本月暂无账单记录")
                            .font(.subheadline.bold())
                            .foregroundStyle(GlassTheme.inkPrimary)
                        Text("点击右下角「+」记一笔，或通过 iOS 快捷指令调用离线识图记账")
                            .font(.caption)
                            .foregroundStyle(GlassTheme.inkSecondary)
                            .multilineTextAlignment(.center)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 36)
                    .glassCard()
                } else {
                    ForEach(displayedTxs, id: \.syncUuid) { tx in
                        TransactionRowView(tx: tx)
                            .onTapGesture { onEditTransaction(tx) }
                            .contextMenu {
                                Button { onEditTransaction(tx) } label: {
                                    Label("编辑", systemImage: "pencil")
                                }
                                Button { viewModel.togglePin(tx, context: context) } label: {
                                    Label(tx.isPinned ? "取消置顶" : "置顶", systemImage: "pin")
                                }
                                Button(role: .destructive) { viewModel.deleteTransaction(tx, context: context) } label: {
                                    Label("删除", systemImage: "trash")
                                }
                            }
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 8)
            .padding(.bottom, 108)
        }
    }

    private func miniStatTile(title: String, value: String, color: Color) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            Text(title).font(.caption2).foregroundStyle(GlassTheme.inkSecondary)
            Text(value)
                .font(.caption.bold())
                .foregroundStyle(color)
                .lineLimit(1)
                .minimumScaleFactor(0.7)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(10)
        .background(Color.white.opacity(0.85), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
    }
}

private struct TransactionRowView: View {
    let tx: BillTransaction
    private static let timeFmt: DateFormatter = {
        let f = DateFormatter()
        f.dateFormat = "MM-dd HH:mm"
        return f
    }()

    var body: some View {
        let type = TransactionType.fromName(tx.type)
        let preset = CategoryPreset.find(name: tx.categoryName, type: type)
        let channel = PaymentChannel.fromName(tx.paymentChannel)
        let timeStr = Self.timeFmt.string(from: Date(timeIntervalSince1970: Double(tx.timestampMs) / 1000.0))

        HStack(spacing: 12) {
            ZStack {
                RoundedRectangle(cornerRadius: 13, style: .continuous)
                    .fill(Color(hex: preset.colorHex, alpha: 0.13))
                    .frame(width: 42, height: 42)
                Image(systemName: preset.symbolName)
                    .font(.system(size: 18, weight: .semibold))
                    .foregroundStyle(Color(hex: preset.colorHex))
            }

            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 4) {
                    if tx.isPinned {
                        Image(systemName: "pin.fill").font(.caption2).foregroundStyle(GlassTheme.primary)
                    }
                    Text(tx.merchant.isEmpty ? tx.categoryName : tx.merchant)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(GlassTheme.inkPrimary)
                        .lineLimit(1)
                }
                HStack(spacing: 5) {
                    Text(channel.shortLabel)
                        .font(.system(size: 10, weight: .semibold))
                        .foregroundStyle(GlassTheme.primary)
                        .padding(.horizontal, 6)
                        .padding(.vertical, 2)
                        .background(GlassTheme.primarySoft, in: RoundedRectangle(cornerRadius: 6))

                    if !tx.memberName.isEmpty {
                        Text(tx.memberName)
                            .font(.system(size: 10, weight: .semibold))
                            .foregroundStyle(Color(hex: 0x047857))
                            .padding(.horizontal, 6)
                            .padding(.vertical, 2)
                            .background(Color(hex: 0xECFDF5), in: RoundedRectangle(cornerRadius: 6))
                    }

                    Text("\(tx.categoryName) · \(timeStr)")
                        .font(.caption2)
                        .foregroundStyle(GlassTheme.inkSecondary)
                        .lineLimit(1)
                }
            }

            Spacer(minLength: 6)

            Text(MoneyFormat.centsToDisplay(tx.amountCents, type: type))
                .font(.subheadline.bold())
                .foregroundStyle(type == .INCOME ? GlassTheme.incomeGreen : (type == .TRANSFER ? GlassTheme.transferSlate : GlassTheme.inkPrimary))
                .lineLimit(1)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 12)
        .glassCard(cornerRadius: 20)
    }
}
