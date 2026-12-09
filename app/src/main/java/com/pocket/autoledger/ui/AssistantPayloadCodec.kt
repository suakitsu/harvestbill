package com.pocket.autoledger.ui

import com.pocket.autoledger.classifier.StewardActionKind
import com.pocket.autoledger.data.model.CaptureSource
import com.pocket.autoledger.data.model.PaymentChannel
import com.pocket.autoledger.data.model.TransactionType
import com.pocket.autoledger.export.ExportFormat
import com.pocket.autoledger.export.GeneratedExportFile
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class AssistantActionStatus {
    PENDING,
    EXECUTED,
    REJECTED,
    UNDONE;

    companion object {
        fun fromName(name: String): AssistantActionStatus =
            entries.firstOrNull { it.name == name } ?: REJECTED
    }
}

data class StewardTargetPreview(
    val id: Long,
    val merchant: String,
    val categoryName: String,
    val amountCents: Long,
    val type: TransactionType,
    val timestamp: Long
)

data class AssistantActionCard(
    val id: String = UUID.randomUUID().toString(),
    val kind: StewardActionKind,
    val summary: String,
    val status: AssistantActionStatus = AssistantActionStatus.PENDING,
    val autoExecuted: Boolean = false,
    val canUndo: Boolean = false,
    val targets: List<StewardTargetPreview> = emptyList(),
    val billsToAdd: List<AssistantBillDraft> = emptyList(),
    val newCategoryName: String = "",
    val newMerchant: String = "",
    val newNote: String = "",
    val newType: TransactionType? = null,
    val newAmountCents: Long? = null,
    val pinned: Boolean = true,
    val exportFormat: ExportFormat = ExportFormat.EXCEL,
    val exportScope: String = "CURRENT_MONTH",
    val exportTitle: String = "",
    val exportCategoryFilter: String = "",
    val exportTypeFilter: String = "",
    val exportedFile: GeneratedExportFile? = null
)

object AssistantPayloadCodec {

    fun encode(bills: List<AssistantBillDraft>, actions: List<AssistantActionCard>): String {
        if (bills.isEmpty() && actions.isEmpty()) return ""
        val root = JSONObject()
        if (bills.isNotEmpty()) {
            val arr = JSONArray()
            bills.forEach { arr.put(encodeDraft(it)) }
            root.put("bills", arr)
        }
        if (actions.isNotEmpty()) {
            val arr = JSONArray()
            actions.forEach { a ->
                val obj = JSONObject()
                    .put("id", a.id)
                    .put("kind", a.kind.name)
                    .put("summary", a.summary)
                    .put("status", a.status.name)
                    .put("autoExecuted", a.autoExecuted)
                    .put("newCategoryName", a.newCategoryName)
                    .put("newMerchant", a.newMerchant)
                    .put("newNote", a.newNote)
                    .put("newType", a.newType?.name ?: "")
                    .put("newAmountCents", a.newAmountCents ?: -1L)
                    .put("pinned", a.pinned)
                    .put("exportFormat", a.exportFormat.name)
                    .put("exportScope", a.exportScope)
                    .put("exportTitle", a.exportTitle)
                    .put("exportCategoryFilter", a.exportCategoryFilter)
                    .put("exportTypeFilter", a.exportTypeFilter)

                val targetsArr = JSONArray()
                a.targets.forEach { t ->
                    targetsArr.put(
                        JSONObject()
                            .put("id", t.id)
                            .put("merchant", t.merchant)
                            .put("categoryName", t.categoryName)
                            .put("amountCents", t.amountCents)
                            .put("type", t.type.name)
                            .put("timestamp", t.timestamp)
                    )
                }
                obj.put("targets", targetsArr)

                val addArr = JSONArray()
                a.billsToAdd.forEach { addArr.put(encodeDraft(it)) }
                obj.put("billsToAdd", addArr)

                a.exportedFile?.let { ef ->
                    obj.put(
                        "exportedFile",
                        JSONObject()
                            .put("format", ef.format.name)
                            .put("title", ef.title)
                            .put("filePath", ef.filePath)
                            .put("fileName", ef.fileName)
                            .put("recordCount", ef.recordCount)
                            .put("fileSizeBytes", ef.fileSizeBytes)
                    )
                }
                arr.put(obj)
            }
            root.put("actions", arr)
        }
        return root.toString()
    }

    fun decode(json: String): Pair<List<AssistantBillDraft>, List<AssistantActionCard>> {
        if (json.isBlank()) return emptyList<AssistantBillDraft>() to emptyList()
        return runCatching {
            val root = JSONObject(json)
            val bills = mutableListOf<AssistantBillDraft>()
            root.optJSONArray("bills")?.let { arr ->
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { decodeDraft(it) }?.let { bills += it }
                }
            }
            val actions = mutableListOf<AssistantActionCard>()
            root.optJSONArray("actions")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val kind = StewardActionKind.fromName(obj.optString("kind")) ?: continue
                    val targets = mutableListOf<StewardTargetPreview>()
                    obj.optJSONArray("targets")?.let { ta ->
                        for (j in 0 until ta.length()) {
                            val t = ta.optJSONObject(j) ?: continue
                            targets += StewardTargetPreview(
                                id = t.optLong("id"),
                                merchant = t.optString("merchant"),
                                categoryName = t.optString("categoryName"),
                                amountCents = t.optLong("amountCents"),
                                type = TransactionType.fromName(t.optString("type")),
                                timestamp = t.optLong("timestamp")
                            )
                        }
                    }
                    val addBills = mutableListOf<AssistantBillDraft>()
                    obj.optJSONArray("billsToAdd")?.let { ba ->
                        for (j in 0 until ba.length()) {
                            ba.optJSONObject(j)?.let { decodeDraft(it) }?.let { addBills += it }
                        }
                    }
                    if (kind == StewardActionKind.ADD_BILLS &&
                        (addBills.isEmpty() || addBills.size != obj.optJSONArray("billsToAdd")?.length())) continue
                    val efObj = obj.optJSONObject("exportedFile")
                    val exportedFile = efObj?.let {
                        GeneratedExportFile(
                            format = ExportFormat.fromName(it.optString("format")),
                            title = it.optString("title"),
                            filePath = it.optString("filePath"),
                            fileName = it.optString("fileName"),
                            recordCount = it.optInt("recordCount"),
                            fileSizeBytes = it.optLong("fileSizeBytes")
                        )
                    }
                    val nt = obj.optString("newType").trim()
                    val nac = obj.optLong("newAmountCents", -1L)
                    actions += AssistantActionCard(
                        id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                        kind = kind,
                        summary = obj.optString("summary"),
                        status = AssistantActionStatus.fromName(obj.optString("status")),
                        autoExecuted = obj.optBoolean("autoExecuted", false),
                        canUndo = false, // Undo snapshots are in-memory for current session only
                        targets = targets,
                        billsToAdd = addBills,
                        newCategoryName = obj.optString("newCategoryName"),
                        newMerchant = obj.optString("newMerchant"),
                        newNote = obj.optString("newNote"),
                        newType = if (nt.isNotEmpty()) TransactionType.fromName(nt) else null,
                        newAmountCents = if (nac > 0L) nac else null,
                        pinned = obj.optBoolean("pinned", true),
                        exportFormat = ExportFormat.fromName(obj.optString("exportFormat")),
                        exportScope = obj.optString("exportScope", "CURRENT_MONTH"),
                        exportTitle = obj.optString("exportTitle"),
                        exportCategoryFilter = obj.optString("exportCategoryFilter"),
                        exportTypeFilter = obj.optString("exportTypeFilter"),
                        exportedFile = exportedFile
                    )
                }
            }
            bills to actions
        }.getOrDefault(emptyList<AssistantBillDraft>() to emptyList())
    }

    private fun encodeDraft(d: AssistantBillDraft): JSONObject = JSONObject()
        .put("id", d.id)
        .put("amountCents", d.amountCents)
        .put("type", d.type.name)
        .put("categoryId", d.categoryId)
        .put("categoryName", d.categoryName)
        .put("merchant", d.merchant)
        .put("channel", d.channel.name)
        .put("note", d.note)
        .put("timestamp", d.timestamp)
        .put("captureSource", d.captureSource.name)
        .put("saved", d.saved)
        .put("dismissed", d.dismissed)

    private fun decodeDraft(o: JSONObject): AssistantBillDraft? {
        val cents = o.opt("amountCents")?.toString()?.toLongOrNull() ?: return null
        val time = o.opt("timestamp")?.toString()?.toLongOrNull() ?: return null
        if (cents !in 1L..com.pocket.autoledger.data.model.MoneyFormat.MAX_AMOUNT_CENTS) return null
        return AssistantBillDraft(
        id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
        amountCents = cents,
        type = TransactionType.fromName(o.optString("type")),
        categoryId = o.optLong("categoryId"),
        categoryName = o.optString("categoryName"),
        merchant = o.optString("merchant"),
        channel = PaymentChannel.fromName(o.optString("channel")),
        note = o.optString("note"),
        timestamp = time,
        captureSource = CaptureSource.fromName(o.optString("captureSource")),
        saved = o.optBoolean("saved", false),
        dismissed = o.optBoolean("dismissed", false)
    )
    }
}
