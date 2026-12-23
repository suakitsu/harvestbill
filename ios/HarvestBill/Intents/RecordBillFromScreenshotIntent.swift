import AppIntents
import Foundation
import SwiftData
import UIKit

/// Enables iOS Shortcuts / Back-Tap / Action Button automation:
///   Trigger (Close WeChat/Alipay or Double-Tap Back) -> Take Screenshot -> Record Bill From Screenshot
struct RecordBillFromScreenshotIntent: AppIntent {
    static var title: LocalizedStringResource = "识别账单截图并记账"
    static var description = IntentDescription("使用 Apple Vision 纯本地离线中文 OCR 解析支付截图，并自动记入丰收账本。")
    static var openAppWhenRun: Bool = false

    @Parameter(title: "账单截图")
    var screenshot: IntentFile

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        guard let image = UIImage(data: screenshot.data) else {
            return .result(dialog: "无法读取截图内容，请重试。")
        }
        let lines = try await BillOcrParser.recognizeLines(from: image)
        guard let parsed = BillOcrParser.parse(lines: lines) else {
            return .result(dialog: "未在截图中识别到有效的支付金额。")
        }

        let container = try ModelContainer(for: LedgerBook.self, BillTransaction.self)
        let context = container.mainContext
        let deviceId = KeychainStore.getOrCreateDeviceId()

        let tx = BillTransaction(
            bookId: LedgerBook.personalBookId,
            amountCents: parsed.amountCents,
            type: parsed.type.rawValue,
            categoryName: parsed.categoryName,
            merchant: parsed.merchant,
            paymentChannel: parsed.channel.rawValue,
            note: "快捷指令识图记账",
            captureSource: CaptureSource.OCR.rawValue,
            originDeviceId: deviceId
        )
        context.insert(tx)
        try context.save()

        let amountText = MoneyFormat.centsToDisplay(parsed.amountCents, type: parsed.type)
        return .result(dialog: "已记账：\(parsed.merchant)（\(parsed.categoryName)）\(amountText)")
    }
}

struct HarvestBillShortcuts: AppShortcutsProvider {
    static var appShortcuts: [AppShortcut] {
        AppShortcut(
            intent: RecordBillFromScreenshotIntent(),
            phrases: [
                "用\(.applicationName)识图记账",
                "在\(.applicationName)记录截图账单"
            ],
            shortTitle: "识图记账",
            systemImageName: "doc.viewfinder"
        )
    }
}
