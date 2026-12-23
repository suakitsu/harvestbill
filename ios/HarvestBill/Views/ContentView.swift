import SwiftData
import SwiftUI

struct ContentView: View {
    @Environment(\.modelContext) private var context
    @Environment(\.scenePhase) private var scenePhase
    @Query(sort: \LedgerBook.createdAtMs) private var books: [LedgerBook]
    @Query(sort: \BillTransaction.timestampMs, order: .reverse) private var allTransactions: [BillTransaction]

    @Bindable var viewModel: LedgerViewModel
    @State private var selectedTab = 0
    @State private var showQuickAdd = false
    @State private var editingTx: BillTransaction?
    @State private var showBookManager = false

    private var activeBook: LedgerBook { viewModel.activeBook(from: books) }

    var body: some View {
        ZStack(alignment: .bottom) {
            GlassTheme.canvasBg.ignoresSafeArea()

            Group {
                switch selectedTab {
                case 0:
                    LedgerHomeView(
                        viewModel: viewModel,
                        books: books,
                        allTransactions: allTransactions,
                        onOpenBookManager: { showBookManager = true },
                        onEditTransaction: { editingTx = $0 }
                    )
                case 1:
                    StatsView(
                        viewModel: viewModel,
                        books: books,
                        allTransactions: allTransactions,
                        onOpenBookManager: { showBookManager = true }
                    )
                default:
                    SettingsView(
                        viewModel: viewModel,
                        books: books,
                        allTransactions: allTransactions,
                        onOpenBookManager: { showBookManager = true }
                    )
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)

            // Toast banner
            if let msg = viewModel.toastMessage {
                Text(msg)
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(.white)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 10)
                    .background(Color(hex: 0x1E293B).opacity(0.92), in: Capsule())
                    .padding(.bottom, 86)
                    .transition(.move(edge: .bottom).combined(with: .opacity))
            }

            // Liquid-Glass 3-tab capsule dock + standalone '+' button
            HStack(spacing: 12) {
                HStack(spacing: 0) {
                    dockItem(index: 0, title: "账单", symbol: "doc.text.fill")
                    dockItem(index: 1, title: "统计", symbol: "chart.pie.fill")
                    dockItem(index: 2, title: "设置", symbol: "gearshape.fill")
                }
                .padding(4)
                .background(.ultraThinMaterial, in: Capsule())
                .overlay(Capsule().stroke(Color.white.opacity(0.85), lineWidth: 1))
                .shadow(color: .black.opacity(0.08), radius: 12, y: 4)

                Button {
                    editingTx = nil
                    showQuickAdd = true
                } label: {
                    Image(systemName: "plus")
                        .font(.system(size: 22, weight: .bold))
                        .foregroundStyle(.white)
                        .frame(width: 56, height: 56)
                        .background(
                            LinearGradient(
                                colors: [GlassTheme.accent, GlassTheme.primary],
                                startPoint: .topLeading,
                                endPoint: .bottomTrailing
                            ),
                            in: Circle()
                        )
                        .shadow(color: GlassTheme.primary.opacity(0.35), radius: 10, y: 4)
                }
                .accessibilityLabel("记一笔")
            }
            .padding(.horizontal, 20)
            .padding(.bottom, 8)
        }
        .animation(.easeOut(duration: 0.22), value: viewModel.toastMessage)
        .onAppear {
            viewModel.ensurePersonalBook(context: context)
            viewModel.syncActiveIfStale(books: books, context: context)
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active {
                viewModel.syncActiveIfStale(books: books, context: context)
            }
        }
        .sheet(isPresented: $showQuickAdd) {
            let boundBook = activeBook
            QuickRecordSheet(
                initialTx: nil,
                targetBookLabel: boundBook.isShared ? boundBook.name : nil,
                onSave: { cents, type, cat, merchant, channel, note, ts in
                    viewModel.saveTransaction(
                        existing: nil,
                        targetBook: boundBook,
                        amountCents: cents,
                        type: type,
                        categoryName: cat,
                        merchant: merchant,
                        channel: channel,
                        note: note,
                        timestampMs: ts,
                        context: context
                    )
                },
                onDelete: nil
            )
        }
        .sheet(item: $editingTx) { tx in
            QuickRecordSheet(
                initialTx: tx,
                targetBookLabel: nil,
                onSave: { cents, type, cat, merchant, channel, note, ts in
                    viewModel.saveTransaction(
                        existing: tx,
                        targetBook: activeBook,
                        amountCents: cents,
                        type: type,
                        categoryName: cat,
                        merchant: merchant,
                        channel: channel,
                        note: note,
                        timestampMs: ts,
                        context: context
                    )
                },
                onDelete: {
                    viewModel.deleteTransaction(tx, context: context)
                }
            )
        }
        .sheet(isPresented: $showBookManager) {
            SharedBookManagerSheet(viewModel: viewModel, books: books)
        }
    }

    private func dockItem(index: Int, title: String, symbol: String) -> some View {
        let selected = selectedTab == index
        return Button {
            withAnimation(.easeOut(duration: 0.2)) { selectedTab = index }
        } label: {
            VStack(spacing: 3) {
                Image(systemName: symbol)
                    .font(.system(size: 16, weight: .semibold))
                Text(title)
                    .font(.system(size: 10.5, weight: selected ? .bold : .medium))
            }
            .foregroundStyle(selected ? GlassTheme.primary : GlassTheme.inkSecondary)
            .frame(maxWidth: .infinity)
            .frame(height: 48)
            .background(selected ? GlassTheme.primarySoft : Color.clear, in: Capsule())
        }
    }
}
