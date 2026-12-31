package com.pocket.autoledger.sync

import com.pocket.autoledger.data.db.LedgerBookEntity
import com.pocket.autoledger.data.db.TransactionEntity
import com.pocket.autoledger.data.model.CaptureSource
import com.pocket.autoledger.data.model.PaymentChannel
import com.pocket.autoledger.data.model.TransactionType
import kotlinx.coroutines.test.runTest
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedBookSyncTest {
    @Test
    fun mergeShardsKeepsOnlyLatestRecordAcrossDuplicateDeviceHistories() {
        val original = SyncTransactionRecord(
            "a", 100L, "EXPENSE", "餐饮", "早餐", "WECHAT", "", "", 10L,
            "MANUAL", false, "Alice", "dev_a", 10L, 0L
        )
        val edited = original.copy(updatedAt = 11L, amountCents = 200L)
        val deleted = original.copy(updatedAt = 11L, deletedAt = 11L)
        val other = original.copy(syncUuid = "b")
        val winners = linkedMapOf<String, SyncTransactionRecord>()
        repeat(50) {
            SharedBookMergeEngine.mergeShard(winners, listOf(original, other, edited, deleted))
        }
        assertEquals(mapOf("a" to deleted, "b" to other), winners)
    }


    @Test
    fun crypto_roundTrip_andTamperDetection() {
        val key = SharedSyncCrypto.generateRoomKey()
        assertTrue(SharedSyncCrypto.isValidRoomKey(key))

        val payload = """{"v":1,"bookId":"bk_demo","records":[{"merchant":"瑞幸咖啡","amount":1850}]}"""
        val encrypted = SharedSyncCrypto.encryptCompressed(payload, key)
        assertTrue(encrypted.startsWith("HBENC1:"))
        assertFalse(encrypted.contains("瑞幸咖啡"))

        val decrypted = SharedSyncCrypto.decryptCompressed(encrypted, key)
        assertEquals(payload, decrypted)

        // Fresh IV produces different ciphertext for identical plaintext
        val encrypted2 = SharedSyncCrypto.encryptCompressed(payload, key)
        assertNotEquals(encrypted, encrypted2)

        // Wrong room key must fail AES-GCM authentication
        val wrongKey = SharedSyncCrypto.generateRoomKey()
        val wrongResult = runCatching { SharedSyncCrypto.decryptCompressed(encrypted, wrongKey) }
        assertTrue(wrongResult.isFailure)

        // Tampered ciphertext must fail AES-GCM authentication
        val tampered = encrypted.dropLast(2) + if (encrypted.endsWith("AA")) "BB" else "AA"
        val tamperResult = runCatching { SharedSyncCrypto.decryptCompressed(tampered, key) }
        assertTrue(tamperResult.isFailure)

        assertFalse(SharedSyncCrypto.isValidRoomKey("not-a-valid-32-byte-key"))
    }

    @Test
    fun inviteCodec_encodeDecode_andExtractFromWechatMessage() {
        val key = SharedSyncCrypto.generateRoomKey()
        val invite = SharedBookInvite(
            bookId = "bk_couple_01",
            bookName = "情侣日常",
            transport = LedgerBookEntity.TRANSPORT_WEBDAV,
            webdavUrl = WebDavSyncTransport.JIANGUOYUN_BASE_URL,
            webdavUsername = "alice@example.com",
            webdavPassword = "app-secret-password",
            roomKey = key
        )

        val shareMsg = SharedInviteCodec.formatShareMessage(invite)
        assertTrue(shareMsg.contains("harvestbill-share://v1/"))

        val noisyWechatText = "亲爱的快点加入一起记账呀~\n$shareMsg\n记得把昵称填上哦"
        val decoded = SharedInviteCodec.decode(noisyWechatText)
        assertEquals(invite, decoded)
    }

    @Test
    fun inviteCodec_rejectsCleartextHttpAndPersonalBookId() {
        val key = SharedSyncCrypto.generateRoomKey()
        val httpInvite = SharedBookInvite(
            bookId = "bk_test01",
            bookName = "测试",
            transport = "WEBDAV",
            webdavUrl = "http://insecure.example.com/dav/",
            webdavUsername = "u",
            webdavPassword = "p",
            roomKey = key
        )
        val httpCode = SharedInviteCodec.encode(httpInvite)
        assertTrue(runCatching { SharedInviteCodec.decode(httpCode) }.isFailure)

        val personalInvite = httpInvite.copy(
            bookId = LedgerBookEntity.PERSONAL_BOOK_ID,
            webdavUrl = "https://dav.jianguoyun.com/dav/"
        )
        val personalCode = SharedInviteCodec.encode(personalInvite)
        assertTrue(runCatching { SharedInviteCodec.decode(personalCode) }.isFailure)
    }

    @Test
    fun mergeEngine_snapshotSerializeParse_andDeterministicLwwConflict() {
        val rec1 = SyncTransactionRecord(
            syncUuid = "uuid-001",
            amountCents = 4250L,
            type = TransactionType.EXPENSE.name,
            categoryName = "餐饮",
            merchant = "海底捞",
            paymentChannel = PaymentChannel.WECHAT.name,
            paymentMethod = "零钱通",
            note = "聚餐",
            timestamp = 1730000000000L,
            captureSource = CaptureSource.MANUAL.name,
            isPinned = false,
            memberName = "小王",
            originDeviceId = "dev_a",
            updatedAt = 1730000001000L,
            deletedAt = 0L
        )
        val json = SharedBookMergeEngine.serializeSnapshot(
            bookId = "bk_couple_01",
            deviceId = "dev_a",
            exportedAt = 1730000002000L,
            records = listOf(rec1)
        )
        val parsed = SharedBookMergeEngine.parseSnapshot(json, expectedBookId = "bk_couple_01")
        assertEquals("bk_couple_01", parsed.bookId)
        assertEquals("dev_a", parsed.deviceId)
        assertEquals(1, parsed.records.size)
        assertEquals("海底捞", parsed.records[0].merchant)
        assertEquals(4250L, parsed.records[0].amountCents)
        assertEquals("小王", parsed.records[0].memberName)

        // Newer updatedAt wins
        val local = TransactionEntity(
            id = 1L,
            amountCents = 4250L,
            type = TransactionType.EXPENSE.name,
            categoryId = 1L,
            categoryName = "餐饮",
            merchant = "海底捞",
            paymentChannel = PaymentChannel.WECHAT.name,
            timestamp = 1730000000000L,
            captureSource = CaptureSource.MANUAL.name,
            bookId = "bk_couple_01",
            syncUuid = "uuid-001",
            memberName = "小王",
            originDeviceId = "dev_a",
            updatedAt = 1730000001000L,
            deletedAt = 0L
        )
        assertTrue(SharedBookMergeEngine.shouldIncomingWin(local, rec1.copy(updatedAt = 1730000005000L)))
        assertFalse(SharedBookMergeEngine.shouldIncomingWin(local, rec1.copy(updatedAt = 1730000000500L)))

        // Same timestamp: tombstone beats active edit
        val incomingDeleteSameTs = rec1.copy(updatedAt = 1730000001000L, deletedAt = 1730000001000L)
        assertTrue(SharedBookMergeEngine.shouldIncomingWin(local, incomingDeleteSameTs))

        // Same timestamp & both active: higher originDeviceId wins deterministically
        assertTrue(SharedBookMergeEngine.shouldIncomingWin(local, rec1.copy(originDeviceId = "dev_b")))
        assertFalse(SharedBookMergeEngine.shouldIncomingWin(local.copy(originDeviceId = "dev_b"), rec1.copy(originDeviceId = "dev_a")))
    }

    @Test
    fun aaSettlement_twoAndThreeMembers_computesMinimalTransfers() {
        fun expense(member: String, cents: Long) = TransactionEntity(
            amountCents = cents,
            type = TransactionType.EXPENSE.name,
            categoryId = 1L,
            categoryName = "餐饮",
            merchant = "消费",
            paymentChannel = PaymentChannel.WECHAT.name,
            captureSource = CaptureSource.MANUAL.name,
            bookId = "bk_aa",
            memberName = member
        )

        // 2-person case: Alice paid 300, Bob paid 100 -> avg 200, Bob pays Alice 100
        val twoRes = SharedBookMergeEngine.computeAaSettlement(
            listOf(expense("小美", 30000L), expense("小王", 10000L))
        )
        assertEquals(40000L, twoRes.totalExpenseCents)
        assertEquals(20000L, twoRes.averagePerMemberCents)
        assertEquals(1, twoRes.transfers.size)
        assertEquals("小王", twoRes.transfers[0].fromMember)
        assertEquals("小美", twoRes.transfers[0].toMember)
        assertEquals(10000L, twoRes.transfers[0].amountCents)

        // 3-person case: A=600, B=300, C=0 -> avg=300, only C -> A 300 (1 transfer!)
        val threeRes = SharedBookMergeEngine.computeAaSettlement(
            listOf(expense("A", 60000L), expense("B", 30000L), expense("C", 0L))
        )
        assertEquals(90000L, threeRes.totalExpenseCents)
        assertEquals(30000L, threeRes.averagePerMemberCents)
        assertEquals(1, threeRes.transfers.size)
        assertEquals("C", threeRes.transfers[0].fromMember)
        assertEquals("A", threeRes.transfers[0].toMember)
        assertEquals(30000L, threeRes.transfers[0].amountCents)
    }

    @Test
    fun webDavPropfindParser_extractsOnlyValidDeviceEnvelopeFiles() {
        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <d:multistatus xmlns:d="DAV:">
              <d:response><d:href>/dav/HarvestBill_Shared/bk_01/</d:href></d:response>
              <d:response><d:href>/dav/HarvestBill_Shared/bk_01/device_abc12345.hbenc</d:href></d:response>
              <d:response><D:href>/dav/HarvestBill_Shared/bk_01/device_xyz98765.hbenc</D:href></d:response>
              <d:response><href>/dav/HarvestBill_Shared/bk_01/readme.txt</href></d:response>
              <d:response><d:href>/dav/HarvestBill_Shared/bk_01/..%2Fevil.hbenc</d:href></d:response>
            </d:multistatus>
        """.trimIndent()

        val files = WebDavSyncTransport.extractDeviceFileNamesFromPropfindXml(xml)
        assertEquals(listOf("device_abc12345.hbenc", "device_xyz98765.hbenc"), files)

        // Normalize URL enforces HTTPS
        assertEquals(
            "https://dav.jianguoyun.com/dav/",
            WebDavSyncTransport.normalizeBaseUrl("https://dav.jianguoyun.com/dav")
        )
        assertTrue(runCatching { WebDavSyncTransport.normalizeBaseUrl("http://dav.example.com/dav") }.isFailure)

        // Same-origin check prevents cross-host credential reuse
        assertTrue(WebDavSyncTransport.isSameOrigin("https://dav.jianguoyun.com/dav/", "https://dav.jianguoyun.com/dav/sub/"))
        assertFalse(WebDavSyncTransport.isSameOrigin("https://dav.jianguoyun.com/dav/", "https://evil.example.com/dav/"))
        assertFalse(WebDavSyncTransport.isSameOrigin("https://dav.jianguoyun.com:443/dav/", "https://dav.jianguoyun.com:8443/dav/"))
    }

    @Test
    fun mergeEngine_futureBusinessTimestampDoesNotSuppressDeletion_andTotalOrderConverges() {
        val futureTs = 2_050_000_000_000L // year 2034
        val todayTs = 1_765_000_000_000L

        val localFutureBill = TransactionEntity(
            id = 7L,
            amountCents = 8800L,
            type = TransactionType.EXPENSE.name,
            categoryId = 1L,
            categoryName = "餐饮",
            merchant = "未来日期账单",
            paymentChannel = PaymentChannel.WECHAT.name,
            timestamp = futureTs,
            captureSource = CaptureSource.MANUAL.name,
            bookId = "bk_01",
            syncUuid = "uuid-future",
            memberName = "小王",
            originDeviceId = "dev_a",
            updatedAt = todayTs,
            deletedAt = 0L
        )
        val incomingDelete = SyncTransactionRecord(
            syncUuid = "uuid-future",
            amountCents = 8800L,
            type = TransactionType.EXPENSE.name,
            categoryName = "餐饮",
            merchant = "未来日期账单",
            paymentChannel = PaymentChannel.WECHAT.name,
            paymentMethod = "",
            note = "",
            timestamp = todayTs,
            captureSource = CaptureSource.MANUAL.name,
            isPinned = false,
            memberName = "小王",
            originDeviceId = "dev_b",
            updatedAt = todayTs + 5_000L,
            deletedAt = todayTs + 5_000L
        )
        // Must win even though local business timestamp is years in the future!
        assertTrue(SharedBookMergeEngine.shouldIncomingWin(localFutureBill, incomingDelete))

        // Identical updatedAt, deletedAt, and originDeviceId with different amount must still form strict total order
        val r1 = incomingDelete.copy(amountCents = 1000L, deletedAt = 0L, updatedAt = todayTs, originDeviceId = "dev_x")
        val r2 = incomingDelete.copy(amountCents = 2000L, deletedAt = 0L, updatedAt = todayTs, originDeviceId = "dev_x")
        val cmp12 = SharedBookMergeEngine.compareSyncRecords(r1, r2)
        val cmp21 = SharedBookMergeEngine.compareSyncRecords(r2, r1)
        assertNotEquals(0, cmp12)
        assertEquals(-cmp12, cmp21)
    }

    @Test
    fun webDavTransport_simulatedJianguoyunEndToEnd_twoDevicesAndErrorCodes() = runTest {
        val expectedAuth = Credentials.basic("alice@example.com", "jg-app-pass-16ch", Charsets.UTF_8)
        val dirs = linkedSetOf("/dav/")
        val files = linkedMapOf<String, String>()
        var requestCount = 0

        val fakeJianguoyunClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                requestCount++
                val req = chain.request()
                val path = req.url.encodedPath
                val auth = req.header("Authorization")

                fun respond(code: Int, body: String = "", contentType: String = "text/plain; charset=utf-8") =
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(code)
                        .message(if (code == 207) "Multi-Status" else "Status $code")
                        .body(body.toResponseBody(contentType.toMediaType()))
                        .build()

                if (auth != expectedAuth) {
                    return@addInterceptor respond(401, "Unauthorized")
                }

                when (req.method) {
                    "PROPFIND" -> {
                        val normalizedDir = if (path.endsWith("/")) path else "$path/"
                        if (normalizedDir !in dirs) {
                            return@addInterceptor respond(404, "Not Found")
                        }
                        val depth = req.header("Depth") ?: "0"
                        val entries = mutableListOf(normalizedDir)
                        if (depth == "1") {
                            files.keys
                                .filter { it.startsWith(normalizedDir) && !it.removePrefix(normalizedDir).contains("/") }
                                .forEach { entries += it }
                        }
                        val xml = buildString {
                            append("""<?xml version="1.0" encoding="utf-8"?><d:multistatus xmlns:d="DAV:">""")
                            entries.forEach { href ->
                                append("<d:response><d:href>$href</d:href></d:response>")
                            }
                            append("</d:multistatus>")
                        }
                        respond(207, xml, "application/xml; charset=utf-8")
                    }
                    "MKCOL" -> {
                        val normalizedDir = if (path.endsWith("/")) path else "$path/"
                        val parent = normalizedDir.trimEnd('/').substringBeforeLast('/') + "/"
                        when {
                            normalizedDir in dirs -> respond(405, "Method Not Allowed") // Jianguoyun exact behavior!
                            normalizedDir in files.keys.map { "$it/" } -> respond(405, "File exists")
                            parent !in dirs -> respond(409, "Conflict: parent missing")
                            else -> {
                                dirs += normalizedDir
                                respond(201, "")
                            }
                        }
                    }
                    "PUT" -> {
                        val parent = path.substringBeforeLast('/') + "/"
                        if (parent !in dirs) return@addInterceptor respond(409, "Parent dir missing")
                        val buf = Buffer()
                        req.body?.writeTo(buf)
                        val existed = path in files
                        files[path] = buf.readUtf8()
                        respond(if (existed) 204 else 201, "")
                    }
                    "GET" -> {
                        val data = files[path] ?: return@addInterceptor respond(404, "Not Found")
                        respond(200, data, "text/plain; charset=utf-8")
                    }
                    else -> respond(405, "Unsupported")
                }
            }
            .build()

        val transport = WebDavSyncTransport(fakeJianguoyunClient)
        val goodCfg = WebDavConfig(WebDavSyncTransport.JIANGUOYUN_BASE_URL, "alice@example.com", "jg-app-pass-16ch")
        val badCfg = goodCfg.copy(password = "wrong-login-password")

        // 1. Bad password yields friendly 401 message mentioning app password
        val badRes = transport.testConnection(badCfg)
        assertTrue(badRes.isFailure)
        assertTrue(badRes.exceptionOrNull()?.message?.contains("应用密码") == true)

        // 2. Good password succeeds
        val okRes = transport.testConnection(goodCfg)
        assertTrue(okRes.isSuccess)

        // 3. ensureBookDirectory creates root + book folder (201) and is idempotent when Jianguoyun returns 405
        val bookId = "bk_test_jgy_01"
        transport.ensureBookDirectory(goodCfg, bookId)
        assertTrue("/dav/HarvestBill_Shared/" in dirs)
        assertTrue("/dav/HarvestBill_Shared/$bookId/" in dirs)
        transport.ensureBookDirectory(goodCfg, bookId) // handles 405 + PROPFIND Depth:0 verification!

        // 4. Two devices encrypt, upload, list, download, decrypt, and merge cleanly
        val roomKey = SharedSyncCrypto.generateRoomKey()
        val devARec = SyncTransactionRecord(
            syncUuid = "u-a1", amountCents = 3500L, type = TransactionType.EXPENSE.name,
            categoryName = "餐饮", merchant = "拉面", paymentChannel = PaymentChannel.WECHAT.name,
            paymentMethod = "", note = "午餐", timestamp = 1765000000000L,
            captureSource = CaptureSource.MANUAL.name, isPinned = false,
            memberName = "小王", originDeviceId = "dev_a111", updatedAt = 1765000001000L, deletedAt = 0L
        )
        val devBRec = SyncTransactionRecord(
            syncUuid = "u-b1", amountCents = 1500L, type = TransactionType.EXPENSE.name,
            categoryName = "饮品", merchant = "瑞幸咖啡", paymentChannel = PaymentChannel.ALIPAY.name,
            paymentMethod = "", note = "", timestamp = 1765000002000L,
            captureSource = CaptureSource.MANUAL.name, isPinned = true,
            memberName = "小美", originDeviceId = "dev_b222", updatedAt = 1765000003000L, deletedAt = 0L
        )
        val encA = SharedSyncCrypto.encryptCompressed(
            SharedBookMergeEngine.serializeSnapshot(bookId, "dev_a111", 1765000001000L, listOf(devARec)), roomKey
        )
        val encB = SharedSyncCrypto.encryptCompressed(
            SharedBookMergeEngine.serializeSnapshot(bookId, "dev_b222", 1765000003000L, listOf(devBRec)), roomKey
        )
        transport.uploadFile(goodCfg, bookId, "device_dev_a111.hbenc", encA)
        transport.uploadFile(goodCfg, bookId, "device_dev_b222.hbenc", encB)

        val listed = transport.listPeerFiles(goodCfg, bookId)
        assertEquals(listOf("device_dev_a111.hbenc", "device_dev_b222.hbenc"), listed)

        val downloadedB = transport.downloadFile(goodCfg, bookId, "device_dev_b222.hbenc")
        assertTrue(downloadedB != null && !downloadedB.contains("瑞幸咖啡"))
        val snapB = SharedBookMergeEngine.parseSnapshot(SharedSyncCrypto.decryptCompressed(downloadedB!!, roomKey), bookId)
        assertEquals("瑞幸咖啡", snapB.records[0].merchant)
        assertTrue(snapB.records[0].isPinned)
        assertNull(transport.downloadFile(goodCfg, bookId, "device_missing99.hbenc"))

        // 5. Verify 409 error code is preserved as WebDavHttpException when parent folder is missing
        val missingBookId = "bk_deleted_dir_99"
        val putErr = runCatching { transport.uploadFile(goodCfg, missingBookId, "device_dev_a111.hbenc", encA) }.exceptionOrNull()
        assertTrue(putErr is WebDavSyncTransport.WebDavHttpException)
        assertEquals(409, (putErr as WebDavSyncTransport.WebDavHttpException).statusCode)

        // 6. Verify non-directory 405 (ordinary file blocking folder name) is REJECTED rather than falsely succeeding
        files["/dav/HarvestBill_Shared/bk_blocked_file"] = "not-a-directory"
        val blockedErr = runCatching { transport.ensureBookDirectory(goodCfg, "bk_blocked_file") }.exceptionOrNull()
        assertTrue(blockedErr != null)
        assertTrue(requestCount > 5)
    }
}
