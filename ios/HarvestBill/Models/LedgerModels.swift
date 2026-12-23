import Foundation
import SwiftData

enum TransactionType: String, CaseIterable, Codable, Identifiable {
    case EXPENSE
    case INCOME
    case TRANSFER

    var id: String { rawValue }

    var label: String {
        switch self {
        case .EXPENSE: return "支出"
        case .INCOME: return "收入"
        case .TRANSFER: return "其他"
        }
    }

    static func fromName(_ name: String) -> TransactionType {
        TransactionType(rawValue: name.trimmingCharacters(in: .whitespacesAndNewlines).uppercased()) ?? .EXPENSE
    }
}

enum BillTypeFilter: String, CaseIterable, Identifiable {
    case ALL
    case INCOME
    case EXPENSE
    case OTHER

    var id: String { rawValue }

    var label: String {
        switch self {
        case .ALL: return "全部"
        case .INCOME: return "收入"
        case .EXPENSE: return "支出"
        case .OTHER: return "其他"
        }
    }

    var txType: TransactionType? {
        switch self {
        case .ALL: return nil
        case .INCOME: return .INCOME
        case .EXPENSE: return .EXPENSE
        case .OTHER: return .TRANSFER
        }
    }
}

enum PaymentChannel: String, CaseIterable, Codable, Identifiable {
    case WECHAT
    case ALIPAY
    case QQ
    case JD
    case TAOBAO
    case MEITUAN
    case DOUYIN
    case PDD
    case UNIONPAY
    case BANK
    case MANUAL
    case OTHER

    var id: String { rawValue }

    var shortLabel: String {
        switch self {
        case .WECHAT: return "微信"
        case .ALIPAY: return "支付宝"
        case .QQ: return "QQ"
        case .JD: return "京东"
        case .TAOBAO: return "淘宝"
        case .MEITUAN: return "美团"
        case .DOUYIN: return "抖音"
        case .PDD: return "拼多多"
        case .UNIONPAY: return "云闪付"
        case .BANK: return "银行卡"
        case .MANUAL: return "手动"
        case .OTHER: return "其他"
        }
    }

    static func fromName(_ name: String) -> PaymentChannel {
        PaymentChannel(rawValue: name.trimmingCharacters(in: .whitespacesAndNewlines).uppercased()) ?? .OTHER
    }
}

enum CaptureSource: String, Codable {
    case MANUAL
    case ACCESSIBILITY
    case NOTIFICATION
    case OCR
    case VOICE
    case AI_CHAT
    case SCHEDULED

    static func fromName(_ name: String) -> CaptureSource {
        CaptureSource(rawValue: name.trimmingCharacters(in: .whitespacesAndNewlines).uppercased()) ?? .MANUAL
    }
}

enum MoneyFormat {
    static let maxAmountCents: Int64 = 99_999_999_999_999 // 999,999,999,999.99

    static func centsToYuanString(_ cents: Int64) -> String {
        let magnitude = cents.magnitude
        let yuan = magnitude / 100
        let fen = magnitude % 100
        let fraction = fen < 10 ? "0\(fen)" : "\(fen)"
        return "\(cents < 0 ? "-" : "")\(yuan).\(fraction)"
    }

    static func centsToDisplay(_ cents: Int64, type: TransactionType) -> String {
        let prefix: String
        switch type {
        case .EXPENSE: prefix = "-¥"
        case .INCOME: prefix = "+¥"
        case .TRANSFER: prefix = "¥"
        }
        return "\(prefix)\(centsToYuanString(cents))"
    }

    static func parseYuanToCents(_ raw: String) -> Int64? {
        var text = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if text.hasPrefix("¥") || text.hasPrefix("￥") {
            text.removeFirst()
            text = text.trimmingCharacters(in: .whitespacesAndNewlines)
        }
        let pattern = #"^(?:[0-9]+|[0-9]{1,3}(?:,[0-9]{3})+)(?:\.[0-9]+)?$"#
        guard text.range(of: pattern, options: .regularExpression) != nil else {
            return nil
        }
        let cleaned = text.replacingOccurrences(of: ",", with: "")
        guard let dec = Decimal(string: cleaned, locale: Locale(identifier: "en_US_POSIX")),
              dec > 0,
              dec < Decimal(maxAmountCents) / 100 + 1 else {
            return nil
        }
        var scaled = dec * 100
        var rounded = Decimal()
        NSDecimalRound(&rounded, &scaled, 0, .plain)
        guard rounded >= 1, rounded <= Decimal(maxAmountCents) else {
            return nil
        }
        return NSDecimalNumber(decimal: rounded).int64Value
    }
}

@Model
final class LedgerBook {
    @Attribute(.unique) var bookId: String
    var name: String
    var isShared: Bool
    var memberNickname: String
    var syncTransport: String // NONE | WEBDAV
    var webdavUrl: String
    var webdavUsername: String
    var lastSyncAtMs: Int64
    var lastSyncStatus: String
    var createdAtMs: Int64
    var updatedAtMs: Int64

    static let personalBookId = "personal"
    static let transportNone = "NONE"
    static let transportWebDav = "WEBDAV"

    init(
        bookId: String,
        name: String,
        isShared: Bool = false,
        memberNickname: String = "",
        syncTransport: String = LedgerBook.transportNone,
        webdavUrl: String = "",
        webdavUsername: String = "",
        lastSyncAtMs: Int64 = 0,
        lastSyncStatus: String = "",
        createdAtMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000),
        updatedAtMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) {
        self.bookId = bookId
        self.name = name
        self.isShared = isShared
        self.memberNickname = memberNickname
        self.syncTransport = syncTransport
        self.webdavUrl = webdavUrl
        self.webdavUsername = webdavUsername
        self.lastSyncAtMs = lastSyncAtMs
        self.lastSyncStatus = lastSyncStatus
        self.createdAtMs = createdAtMs
        self.updatedAtMs = updatedAtMs
    }

    static func personalDefault() -> LedgerBook {
        LedgerBook(bookId: personalBookId, name: "个人账本", isShared: false)
    }
}

@Model
final class BillTransaction {
    @Attribute(.unique) var storageKey: String
    var syncUuid: String
    var bookId: String
    var amountCents: Int64
    var type: String
    var categoryName: String
    var merchant: String
    var paymentChannel: String
    var paymentMethod: String
    var note: String
    var timestampMs: Int64
    var captureSource: String
    var isPinned: Bool
    var memberName: String
    var originDeviceId: String
    var updatedAtMs: Int64
    var deletedAtMs: Int64

    static func makeStorageKey(bookId: String, syncUuid: String) -> String {
        "\(bookId.utf8.count):\(bookId)\(syncUuid)"
    }

    init(
        syncUuid: String = UUID().uuidString.lowercased(),
        bookId: String = LedgerBook.personalBookId,
        amountCents: Int64,
        type: String,
        categoryName: String,
        merchant: String,
        paymentChannel: String = PaymentChannel.MANUAL.rawValue,
        paymentMethod: String = "",
        note: String = "",
        timestampMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000),
        captureSource: String = CaptureSource.MANUAL.rawValue,
        isPinned: Bool = false,
        memberName: String = "",
        originDeviceId: String = "",
        updatedAtMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000),
        deletedAtMs: Int64 = 0
    ) {
        self.storageKey = Self.makeStorageKey(bookId: bookId, syncUuid: syncUuid)
        self.syncUuid = syncUuid
        self.bookId = bookId
        self.amountCents = amountCents
        self.type = type
        self.categoryName = categoryName
        self.merchant = merchant
        self.paymentChannel = paymentChannel
        self.paymentMethod = paymentMethod
        self.note = note
        self.timestampMs = timestampMs
        self.captureSource = captureSource
        self.isPinned = isPinned
        self.memberName = memberName
        self.originDeviceId = originDeviceId
        self.updatedAtMs = updatedAtMs
        self.deletedAtMs = deletedAtMs
    }
}

struct CategoryPreset: Identifiable, Hashable {
    let id: String
    let name: String
    let type: TransactionType
    let symbolName: String
    let colorHex: UInt32

    static let defaults: [CategoryPreset] = [
        // 支出分类 (aligned with Android DefaultSeedData.kt)
        .init(id: "e1", name: "餐饮美食", type: .EXPENSE, symbolName: "fork.knife", colorHex: 0xEF6C00),
        .init(id: "e2", name: "饮品零食", type: .EXPENSE, symbolName: "cup.and.saucer.fill", colorHex: 0x8D6E63),
        .init(id: "e3", name: "交通出行", type: .EXPENSE, symbolName: "car.fill", colorHex: 0x1976D2),
        .init(id: "e4", name: "日用购物", type: .EXPENSE, symbolName: "bag.fill", colorHex: 0x00897B),
        .init(id: "e5", name: "服饰美妆", type: .EXPENSE, symbolName: "tshirt.fill", colorHex: 0xD81B60),
        .init(id: "e6", name: "居家水电", type: .EXPENSE, symbolName: "house.fill", colorHex: 0x5E35B1),
        .init(id: "e7", name: "通讯网络", type: .EXPENSE, symbolName: "wifi", colorHex: 0x0288D1),
        .init(id: "e8", name: "娱乐休闲", type: .EXPENSE, symbolName: "gamecontroller.fill", colorHex: 0x7B1FA2),
        .init(id: "e9", name: "医疗健康", type: .EXPENSE, symbolName: "cross.case.fill", colorHex: 0xE53935),
        .init(id: "e10", name: "教育学习", type: .EXPENSE, symbolName: "graduationcap.fill", colorHex: 0x3949AB),
        .init(id: "e11", name: "人情红包", type: .EXPENSE, symbolName: "gift.fill", colorHex: 0xF4511E),
        .init(id: "e99", name: "其他支出", type: .EXPENSE, symbolName: "ellipsis.circle.fill", colorHex: 0x546E7A),

        // 收入分类
        .init(id: "i1", name: "工资薪酬", type: .INCOME, symbolName: "banknote.fill", colorHex: 0x2E7D32),
        .init(id: "i2", name: "红包收款", type: .INCOME, symbolName: "envelope.fill", colorHex: 0xE53935),
        .init(id: "i3", name: "退款报销", type: .INCOME, symbolName: "arrow.uturn.left.circle.fill", colorHex: 0x00897B),
        .init(id: "i4", name: "理财收益", type: .INCOME, symbolName: "chart.line.uptrend.xyaxis", colorHex: 0xF9A825),
        .init(id: "i5", name: "兼职副业", type: .INCOME, symbolName: "briefcase.fill", colorHex: 0x1565C0),
        .init(id: "i99", name: "其他收入", type: .INCOME, symbolName: "ellipsis.circle.fill", colorHex: 0x546E7A),

        // 其他分类
        .init(id: "t1", name: "转账划转", type: .TRANSFER, symbolName: "arrow.left.arrow.right", colorHex: 0x455A64),
        .init(id: "t2", name: "还款借贷", type: .TRANSFER, symbolName: "creditcard.fill", colorHex: 0x5C6BC0),
        .init(id: "t99", name: "其他记录", type: .TRANSFER, symbolName: "ellipsis.circle.fill", colorHex: 0x78909C)
    ]

    static func find(name: String, type: TransactionType) -> CategoryPreset {
        defaults.first { $0.type == type && $0.name == name }
            ?? defaults.last { $0.type == type }
            ?? CategoryPreset(id: "custom", name: name, type: type, symbolName: "tag.fill", colorHex: 0x2563EB)
    }
}
