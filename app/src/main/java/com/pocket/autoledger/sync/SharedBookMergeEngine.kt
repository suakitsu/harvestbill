package com.pocket.autoledger.sync

import com.pocket.autoledger.data.db.TransactionEntity
import com.pocket.autoledger.data.model.CaptureSource
import com.pocket.autoledger.data.model.MoneyFormat
import com.pocket.autoledger.data.model.PaymentChannel
import com.pocket.autoledger.data.model.TransactionType
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

data class SyncTransactionRecord(
    val syncUuid: String,
    val amountCents: Long,
    val type: String,
    val categoryName: String,
    val merchant: String,
    val paymentChannel: String,
    val paymentMethod: String,
    val note: String,
    val timestamp: Long,
    val captureSource: String,
    val isPinned: Boolean,
    val memberName: String,
    val originDeviceId: String,
    val updatedAt: Long,
    val deletedAt: Long
)

data class DeviceSyncSnapshot(
    val version: Int,
    val bookId: String,
    val deviceId: String,
    val exportedAt: Long,
    val records: List<SyncTransactionRecord>
)

data class MemberExpenseSummary(
    val memberName: String,
    val expenseCents: Long,
    val count: Int,
    val shareDeltaCents: Long // positive = paid more than average (should receive), negative = should pay
)

data class AaTransferSuggestion(
    val fromMember: String,
    val toMember: String,
    val amountCents: Long
)

data class AaSettlementSummary(
    val totalExpenseCents: Long = 0L,
    val averagePerMemberCents: Long = 0L,
    val members: List<MemberExpenseSummary> = emptyList(),
    val transfers: List<AaTransferSuggestion> = emptyList()
)

object SharedBookMergeEngine {

    private val VALID_TYPES = TransactionType.entries.map { it.name }.toSet()

    fun toSyncRecord(tx: TransactionEntity): SyncTransactionRecord? {
        val uuid = tx.syncUuid.trim()
        if (uuid.isEmpty()) return null
        return SyncTransactionRecord(
            syncUuid = uuid,
            amountCents = tx.amountCents,
            type = tx.type,
            categoryName = tx.categoryName,
            merchant = tx.merchant,
            paymentChannel = tx.paymentChannel,
            paymentMethod = tx.paymentMethod,
            note = tx.note,
            timestamp = tx.timestamp,
            captureSource = tx.captureSource,
            isPinned = tx.isPinned,
            memberName = tx.memberName,
            originDeviceId = tx.originDeviceId,
            updatedAt = maxOf(tx.updatedAt, tx.deletedAt.coerceAtLeast(0L)),
            deletedAt = tx.deletedAt.coerceAtLeast(0L)
        )
    }

    fun serializeSnapshot(
        bookId: String,
        deviceId: String,
        exportedAt: Long,
        records: List<SyncTransactionRecord>
    ): String {
        val root = JSONObject()
            .put("v", 1)
            .put("bookId", bookId)
            .put("deviceId", deviceId)
            .put("exportedAt", exportedAt)
        val arr = JSONArray()
        records.forEach { r ->
            arr.put(
                JSONObject()
                    .put("id", r.syncUuid)
                    .put("amt", r.amountCents)
                    .put("t", r.type)
                    .put("cat", r.categoryName)
                    .put("m", r.merchant)
                    .put("ch", r.paymentChannel)
                    .put("pm", r.paymentMethod)
                    .put("n", r.note)
                    .put("ts", r.timestamp)
                    .put("src", r.captureSource)
                    .put("pin", r.isPinned)
                    .put("mem", r.memberName)
                    .put("dev", r.originDeviceId)
                    .put("upd", r.updatedAt)
                    .put("del", r.deletedAt)
            )
        }
        root.put("records", arr)
        return root.toString()
    }

    fun parseSnapshot(jsonStr: String, expectedBookId: String): DeviceSyncSnapshot {
        val root = JSONObject(jsonStr.trim())
        val v = root.optInt("v", 0)
        require(v == 1) { "不支持的同步快照版本: $v" }
        val bookId = root.optString("bookId", "").trim()
        require(bookId == expectedBookId) { "同步快照账本 ID 不匹配" }
        val deviceId = root.optString("deviceId", "").trim()
        val exportedAt = root.optLong("exportedAt", 0L)
        val arr = root.optJSONArray("records") ?: JSONArray()
        val records = mutableListOf<SyncTransactionRecord>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val uuid = o.optString("id", "").trim()
            val amt = o.optLong("amt", -1L)
            val type = o.optString("t", "").trim().uppercase()
            val ts = o.optLong("ts", -1L)
            if (uuid.isEmpty() || type !in VALID_TYPES || amt !in 1L..MoneyFormat.MAX_AMOUNT_CENTS || ts <= 0L) {
                continue
            }
            val del = o.optLong("del", 0L).coerceAtLeast(0L)
            val rawUpd = o.optLong("upd", 0L).coerceAtLeast(0L)
            val upd = maxOf(rawUpd, del)
            records += SyncTransactionRecord(
                syncUuid = uuid,
                amountCents = amt,
                type = type,
                categoryName = o.optString("cat", "").trim(),
                merchant = o.optString("m", "").trim(),
                paymentChannel = PaymentChannel.fromName(o.optString("ch", PaymentChannel.OTHER.name)).name,
                paymentMethod = o.optString("pm", "").trim(),
                note = o.optString("n", "").trim(),
                timestamp = ts,
                captureSource = CaptureSource.fromName(o.optString("src", CaptureSource.MANUAL.name)).name,
                isPinned = o.optBoolean("pin", false),
                memberName = o.optString("mem", "").trim(),
                originDeviceId = o.optString("dev", deviceId).trim(),
                updatedAt = upd,
                deletedAt = del
            )
        }
        return DeviceSyncSnapshot(
            version = v,
            bookId = bookId,
            deviceId = deviceId,
            exportedAt = exportedAt,
            records = records
        )
    }

    /**
     * Strict total-order version comparator (NEVER uses mutable business `timestamp`):
     *   1. version = max(updatedAt, deletedAt)
     *   2. tombstone wins on exact version tie
     *   3. lexicographically higher originDeviceId wins
     *   4. deterministic SHA-256 digest of synced business payload fields
     * Guarantees Strong Eventual Consistency independent of file arrival order.
     */
    fun canonicalPayloadDigest(rec: SyncTransactionRecord): String {
        val canonical = buildString {
            append(rec.amountCents).append('|')
            append(rec.type).append('|')
            append(rec.categoryName).append('|')
            append(rec.merchant).append('|')
            append(rec.paymentChannel).append('|')
            append(rec.paymentMethod).append('|')
            append(rec.note).append('|')
            append(rec.timestamp).append('|')
            append(rec.isPinned).append('|')
            append(rec.memberName)
        }
        val bytes = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    internal fun mergeShard(
        bestByUuid: MutableMap<String, SyncTransactionRecord>,
        records: List<SyncTransactionRecord>
    ) {
        for (record in records) {
            val previous = bestByUuid[record.syncUuid]
            if (previous == null || compareSyncRecords(record, previous) > 0) {
                bestByUuid[record.syncUuid] = record
            }
        }
    }

    fun compareSyncRecords(a: SyncTransactionRecord, b: SyncTransactionRecord): Int {
        if (a == b) return 0
        val verA = maxOf(a.updatedAt, a.deletedAt)
        val verB = maxOf(b.updatedAt, b.deletedAt)
        if (verA != verB) return verA.compareTo(verB)

        val delA = a.deletedAt > 0L
        val delB = b.deletedAt > 0L
        if (delA != delB) return if (delA) 1 else -1

        val devCmp = a.originDeviceId.compareTo(b.originDeviceId)
        if (devCmp != 0) return devCmp

        return canonicalPayloadDigest(a).compareTo(canonicalPayloadDigest(b))
    }

    /**
     * Deterministic LWW conflict resolution using [compareSyncRecords].
     */
    fun shouldIncomingWin(local: TransactionEntity, incoming: SyncTransactionRecord): Boolean {
        val localAsRecord = SyncTransactionRecord(
            syncUuid = local.syncUuid,
            amountCents = local.amountCents,
            type = local.type,
            categoryName = local.categoryName,
            merchant = local.merchant,
            paymentChannel = local.paymentChannel,
            paymentMethod = local.paymentMethod,
            note = local.note,
            timestamp = local.timestamp,
            captureSource = local.captureSource,
            isPinned = local.isPinned,
            memberName = local.memberName,
            originDeviceId = local.originDeviceId,
            updatedAt = maxOf(local.updatedAt, local.deletedAt),
            deletedAt = local.deletedAt
        )
        return compareSyncRecords(incoming, localAsRecord) > 0
    }

    /**
     * Computes per-member expense totals and minimal AA settlement transfers for a shared book.
     */
    fun computeAaSettlement(transactions: List<TransactionEntity>): AaSettlementSummary {
        val expenses = transactions.filter { it.deletedAt == 0L && it.type == TransactionType.EXPENSE.name }
        if (expenses.isEmpty()) {
            return AaSettlementSummary(0L, 0L, emptyList(), emptyList())
        }
        val grouped = expenses.groupBy { it.memberName.trim().ifBlank { "未署名成员" } }
        val totalCents = expenses.sumOf { it.amountCents }
        val memberCount = grouped.size.coerceAtLeast(1)
        val avgCents = totalCents / memberCount

        val members = grouped.entries
            .map { (name, list) ->
                val paid = list.sumOf { it.amountCents }
                MemberExpenseSummary(
                    memberName = name,
                    expenseCents = paid,
                    count = list.size,
                    shareDeltaCents = paid - avgCents
                )
            }
            .sortedByDescending { it.expenseCents }

        if (members.size < 2) {
            return AaSettlementSummary(totalCents, avgCents, members, emptyList())
        }

        // Distribute remainder cents cleanly to top payers so creditor/debtor sums balance within 1 cent
        val creditors = members
            .filter { it.shareDeltaCents > 0L }
            .map { it.memberName to it.shareDeltaCents }
            .toMutableList()
        val debtors = members
            .filter { it.shareDeltaCents < 0L }
            .map { it.memberName to (-it.shareDeltaCents) }
            .sortedByDescending { it.second }
            .toMutableList()

        val transfers = mutableListOf<AaTransferSuggestion>()
        var ci = 0
        var di = 0
        while (ci < creditors.size && di < debtors.size) {
            val (credName, credAmt) = creditors[ci]
            val (debtName, debtAmt) = debtors[di]
            val pay = minOf(credAmt, debtAmt)
            if (pay >= 1L) {
                transfers += AaTransferSuggestion(
                    fromMember = debtName,
                    toMember = credName,
                    amountCents = pay
                )
            }
            val remCred = credAmt - pay
            val remDebt = debtAmt - pay
            creditors[ci] = credName to remCred
            debtors[di] = debtName to remDebt
            if (remCred == 0L) ci++
            if (remDebt == 0L) di++
        }

        return AaSettlementSummary(
            totalExpenseCents = totalCents,
            averagePerMemberCents = avgCents,
            members = members,
            transfers = transfers
        )
    }
}
