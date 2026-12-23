import Foundation
import Observation
import SwiftData
import SwiftUI

struct MonthlySummary: Equatable {
    var expenseCents: Int64 = 0
    var incomeCents: Int64 = 0
    var otherCents: Int64 = 0
    var balanceCents: Int64 { incomeCents - expenseCents }
}

struct CategoryBreakdown: Identifiable {
    var id: String { "\(type.rawValue):\(name)" }
    let name: String
    let type: TransactionType
    let totalCents: Int64
    let count: Int
}

@Observable
@MainActor
final class LedgerViewModel {
    let syncManager = SharedLedgerSyncManager()

    var activeBookId: String {
        didSet { UserDefaults.standard.set(activeBookId, forKey: "active_book_id_v1") }
    }
    var selectedYear: Int
    var selectedMonth: Int
    var ledgerFilter: BillTypeFilter = .ALL
    var statsFilter: BillTypeFilter = .ALL
    var searchQuery: String = ""

    var syncingBookIds = Set<String>()
    var isMutatingBook = false
    var isTestingWebDav = false
    var toastMessage: String?

    private var autoSyncTasks: [String: Task<Void, Never>] = [:]
    private let webdav = WebDavSyncTransport()

    init() {
        let cal = Calendar.current
        let now = Date()
        self.selectedYear = cal.component(.year, from: now)
        self.selectedMonth = cal.component(.month, from: now)
        self.activeBookId = UserDefaults.standard.string(forKey: "active_book_id_v1") ?? LedgerBook.personalBookId
    }

    var monthTitle: String { "\(selectedYear)年\(selectedMonth)月" }

    private func commit(_ context: ModelContext) -> Bool {
        do {
            try context.save()
            return true
        } catch {
            context.rollback()
            showToast("保存失败：\(error.localizedDescription)")
            return false
        }
    }

    func ensurePersonalBook(context: ModelContext) {
        let pid = LedgerBook.personalBookId
        var desc = FetchDescriptor<LedgerBook>(predicate: #Predicate { $0.bookId == pid })
        desc.fetchLimit = 1
        do {
            guard try context.fetch(desc).isEmpty else { return }
            context.insert(LedgerBook.personalDefault())
            try context.save()
        } catch {
            context.rollback()
            showToast("初始化个人账本失败：\(error.localizedDescription)")
        }
    }

    func activeBook(from books: [LedgerBook]) -> LedgerBook {
        books.first { $0.bookId == activeBookId }
            ?? books.first { $0.bookId == LedgerBook.personalBookId }
            ?? LedgerBook.personalDefault()
    }

    func prevMonth() {
        if selectedMonth == 1 {
            selectedMonth = 12
            selectedYear -= 1
        } else {
            selectedMonth -= 1
        }
    }

    func nextMonth() {
        if selectedMonth == 12 {
            selectedMonth = 1
            selectedYear += 1
        } else {
            selectedMonth += 1
        }
    }

    func monthRangeMs() -> (Int64, Int64) {
        var comps = DateComponents()
        comps.year = selectedYear
        comps.month = selectedMonth
        comps.day = 1
        let cal = Calendar.current
        let start = cal.date(from: comps) ?? Date()
        let end = cal.date(byAdding: .month, value: 1, to: start) ?? start.addingTimeInterval(31 * 86400)
        return (Int64(start.timeIntervalSince1970 * 1000), Int64(end.timeIntervalSince1970 * 1000))
    }

    func filteredMonthTransactions(_ all: [BillTransaction], bookId: String) -> [BillTransaction] {
        let (start, end) = monthRangeMs()
        return all
            .filter { $0.deletedAtMs == 0 && $0.bookId == bookId && $0.timestampMs >= start && $0.timestampMs < end }
            .sorted {
                if $0.isPinned != $1.isPinned { return $0.isPinned }
                return $0.timestampMs > $1.timestampMs
            }
    }

    func computeSummary(_ txs: [BillTransaction]) -> MonthlySummary {
        var s = MonthlySummary()
        for tx in txs {
            switch TransactionType.fromName(tx.type) {
            case .EXPENSE: s.expenseCents += tx.amountCents
            case .INCOME: s.incomeCents += tx.amountCents
            case .TRANSFER: s.otherCents += tx.amountCents
            }
        }
        return s
    }

    func computeCategoryTotals(_ txs: [BillTransaction], filter: BillTypeFilter) -> [CategoryBreakdown] {
        let scoped = filter.txType.map { t in txs.filter { $0.type == t.rawValue } } ?? txs
        let grouped = Dictionary(grouping: scoped) { "\($0.type):\($0.categoryName)" }
        return grouped.values.compactMap { rows in
            guard let first = rows.first else { return nil }
            return CategoryBreakdown(
                name: first.categoryName,
                type: TransactionType.fromName(first.type),
                totalCents: rows.reduce(Int64(0)) { $0 + $1.amountCents },
                count: rows.count
            )
        }.sorted { $0.totalCents > $1.totalCents }
    }

    func showToast(_ message: String) {
        toastMessage = message
        Task {
            try? await Task.sleep(for: .seconds(2.4))
            if toastMessage == message {
                toastMessage = nil
            }
        }
    }

    func saveTransaction(
        existing: BillTransaction?,
        targetBook: LedgerBook,
        amountCents: Int64,
        type: TransactionType,
        categoryName: String,
        merchant: String,
        channel: PaymentChannel,
        note: String,
        timestampMs: Int64,
        context: ModelContext
    ) {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let deviceId = KeychainStore.getOrCreateDeviceId()

        if let existing {
            guard existing.deletedAtMs == 0 else {
                showToast("该账单已被删除，无法更新")
                return
            }
            existing.amountCents = amountCents
            existing.type = type.rawValue
            existing.categoryName = categoryName
            existing.merchant = merchant.isEmpty ? categoryName : merchant
            existing.paymentChannel = channel.rawValue
            existing.note = note
            existing.timestampMs = timestampMs
            existing.originDeviceId = deviceId
            existing.updatedAtMs = max(nowMs, existing.updatedAtMs + 1)
            guard commit(context) else { return }
            showToast("已更新账单")
            if existing.bookId != LedgerBook.personalBookId {
                scheduleAutoSync(bookId: existing.bookId, context: context)
            }
        } else {
            let tx = BillTransaction(
                bookId: targetBook.bookId,
                amountCents: amountCents,
                type: type.rawValue,
                categoryName: categoryName,
                merchant: merchant.isEmpty ? categoryName : merchant,
                paymentChannel: channel.rawValue,
                note: note,
                timestampMs: timestampMs,
                captureSource: CaptureSource.MANUAL.rawValue,
                memberName: targetBook.isShared ? targetBook.memberNickname : "",
                originDeviceId: deviceId,
                updatedAtMs: nowMs,
                deletedAtMs: 0
            )
            context.insert(tx)
            guard commit(context) else { return }
            showToast(targetBook.isShared ? "已记入共享账本「\(targetBook.name)」" : "已保存记账")
            if targetBook.isShared {
                scheduleAutoSync(bookId: targetBook.bookId, context: context)
            }
        }
    }

    func togglePin(_ tx: BillTransaction, context: ModelContext) {
        guard tx.deletedAtMs == 0 else { return }
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        tx.isPinned.toggle()
        tx.updatedAtMs = max(nowMs, tx.updatedAtMs + 1)
        tx.originDeviceId = KeychainStore.getOrCreateDeviceId()
        guard commit(context) else { return }
        showToast(tx.isPinned ? "已置顶" : "已取消置顶")
        if tx.bookId != LedgerBook.personalBookId {
            scheduleAutoSync(bookId: tx.bookId, context: context)
        }
    }

    func deleteTransaction(_ tx: BillTransaction, context: ModelContext) {
        guard tx.deletedAtMs == 0 else { return }
        if tx.bookId != LedgerBook.personalBookId {
            let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
            let tomb = max(nowMs, tx.updatedAtMs + 1)
            tx.deletedAtMs = tomb
            tx.updatedAtMs = tomb
            tx.originDeviceId = KeychainStore.getOrCreateDeviceId()
            guard commit(context) else { return }
            scheduleAutoSync(bookId: tx.bookId, context: context)
        } else {
            context.delete(tx)
            guard commit(context) else { return }
        }
        showToast("已删除账单")
    }

    func selectBook(_ book: LedgerBook, context: ModelContext) {
        activeBookId = book.bookId
        if book.isShared {
            showToast("已切换至共享账本「\(book.name)」")
            syncBook(book, context: context, silent: true)
        } else {
            showToast("已切换至「\(book.name)」")
        }
    }

    func syncBook(_ book: LedgerBook, context: ModelContext, silent: Bool = false) {
        guard book.isShared else {
            if !silent { showToast("当前为本地个人账本，无需云端同步") }
            return
        }
        guard !syncingBookIds.contains(book.bookId) else { return }
        syncingBookIds.insert(book.bookId)
        Task {
            defer { syncingBookIds.remove(book.bookId) }
            do {
                let res = try await syncManager.syncBook(book, context: context)
                if !silent || res.insertedCount > 0 || res.updatedCount > 0 || res.deletedCount > 0 {
                    showToast("「\(res.bookName)」\(res.summaryText())")
                }
            } catch {
                if !silent {
                    showToast("同步失败：\(error.localizedDescription)")
                }
            }
        }
    }

    func syncActiveIfStale(books: [LedgerBook], context: ModelContext, minIntervalMs: Int64 = 20_000) {
        let book = activeBook(from: books)
        guard book.isShared else { return }
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        if nowMs - book.lastSyncAtMs >= minIntervalMs {
            syncBook(book, context: context, silent: true)
        }
    }

    func scheduleAutoSync(bookId: String, context: ModelContext) {
        autoSyncTasks[bookId]?.cancel()
        autoSyncTasks[bookId] = Task {
            try? await Task.sleep(for: .milliseconds(1600))
            guard !Task.isCancelled else { return }
            let desc = FetchDescriptor<LedgerBook>(predicate: #Predicate { $0.bookId == bookId })
            if let book = try? context.fetch(desc).first, book.isShared {
                syncBook(book, context: context, silent: true)
            }
        }
    }

    func hasUnsyncedChanges(_ book: LedgerBook, context: ModelContext) -> Bool {
        guard book.isShared else { return false }
        let bookId = book.bookId
        let desc = FetchDescriptor<BillTransaction>(predicate: #Predicate { $0.bookId == bookId })
        let rows = (try? context.fetch(desc)) ?? []
        return rows.contains { max($0.updatedAtMs, $0.deletedAtMs) > book.lastSyncAtMs }
    }

    func deleteSharedBookLocally(_ book: LedgerBook, context: ModelContext) {
        guard book.isShared && book.bookId != LedgerBook.personalBookId else { return }
        let bookId = book.bookId
        let bookName = book.name
        guard !syncingBookIds.contains(bookId) else {
            showToast("账本正在同步，请稍后再退出")
            return
        }
        autoSyncTasks.removeValue(forKey: bookId)?.cancel()
        let desc = FetchDescriptor<BillTransaction>(predicate: #Predicate { $0.bookId == bookId })
        do {
            let rows = try context.fetch(desc)
            for r in rows { context.delete(r) }
            context.delete(book)
            try context.save()
        } catch {
            context.rollback()
            showToast("退出失败：\(error.localizedDescription)")
            return
        }
        try? KeychainStore.delete(KeychainStore.webDavPasswordKey(bookId: bookId))
        try? KeychainStore.delete(KeychainStore.roomKeyKey(bookId: bookId))
        if activeBookId == bookId {
            activeBookId = LedgerBook.personalBookId
        }
        showToast("已退出并移除本地共享账本「\(bookName)」")
    }

    func recognizeAndRecordImage(_ image: UIImage, targetBook: LedgerBook, context: ModelContext) {
        showToast("正在离线 OCR 识别账单截图…")
        Task {
            do {
                let lines = try await BillOcrParser.recognizeLines(from: image)
                guard let parsed = BillOcrParser.parse(lines: lines) else {
                    showToast("未在截图中识别到有效金额")
                    return
                }
                saveTransaction(
                    existing: nil,
                    targetBook: targetBook,
                    amountCents: parsed.amountCents,
                    type: parsed.type,
                    categoryName: parsed.categoryName,
                    merchant: parsed.merchant,
                    channel: parsed.channel,
                    note: "离线 OCR 识图",
                    timestampMs: Int64(Date().timeIntervalSince1970 * 1000),
                    context: context
                )
            } catch {
                showToast("识图失败：\(error.localizedDescription)")
            }
        }
    }

    func exportBackupJSON(books: [LedgerBook], transactions: [BillTransaction]) -> String {
        let bookArr = books.map { b -> [String: Any] in
            [
                "bookId": b.bookId, "name": b.name, "isShared": b.isShared,
                "memberNickname": b.memberNickname, "webdavUrl": b.webdavUrl
            ]
        }
        let txArr = transactions.filter { $0.deletedAtMs == 0 }.map { t -> [String: Any] in
            [
                "syncUuid": t.syncUuid, "bookId": t.bookId, "amountCents": t.amountCents,
                "type": t.type, "categoryName": t.categoryName, "merchant": t.merchant,
                "paymentChannel": t.paymentChannel, "note": t.note,
                "timestampMs": t.timestampMs, "memberName": t.memberName, "isPinned": t.isPinned
            ]
        }
        let payload: [String: Any] = ["version": 1, "books": bookArr, "transactions": txArr]
        guard let data = try? JSONSerialization.data(withJSONObject: payload, options: [.prettyPrinted]),
              let str = String(data: data, encoding: .utf8) else {
            return "{}"
        }
        return str
    }

    func testWebDav(url: String, user: String, pass: String) async throws -> String {
        isTestingWebDav = true
        defer { isTestingWebDav = false }
        return try await webdav.testConnection(WebDavConfig(baseUrl: url, username: user, password: pass))
    }
}
