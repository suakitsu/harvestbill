import Foundation
import ImageIO
import UIKit
import Vision

struct ParsedOcrBill: Equatable {
    let amountCents: Int64
    let type: TransactionType
    let channel: PaymentChannel
    let merchant: String
    let categoryName: String
}

enum BillOcrParser {
    private static let paidAmountRegex = try! NSRegularExpression(
        pattern: #"(?:实付(?:金额)?|付款金额|实际支付|支付金额|交易金额)[:：\s]*[-+]?\s*[¥￥]?\s*(\d{1,3}(?:[,，]\d{3}){1,3}(?:\.\d{1,2})?|\d{1,12}(?:\.\d{1,2})?)(?![\d.,，])"#
    )
    private static let amountRegex = try! NSRegularExpression(
        pattern: #"(?:[-+]?\s*[¥￥]\s*)(\d{1,3}(?:[,，]\d{3}){1,3}(?:\.\d{1,2})?|\d{1,12}(?:\.\d{1,2})?)(?![\d.,，])"#
    )
    private static let fallbackAmountRegex = try! NSRegularExpression(
        pattern: #"(?<![\d.,，])[-+]\s*(\d{1,3}(?:[,，]\d{3}){1,3}\.\d{2}|\d{1,12}\.\d{2})(?![\d.,，])"#
    )

    private static func visionOrientation(_ orientation: UIImage.Orientation) -> CGImagePropertyOrientation {
        switch orientation {
        case .up: return .up
        case .down: return .down
        case .left: return .left
        case .right: return .right
        case .upMirrored: return .upMirrored
        case .downMirrored: return .downMirrored
        case .leftMirrored: return .leftMirrored
        case .rightMirrored: return .rightMirrored
        @unknown default: return .up
        }
    }

    static func recognizeLines(from image: UIImage) async throws -> [String] {
        guard let cgImage = image.cgImage else { return [] }
        let orientation = visionOrientation(image.imageOrientation)
        return try await withCheckedThrowingContinuation { continuation in
            let request = VNRecognizeTextRequest { req, err in
                if let err {
                    continuation.resume(throwing: err)
                    return
                }
                let observations = req.results as? [VNRecognizedTextObservation] ?? []
                let lines = observations.compactMap { $0.topCandidates(1).first?.string }
                continuation.resume(returning: lines)
            }
            request.recognitionLevel = .accurate
            request.recognitionLanguages = ["zh-Hans", "en-US"]
            request.usesLanguageCorrection = true

            let handler = VNImageRequestHandler(cgImage: cgImage, orientation: orientation, options: [:])
            DispatchQueue.global(qos: .userInitiated).async {
                do {
                    try handler.perform([request])
                } catch {
                    continuation.resume(throwing: error)
                }
            }
        }
    }

    static func parse(lines: [String]) -> ParsedOcrBill? {
        let joined = lines.joined(separator: "\n")
        guard !joined.isEmpty else { return nil }

        let failedTerms = [
            "支付失败", "付款失败", "交易失败", "订单已取消", "交易关闭",
            "支付已取消", "等待付款", "待付款", "购物车", "去结算", "确认订单", "猜你喜欢"
        ]
        if failedTerms.contains(where: { joined.contains($0) }) && !joined.contains("支付成功") && !joined.contains("付款成功") {
            return nil
        }

        let completedTerms = [
            "支付成功", "付款成功", "收款成功", "交易成功", "转账成功",
            "退款成功", "已到账", "已存入", "支付完成", "交易完成"
        ]
        guard completedTerms.contains(where: { joined.contains($0) }) else {
            return nil
        }

        guard let amountCents = extractAmountCents(from: joined), amountCents >= 1 else {
            return nil
        }

        let type: TransactionType = {
            if joined.contains("退款成功") || joined.contains("收款成功") || joined.contains("已存入") {
                return .INCOME
            }
            if joined.contains("转账") && !joined.contains("向商户") {
                return .TRANSFER
            }
            if joined.contains("支付成功") || joined.contains("付款成功") {
                return .EXPENSE
            }
            if joined.contains("收入") || joined.contains("资金已到账") {
                return .INCOME
            }
            return .EXPENSE
        }()

        let channel: PaymentChannel = {
            if joined.contains("微信") { return .WECHAT }
            if joined.contains("支付宝") || joined.contains("花呗") || joined.contains("余额宝") { return .ALIPAY }
            if joined.contains("美团") { return .MEITUAN }
            if joined.contains("京东") { return .JD }
            if joined.contains("淘宝") || joined.contains("天猫") { return .TAOBAO }
            if joined.contains("抖音") { return .DOUYIN }
            if joined.contains("拼多多") { return .PDD }
            if joined.contains("云闪付") { return .UNIONPAY }
            if joined.contains("银行") || joined.contains("尾号") { return .BANK }
            return .OTHER
        }()

        let merchant = extractMerchant(from: lines) ?? "识图账单"
        let category = guessCategory(merchant: merchant, fullText: joined, type: type)

        return ParsedOcrBill(
            amountCents: amountCents,
            type: type,
            channel: channel,
            merchant: merchant,
            categoryName: category
        )
    }

    private static func parseMatchedAmount(_ value: Substring) -> Int64? {
        let normalized = String(value)
            .replacingOccurrences(of: ",", with: "")
            .replacingOccurrences(of: "，", with: "")
        return MoneyFormat.parseYuanToCents(normalized)
    }

    private static func extractAmountCents(from text: String) -> Int64? {
        let range = NSRange(text.startIndex..<text.endIndex, in: text)
        for regex in [paidAmountRegex, amountRegex, fallbackAmountRegex] {
            guard let match = regex.firstMatch(in: text, options: [], range: range),
                  let r = Range(match.range(at: 1), in: text) else {
                continue
            }
            if let cents = parseMatchedAmount(text[r]) {
                return cents
            }
        }
        return nil
    }

    private static func extractMerchant(from lines: [String]) -> String? {
        let values = lines.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
        let prefixes = ["商户全称", "收款方", "商户名称", "商户"]

        for (index, line) in values.enumerated() {
            guard let prefix = prefixes.first(where: { line.hasPrefix($0) }) else { continue }
            let value = String(line.dropFirst(prefix.count))
                .trimmingCharacters(in: CharacterSet(charactersIn: ":： "))
            if !value.isEmpty { return value }
            if index + 1 < values.count {
                let next = values[index + 1]
                if !next.isEmpty, !next.contains("¥"), !next.contains("￥") {
                    return next
                }
            }
        }

        let ignored = [
            "支付成功", "付款成功", "收款成功", "交易成功", "微信支付", "支付宝",
            "完成", "确定", "知道了", "商家小票", "账单详情", "查看详情",
            "立即查看", "收款方", "商户全称", "付款金额", "实付金额"
        ]
        return values.first { line in
            guard (2...26).contains(line.count),
                  !line.contains("¥"),
                  !line.contains("￥"),
                  !ignored.contains(where: { line.contains($0) }) else {
                return false
            }
            return line.range(of: #"^(?:\d{2,4}[-/:]|[\d.,\s+-]+$)"#, options: .regularExpression) == nil
        }
    }

    private static func guessCategory(merchant: String, fullText: String, type: TransactionType) -> String {
        if type == .INCOME {
            if fullText.contains("退款") { return "退款报销" }
            if fullText.contains("红包") { return "红包收款" }
            if fullText.contains("工资") { return "工资薪酬" }
            return "其他收入"
        }
        if type == .TRANSFER { return "转账划转" }
        let sample = "\(merchant) \(fullText)"
        let rules: [(String, [String])] = [
            ("饮品零食", ["瑞幸", "星巴克", "喜茶", "奈雪", "霸王茶姬", "蜜雪", "茶百道", "咖啡", "奶茶"]),
            ("餐饮美食", ["美团外卖", "饿了么", "肯德基", "麦当劳", "海底捞", "餐厅", "饭店", "拉面", "火锅", "烧烤"]),
            ("交通出行", ["滴滴", "高德打车", "地铁", "公交", "12306", "停车", "加油", "中石化", "中石油"]),
            ("日用购物", ["淘宝", "天猫", "京东", "拼多多", "超市", "全家", "罗森", "盒马", "山姆"]),
            ("居家水电", ["电费", "水费", "燃气", "物业", "房租"]),
            ("通讯网络", ["话费", "中国移动", "中国联通", "中国电信", "宽带", "iCloud"])
        ]
        for (cat, kws) in rules {
            if kws.contains(where: { sample.localizedCaseInsensitiveContains($0) }) {
                return cat
            }
        }
        return "其他支出"
    }
}
