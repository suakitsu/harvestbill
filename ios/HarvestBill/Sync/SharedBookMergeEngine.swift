import CryptoKit
import Foundation

struct SyncTransactionRecord: Equatable {
    let syncUuid: String
    let amountCents: Int64
    let type: String
    let categoryName: String
    let merchant: String
    let paymentChannel: String
    let paymentMethod: String
    let note: String
    let timestamp: Int64
    let captureSource: String
    let isPinned: Bool
    let memberName: String
    let originDeviceId: String
    let updatedAt: Int64
    let deletedAt: Int64
}

struct DeviceSyncSnapshot {
    let version: Int
    let bookId: String
    let deviceId: String
    let exportedAt: Int64
    let records: [SyncTransactionRecord]
}

struct MemberExpenseSummary: Identifiable, Equatable {
    var id: String { memberName }
    let memberName: String
    let expenseCents: Int64
    let count: Int
    let shareDeltaCents: Int64
}

struct AaTransferSuggestion: Identifiable, Equatable {
    var id: String { "\(fromMember)->\(toMember):\(amountCents)" }
    let fromMember: String
    let toMember: String
    let amountCents: Int64
}

struct AaSettlementSummary: Equatable {
    let totalExpenseCents: Int64
    let averagePerMemberCents: Int64
    let members: [MemberExpenseSummary]
    let transfers: [AaTransferSuggestion]

    static let empty = AaSettlementSummary(
        totalExpenseCents: 0,
        averagePerMemberCents: 0,
        members: [],
        transfers: []
    )
}

enum MergeEngineError: LocalizedError {
    case invalidSnapshot(String)
    var errorDescription: String? {
        if case .invalidSnapshot(let msg) = self { return msg }
        return "同步快照无效"
    }
}

/// Byte-compatible with Android SharedBookMergeEngine.
enum SharedBookMergeEngine {
    private static let validTypes: Set<String> = Set(TransactionType.allCases.map(\.rawValue))

    static func toSyncRecord(_ tx: BillTransaction) -> SyncTransactionRecord? {
        let uuid = tx.syncUuid.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !uuid.isEmpty else { return nil }
        let del = max(0, tx.deletedAtMs)
        return SyncTransactionRecord(
            syncUuid: uuid,
            amountCents: tx.amountCents,
            type: tx.type,
            categoryName: tx.categoryName,
            merchant: tx.merchant,
            paymentChannel: tx.paymentChannel,
            paymentMethod: tx.paymentMethod,
            note: tx.note,
            timestamp: tx.timestampMs,
            captureSource: tx.captureSource,
            isPinned: tx.isPinned,
            memberName: tx.memberName,
            originDeviceId: tx.originDeviceId,
            updatedAt: max(tx.updatedAtMs, del),
            deletedAt: del
        )
    }

    static func serializeSnapshot(
        bookId: String,
        deviceId: String,
        exportedAt: Int64,
        records: [SyncTransactionRecord]
    ) throws -> String {
        let arr: [[String: Any]] = records.map { r in
            [
                "id": r.syncUuid,
                "amt": r.amountCents,
                "t": r.type,
                "cat": r.categoryName,
                "m": r.merchant,
                "ch": r.paymentChannel,
                "pm": r.paymentMethod,
                "n": r.note,
                "ts": r.timestamp,
                "src": r.captureSource,
                "pin": r.isPinned,
                "mem": r.memberName,
                "dev": r.originDeviceId,
                "upd": r.updatedAt,
                "del": r.deletedAt
            ]
        }
        let root: [String: Any] = [
            "v": 1,
            "bookId": bookId,
            "deviceId": deviceId,
            "exportedAt": exportedAt,
            "records": arr
        ]
        let data = try JSONSerialization.data(withJSONObject: root, options: [])
        guard let str = String(data: data, encoding: .utf8) else {
            throw MergeEngineError.invalidSnapshot("无法编码同步快照")
        }
        return str
    }

    static func parseSnapshot(_ jsonStr: String, expectedBookId: String) throws -> DeviceSyncSnapshot {
        guard let data = jsonStr.trimmingCharacters(in: .whitespacesAndNewlines).data(using: .utf8),
              let root = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] else {
            throw MergeEngineError.invalidSnapshot("同步快照 JSON 解析失败")
        }
        let v = (root["v"] as? NSNumber)?.intValue ?? 0
        guard v == 1 else {
            throw MergeEngineError.invalidSnapshot("不支持的同步快照版本: \(v)")
        }
        let bookId = (root["bookId"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        guard bookId == expectedBookId else {
            throw MergeEngineError.invalidSnapshot("同步快照账本 ID 不匹配")
        }
        let deviceId = (root["deviceId"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        let exportedAt = (root["exportedAt"] as? NSNumber)?.int64Value ?? 0
        let arr = root["records"] as? [[String: Any]] ?? []
        var records: [SyncTransactionRecord] = []
        records.reserveCapacity(arr.count)

        for o in arr {
            let uuid = (o["id"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let amt = (o["amt"] as? NSNumber)?.int64Value ?? -1
            let type = (o["t"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines).uppercased()
            let ts = (o["ts"] as? NSNumber)?.int64Value ?? -1
            let del = max(0, (o["del"] as? NSNumber)?.int64Value ?? 0)
            guard !uuid.isEmpty,
                  validTypes.contains(type),
                  amt >= 1 && amt <= MoneyFormat.maxAmountCents,
                  ts > 0 || del > 0 else {
                continue
            }
            let rawUpd = max(0, (o["upd"] as? NSNumber)?.int64Value ?? 0)
            let upd = max(rawUpd, del)
            records.append(
                SyncTransactionRecord(
                    syncUuid: uuid,
                    amountCents: amt,
                    type: type,
                    categoryName: (o["cat"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines),
                    merchant: (o["m"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines),
                    paymentChannel: PaymentChannel.fromName(o["ch"] as? String ?? PaymentChannel.OTHER.rawValue).rawValue,
                    paymentMethod: (o["pm"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines),
                    note: (o["n"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines),
                    timestamp: max(0, ts),
                    captureSource: CaptureSource.fromName(o["src"] as? String ?? CaptureSource.MANUAL.rawValue).rawValue,
                    isPinned: (o["pin"] as? Bool) ?? false,
                    memberName: (o["mem"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines),
                    originDeviceId: (o["dev"] as? String ?? deviceId).trimmingCharacters(in: .whitespacesAndNewlines),
                    updatedAt: upd,
                    deletedAt: del
                )
            )
        }

        return DeviceSyncSnapshot(
            version: v,
            bookId: bookId,
            deviceId: deviceId,
            exportedAt: exportedAt,
            records: records
        )
    }

    /// Exact byte-compatible SHA-256 canonical payload digest matching Android Kotlin implementation.
    static func canonicalPayloadDigest(_ rec: SyncTransactionRecord) -> String {
        let canonical = [
            String(rec.amountCents),
            rec.type,
            rec.categoryName,
            rec.merchant,
            rec.paymentChannel,
            rec.paymentMethod,
            rec.note,
            String(rec.timestamp),
            rec.isPinned ? "true" : "false",
            rec.memberName
        ].joined(separator: "|")
        let digest = SHA256.hash(data: Data(canonical.utf8))
        return digest.map { String(format: "%02x", $0) }.joined()
    }

    static func compareSyncRecords(_ a: SyncTransactionRecord, _ b: SyncTransactionRecord) -> Int {
        let verA = max(a.updatedAt, a.deletedAt)
        let verB = max(b.updatedAt, b.deletedAt)
        if verA != verB { return verA < verB ? -1 : 1 }

        let delA = a.deletedAt > 0
        let delB = b.deletedAt > 0
        if delA != delB { return delA ? 1 : -1 }

        if a.originDeviceId != b.originDeviceId {
            return a.originDeviceId < b.originDeviceId ? -1 : 1
        }
        let digestA = canonicalPayloadDigest(a)
        let digestB = canonicalPayloadDigest(b)
        if digestA == digestB { return 0 }
        return digestA < digestB ? -1 : 1
    }

    static func shouldIncomingWin(local: BillTransaction, incoming: SyncTransactionRecord) -> Bool {
        guard let localRec = toSyncRecord(local) else { return true }
        return compareSyncRecords(incoming, localRec) > 0
    }

    static func computeAaSettlement(_ transactions: [BillTransaction]) -> AaSettlementSummary {
        let expenses = transactions.filter { $0.deletedAtMs == 0 && $0.type == TransactionType.EXPENSE.rawValue }
        guard !expenses.isEmpty else { return .empty }

        let grouped = Dictionary(grouping: expenses) { tx in
            let n = tx.memberName.trimmingCharacters(in: .whitespacesAndNewlines)
            return n.isEmpty ? "未署名成员" : n
        }
        let total = expenses.reduce(Int64(0)) { $0 + $1.amountCents }
        let memberCount = Int64(max(1, grouped.count))
        let avg = total / memberCount

        let members = grouped.map { name, rows -> MemberExpenseSummary in
            let paid = rows.reduce(Int64(0)) { $0 + $1.amountCents }
            return MemberExpenseSummary(
                memberName: name,
                expenseCents: paid,
                count: rows.count,
                shareDeltaCents: paid - avg
            )
        }.sorted { $0.expenseCents > $1.expenseCents }

        guard members.count >= 2 else {
            return AaSettlementSummary(
                totalExpenseCents: total,
                averagePerMemberCents: avg,
                members: members,
                transfers: []
            )
        }

        var creditors = members.filter { $0.shareDeltaCents > 0 }.map { ($0.memberName, $0.shareDeltaCents) }
        var debtors = members.filter { $0.shareDeltaCents < 0 }
            .map { ($0.memberName, -$0.shareDeltaCents) }
            .sorted { $0.1 > $1.1 }

        var transfers: [AaTransferSuggestion] = []
        var ci = 0
        var di = 0
        while ci < creditors.count && di < debtors.count {
            let (credName, credAmt) = creditors[ci]
            let (debtName, debtAmt) = debtors[di]
            let pay = min(credAmt, debtAmt)
            if pay >= 1 {
                transfers.append(AaTransferSuggestion(fromMember: debtName, toMember: credName, amountCents: pay))
            }
            let remCred = credAmt - pay
            let remDebt = debtAmt - pay
            creditors[ci] = (credName, remCred)
            debtors[di] = (debtName, remDebt)
            if remCred == 0 { ci += 1 }
            if remDebt == 0 { di += 1 }
        }

        return AaSettlementSummary(
            totalExpenseCents: total,
            averagePerMemberCents: avg,
            members: members,
            transfers: transfers
        )
    }
}
