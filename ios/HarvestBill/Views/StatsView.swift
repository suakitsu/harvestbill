import SwiftUI

struct StatsView: View {
    @Bindable var viewModel: LedgerViewModel
    let books: [LedgerBook]
    let allTransactions: [BillTransaction]
    let onOpenBookManager: () -> Void

    private var activeBook: LedgerBook { viewModel.activeBook(from: books) }
    private var monthTxs: [BillTransaction] {
        viewModel.filteredMonthTransactions(allTransactions, bookId: activeBook.bookId)
    }
    private var summary: MonthlySummary { viewModel.computeSummary(monthTxs) }
    private var breakdown: [CategoryBreakdown] {
        viewModel.computeCategoryTotals(monthTxs, filter: viewModel.statsFilter)
    }
    private var aaSettlement: AaSettlementSummary {
        activeBook.isShared ? SharedBookMergeEngine.computeAaSettlement(monthTxs) : .empty
    }

    var body: some View {
        ScrollView {
            LazyVStack(spacing: 12) {
                HStack {
                    HStack(spacing: 4) {
                        Button { viewModel.prevMonth() } label: { Image(systemName: "chevron.left").padding(6) }
                        Text(viewModel.monthTitle).font(.subheadline.bold())
                        Button { viewModel.nextMonth() } label: { Image(systemName: "chevron.right").padding(6) }
                    }
                    .foregroundStyle(GlassTheme.inkPrimary)
                    .padding(.horizontal, 6)
                    .padding(.vertical, 3)
                    .glassCard(cornerRadius: 20)

                    Spacer()

                    Button(action: onOpenBookManager) {
                        HStack(spacing: 4) {
                            Image(systemName: activeBook.isShared ? "person.2.fill" : "person.fill").font(.caption)
                            Text("\(activeBook.name) · \(monthTxs.count)笔").font(.caption.weight(.semibold))
                            Image(systemName: "chevron.down").font(.caption2.bold())
                        }
                        .foregroundStyle(GlassTheme.primary)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 7)
                        .background(GlassTheme.primarySoft, in: Capsule())
                    }
                }

                Picker("统计筛选", selection: $viewModel.statsFilter) {
                    ForEach(BillTypeFilter.allCases) { f in Text(f.label).tag(f) }
                }
                .pickerStyle(.segmented)

                // 2x2 KPI Grid
                LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: 8) {
                    kpiCard(title: "总支出", value: "¥\(MoneyFormat.centsToYuanString(summary.expenseCents))", color: GlassTheme.inkPrimary)
                    kpiCard(title: "总收入", value: "+¥\(MoneyFormat.centsToYuanString(summary.incomeCents))", color: GlassTheme.incomeGreen)
                    kpiCard(title: "其他记录", value: "¥\(MoneyFormat.centsToYuanString(summary.otherCents))", color: GlassTheme.transferSlate)
                    kpiCard(title: "月结余", value: "¥\(MoneyFormat.centsToYuanString(summary.balanceCents))", color: GlassTheme.primary)
                }

                if activeBook.isShared {
                    aaSettlementCard
                }

                // Category breakdown
                VStack(alignment: .leading, spacing: 12) {
                    Text("\(viewModel.statsFilter.label)分类排行")
                        .font(.subheadline.bold())
                        .foregroundStyle(GlassTheme.inkPrimary)
                    if breakdown.isEmpty {
                        Text("暂无统计数据").font(.caption).foregroundStyle(GlassTheme.inkSecondary)
                    } else {
                        let total = max(Int64(1), breakdown.reduce(Int64(0)) { $0 + $1.totalCents })
                        ForEach(breakdown) { item in
                            let ratio = Double(item.totalCents) / Double(total)
                            let pct = Int((ratio * 100.0).rounded())
                            let preset = CategoryPreset.find(name: item.name, type: item.type)
                            VStack(spacing: 4) {
                                HStack {
                                    Text("\(item.name)（\(item.count)笔 · \(pct)%）")
                                        .font(.caption.weight(.semibold))
                                        .foregroundStyle(GlassTheme.inkPrimary)
                                    Spacer()
                                    Text("¥\(MoneyFormat.centsToYuanString(item.totalCents))")
                                        .font(.caption.bold())
                                        .foregroundStyle(GlassTheme.inkPrimary)
                                }
                                ProgressView(value: min(1.0, max(0.0, ratio)))
                                    .tint(Color(hex: preset.colorHex))
                            }
                        }
                    }
                }
                .padding(16)
                .glassCard()
            }
            .padding(.horizontal, 16)
            .padding(.top, 8)
            .padding(.bottom, 108)
        }
    }

    private var aaSettlementCard: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Label("成员支出与 AA 结算", systemImage: "person.2.fill")
                    .font(.subheadline.bold())
                    .foregroundStyle(GlassTheme.inkPrimary)
                Spacer()
                if !aaSettlement.members.isEmpty {
                    Text("人均 ¥\(MoneyFormat.centsToYuanString(aaSettlement.averagePerMemberCents))")
                        .font(.caption.bold())
                        .foregroundStyle(GlassTheme.primary)
                }
            }

            if aaSettlement.members.isEmpty {
                Text("共享账本「\(activeBook.name)」本月暂无成员支出记录。")
                    .font(.caption)
                    .foregroundStyle(GlassTheme.inkSecondary)
            } else {
                let total = max(Int64(1), aaSettlement.totalExpenseCents)
                ForEach(aaSettlement.members) { m in
                    let ratio = Double(m.expenseCents) / Double(total)
                    let pct = Int((ratio * 100.0).rounded())
                    VStack(spacing: 4) {
                        HStack {
                            Text("\(m.memberName)（\(m.count)笔 · \(pct)%）")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(GlassTheme.inkPrimary)
                            Spacer()
                            Text("¥\(MoneyFormat.centsToYuanString(m.expenseCents))")
                                .font(.caption.bold())
                                .foregroundStyle(GlassTheme.inkPrimary)
                        }
                        ProgressView(value: min(1.0, max(0.0, ratio)))
                            .tint(GlassTheme.primary)
                    }
                }

                if aaSettlement.members.count >= 2 {
                    Divider()
                    if aaSettlement.transfers.isEmpty {
                        Text("本月各位成员支出已持平，无需额外转账。")
                            .font(.caption.weight(.medium))
                            .foregroundStyle(GlassTheme.incomeGreen)
                    } else {
                        Text("AA 建议结算方案")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(GlassTheme.inkSecondary)
                        ForEach(aaSettlement.transfers) { t in
                            HStack {
                                HStack(spacing: 6) {
                                    Text(t.fromMember).font(.caption.bold())
                                    Image(systemName: "arrow.right").font(.caption2).foregroundStyle(GlassTheme.primary)
                                    Text(t.toMember).font(.caption.bold())
                                }
                                Spacer()
                                Text("¥\(MoneyFormat.centsToYuanString(t.amountCents))")
                                    .font(.subheadline.bold())
                                    .foregroundStyle(GlassTheme.primary)
                            }
                            .padding(.horizontal, 12)
                            .padding(.vertical, 8)
                            .background(GlassTheme.primarySoft, in: RoundedRectangle(cornerRadius: 12))
                        }
                    }
                }
            }
        }
        .padding(16)
        .glassCard()
    }

    private func kpiCard(title: String, value: String, color: Color) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title).font(.caption).foregroundStyle(GlassTheme.inkSecondary)
            Text(value)
                .font(.headline.bold())
                .foregroundStyle(color)
                .lineLimit(1)
                .minimumScaleFactor(0.7)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(14)
        .glassCard(cornerRadius: 18)
    }
}
