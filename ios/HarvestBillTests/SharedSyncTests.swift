import XCTest
@testable import HarvestBill

final class SharedSyncTests: XCTestCase {

    func testCryptoGzipRoundTripAndTamperDetection() throws {
        let key = SharedSyncCrypto.generateRoomKey()
        XCTAssertTrue(SharedSyncCrypto.isValidRoomKey(key))
        XCTAssertFalse(SharedSyncCrypto.isValidRoomKey("invalid-key"))

        let payload = #"{"v":1,"bookId":"bk_cross","records":[{"merchant":"瑞幸咖啡","amount":1850}]}"#
        let encrypted = try SharedSyncCrypto.encryptCompressed(payload, roomKeyBase64: key)
        XCTAssertTrue(encrypted.hasPrefix("HBENC1:"))
        XCTAssertFalse(encrypted.contains("瑞幸咖啡"))

        let decrypted = try SharedSyncCrypto.decryptCompressed(encrypted, roomKeyBase64: key)
        XCTAssertEqual(decrypted, payload)

        // Fresh nonce yields distinct ciphertext
        let encrypted2 = try SharedSyncCrypto.encryptCompressed(payload, roomKeyBase64: key)
        XCTAssertNotEqual(encrypted, encrypted2)

        // Wrong key fails authentication
        let wrongKey = SharedSyncCrypto.generateRoomKey()
        XCTAssertThrowsError(try SharedSyncCrypto.decryptCompressed(encrypted, roomKeyBase64: wrongKey))

        // Tampered envelope fails authentication
        let tampered = String(encrypted.dropLast(2)) + (encrypted.hasSuffix("AA") ? "BB" : "AA")
        XCTAssertThrowsError(try SharedSyncCrypto.decryptCompressed(tampered, roomKeyBase64: key))
    }

    func testInviteCodecRoundTripAndValidation() throws {
        let key = SharedSyncCrypto.generateRoomKey()
        let invite = SharedBookInvite(
            bookId: "bk_couple_01",
            bookName: "情侣日常",
            transport: LedgerBook.transportWebDav,
            webdavUrl: WebDavSyncTransport.jianguoyunBaseUrl,
            webdavUsername: "alice@example.com",
            webdavPassword: "app-secret-password",
            roomKey: key
        )
        let msg = try SharedInviteCodec.formatShareMessage(invite)
        let decoded = try SharedInviteCodec.decode("快加入吧~\n\(msg)\n记得改昵称")
        XCTAssertEqual(decoded, invite)

        // Reject HTTP cleartext URL
        let insecure = SharedBookInvite(
            bookId: "bk_insecure", bookName: "测试", transport: "WEBDAV",
            webdavUrl: "http://example.com/dav/", webdavUsername: "u", webdavPassword: "p", roomKey: key
        )
        let badCode = try SharedInviteCodec.encode(insecure)
        XCTAssertThrowsError(try SharedInviteCodec.decode(badCode))
    }

    func testMergeEngineTotalOrderAndFutureTimestampSafety() throws {
        let futureTs: Int64 = 2_050_000_000_000
        let todayTs: Int64 = 1_765_000_000_000
        let rec = SyncTransactionRecord(
            syncUuid: "u-1", amountCents: 4250, type: TransactionType.EXPENSE.rawValue,
            categoryName: "餐饮美食", merchant: "海底捞", paymentChannel: PaymentChannel.WECHAT.rawValue,
            paymentMethod: "", note: "聚餐", timestamp: futureTs,
            captureSource: CaptureSource.MANUAL.rawValue, isPinned: false,
            memberName: "Alice", originDeviceId: "dev_a", updatedAt: todayTs, deletedAt: 0
        )
        let json = try SharedBookMergeEngine.serializeSnapshot(
            bookId: "bk_01", deviceId: "dev_a", exportedAt: todayTs, records: [rec]
        )
        let snap = try SharedBookMergeEngine.parseSnapshot(json, expectedBookId: "bk_01")
        XCTAssertEqual(snap.records.count, 1)
        XCTAssertEqual(snap.records[0].merchant, "海底捞")

        // Delete with newer updatedAt MUST beat active bill even when active bill has a future business timestamp
        let incomingDelete = SyncTransactionRecord(
            syncUuid: "u-1", amountCents: 4250, type: TransactionType.EXPENSE.rawValue,
            categoryName: "餐饮美食", merchant: "海底捞", paymentChannel: PaymentChannel.WECHAT.rawValue,
            paymentMethod: "", note: "聚餐", timestamp: todayTs,
            captureSource: CaptureSource.MANUAL.rawValue, isPinned: false,
            memberName: "Alice", originDeviceId: "dev_b", updatedAt: todayTs + 5000, deletedAt: todayTs + 5000
        )
        XCTAssertGreaterThan(SharedBookMergeEngine.compareSyncRecords(incomingDelete, rec), 0)

        // Same version, same device, different amount -> deterministic anti-symmetric SHA-256 tie-breaker
        let r1 = SyncTransactionRecord(
            syncUuid: "u-2", amountCents: 1000, type: "EXPENSE", categoryName: "餐饮美食",
            merchant: "咖啡", paymentChannel: "WECHAT", paymentMethod: "", note: "",
            timestamp: todayTs, captureSource: "MANUAL", isPinned: false,
            memberName: "Alice", originDeviceId: "dev_x", updatedAt: todayTs, deletedAt: 0
        )
        let r2 = SyncTransactionRecord(
            syncUuid: "u-2", amountCents: 2000, type: "EXPENSE", categoryName: "餐饮美食",
            merchant: "咖啡", paymentChannel: "WECHAT", paymentMethod: "", note: "",
            timestamp: todayTs, captureSource: "MANUAL", isPinned: false,
            memberName: "Alice", originDeviceId: "dev_x", updatedAt: todayTs, deletedAt: 0
        )
        let c12 = SharedBookMergeEngine.compareSyncRecords(r1, r2)
        let c21 = SharedBookMergeEngine.compareSyncRecords(r2, r1)
        XCTAssertNotEqual(c12, 0)
        XCTAssertEqual(-c12, c21)
    }

    func testAaSettlementAndPropfindParser() {
        let txs = [
            BillTransaction(bookId: "bk", amountCents: 10000, type: "EXPENSE", categoryName: "餐饮美食", merchant: "午饭", memberName: "Alice"),
            BillTransaction(bookId: "bk", amountCents: 4000, type: "EXPENSE", categoryName: "饮品零食", merchant: "咖啡", memberName: "Bob")
        ]
        let summary = SharedBookMergeEngine.computeAaSettlement(txs)
        XCTAssertEqual(summary.totalExpenseCents, 14000)
        XCTAssertEqual(summary.averagePerMemberCents, 7000)
        XCTAssertEqual(summary.transfers.count, 1)
        XCTAssertEqual(summary.transfers[0].fromMember, "Bob")
        XCTAssertEqual(summary.transfers[0].toMember, "Alice")
        XCTAssertEqual(summary.transfers[0].amountCents, 3000)

        let xml = """
        <?xml version="1.0" encoding="UTF-8"?>
        <d:multistatus xmlns:d="DAV:" xmlns:s="http://ns.jianguoyun.com">
          <d:response><d:href>/dav/HarvestBill_Shared/bk_01</d:href></d:response>
          <d:response><d:href>/dav/HarvestBill_Shared/bk_01/device_ios_1234abcd.hbenc</d:href></d:response>
          <d:response><d:href>/dav/HarvestBill_Shared/bk_01/device_dev_636b182d5ec0.hbenc</d:href></d:response>
          <d:response><d:href>/dav/HarvestBill_Shared/bk_01/..%2Fevil.hbenc</d:href></d:response>
        </d:multistatus>
        """
        let files = WebDavSyncTransport.extractDeviceFileNames(from: xml)
        XCTAssertEqual(files, ["device_ios_1234abcd.hbenc", "device_dev_636b182d5ec0.hbenc"])
    }

    func testOcrParserExtractsWeChatExpense() {
        let lines = ["支付成功", "瑞幸咖啡", "-¥18.50", "微信支付"]
        let parsed = BillOcrParser.parse(lines: lines)
        XCTAssertNotNil(parsed)
        XCTAssertEqual(parsed?.amountCents, 1850)
        XCTAssertEqual(parsed?.type, .EXPENSE)
        XCTAssertEqual(parsed?.channel, .WECHAT)
        XCTAssertEqual(parsed?.categoryName, "饮品零食")

        // Thousand separator & paid-amount priority over original price & merchant label
        let complex = ["微信支付", "支付成功", "商品原价 ¥30.00", "实付金额 ¥1,234.56", "商家已到账", "收款方：瑞幸咖啡"]
        let parsedComplex = BillOcrParser.parse(lines: complex)
        XCTAssertEqual(parsedComplex?.amountCents, 123456)
        XCTAssertEqual(parsedComplex?.type, .EXPENSE)
        XCTAssertEqual(parsedComplex?.merchant, "瑞幸咖啡")

        // Non-payment / failed screens must be rejected
        XCTAssertNil(BillOcrParser.parse(lines: ["支付失败", "¥88.00"]))
        XCTAssertNil(BillOcrParser.parse(lines: ["商品详情", "限时特价 ¥99.00"]))

        // Strict money parser rejects malformed prefixes & Int64.min does not crash
        XCTAssertNil(MoneyFormat.parseYuanToCents("12abc"))
        XCTAssertNil(MoneyFormat.parseYuanToCents("1.2.3"))
        XCTAssertEqual(MoneyFormat.parseYuanToCents("1,234.56"), 123456)
        XCTAssertTrue(MoneyFormat.centsToYuanString(Int64.min).hasPrefix("-"))
    }
}
