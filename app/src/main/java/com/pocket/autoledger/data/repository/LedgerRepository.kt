package com.pocket.autoledger.data.repository

import androidx.room.withTransaction
import com.pocket.autoledger.data.db.AiAssistantMode
import com.pocket.autoledger.data.db.AiChatMessageEntity
import com.pocket.autoledger.data.db.AiChatSessionEntity
import com.pocket.autoledger.data.db.AutoLedgerDatabase
import com.pocket.autoledger.data.db.CaptureLogEntity
import com.pocket.autoledger.data.db.CategoryEntity
import com.pocket.autoledger.data.db.CategoryTotal
import com.pocket.autoledger.data.db.MerchantRuleEntity
import com.pocket.autoledger.data.db.TransactionEntity
import com.pocket.autoledger.data.model.CaptureStatus
import com.pocket.autoledger.data.model.MoneyFormat
import com.pocket.autoledger.data.model.PaymentChannel
import com.pocket.autoledger.data.model.RuleMatchMode
import com.pocket.autoledger.data.model.RuleSource
import com.pocket.autoledger.data.model.TransactionType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

interface LedgerChangeListener {
    suspend fun onTransactionInserted(transaction: TransactionEntity)
    suspend fun onTransactionUpdated(previous: TransactionEntity?, updated: TransactionEntity)
    suspend fun onTransactionDeleted(transaction: TransactionEntity)
}

class LedgerRepository(private val db: AutoLedgerDatabase) {

    private val categoryDao = db.categoryDao()
    private val transactionDao = db.transactionDao()
    private val ruleDao = db.merchantRuleDao()
    private val logDao = db.captureLogDao()
    private val chatDao = db.aiChatDao()

    @Volatile
    var changeListener: LedgerChangeListener? = null

    suspend fun ensureInitialized() {
        AutoLedgerDatabase.ensureSeeded(db)
    }

    suspend fun <T> runInTransaction(block: suspend () -> T): T = db.withTransaction(block)

    fun observeCategories(): Flow<List<CategoryEntity>> = categoryDao.observeAll()

    fun observeTransactionsInRange(startMs: Long, endMs: Long): Flow<List<TransactionEntity>> =
        transactionDao.observeInRange(startMs, endMs)

    fun searchTransactions(query: String): Flow<List<TransactionEntity>> =
        transactionDao.search(query)

    fun observeCategoryTotals(type: TransactionType, startMs: Long, endMs: Long): Flow<List<CategoryTotal>> =
        transactionDao.observeCategoryTotals(type.name, startMs, endMs)

    fun observeAllCategoryTotals(startMs: Long, endMs: Long): Flow<List<CategoryTotal>> =
        transactionDao.observeAllCategoryTotals(startMs, endMs)

    fun observeRules(): Flow<List<MerchantRuleEntity>> = ruleDao.observeAll()

    fun observeCaptureLogs(): Flow<List<CaptureLogEntity>> = logDao.observeRecent()

    fun observeChatSessions(): Flow<List<AiChatSessionEntity>> = chatDao.observeSessions()

    suspend fun getChatSession(sessionId: String): AiChatSessionEntity? = chatDao.getSession(sessionId)

    suspend fun getChatMessages(sessionId: String): List<AiChatMessageEntity> =
        chatDao.getMessagesForSession(sessionId)

    suspend fun upsertChatSession(session: AiChatSessionEntity) = chatDao.upsertSession(session)

    suspend fun upsertChatMessage(message: AiChatMessageEntity) = chatDao.upsertMessage(message)

    suspend fun updateChatSessionMode(sessionId: String, mode: AiAssistantMode) =
        chatDao.updateSessionMode(sessionId, mode.name, System.currentTimeMillis())

    suspend fun updateChatSessionMeta(sessionId: String, title: String, messageCount: Int) =
        chatDao.updateSessionMeta(sessionId, title, System.currentTimeMillis(), messageCount)

    suspend fun deleteChatSession(sessionId: String) = chatDao.deleteSession(sessionId)

    suspend fun deleteAllChatSessions() = chatDao.deleteAllSessions()

    suspend fun getAllTransactions(): List<TransactionEntity> = transactionDao.getAll()

    suspend fun findPotentialDuplicateTransactions(
        transactions: List<TransactionEntity>,
        windowMs: Long = 10 * 60_000L
    ): List<Pair<TransactionEntity, TransactionEntity>> {
        val sorted = transactions.sortedByDescending { it.timestamp }
        val pairs = mutableListOf<Pair<TransactionEntity, TransactionEntity>>()
        val seenIds = mutableSetOf<Long>()
        for (i in sorted.indices) {
            val a = sorted[i]
            if (a.id in seenIds) continue
            for (j in (i + 1) until sorted.size) {
                val b = sorted[j]
                if (a.timestamp - b.timestamp > windowMs) break
                if (b.id in seenIds) continue
                val sameAmountAndType = a.amountCents == b.amountCents && a.type == b.type
                val normA = normalizeMerchant(a.merchant)
                val normB = normalizeMerchant(b.merchant)
                val similarMerchant = normA == normB ||
                    (normA.length >= 2 && normB.contains(normA)) ||
                    (normB.length >= 2 && normA.contains(normB))
                if (sameAmountAndType && similarMerchant) {
                    pairs += a to b
                    seenIds += a.id
                    seenIds += b.id
                    break
                }
            }
        }
        return pairs
    }

    suspend fun getAllCategories(): List<CategoryEntity> {
        ensureInitialized()
        return categoryDao.getAll()
    }

    suspend fun getCategoriesByType(type: TransactionType): List<CategoryEntity> {
        ensureInitialized()
        return categoryDao.getByType(type.name)
    }

    suspend fun addCategory(name: String, type: TransactionType, iconKey: String, colorHex: Long): Long {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return -1L
        return categoryDao.insert(
            CategoryEntity(
                name = trimmed,
                type = type.name,
                iconKey = iconKey,
                colorHex = colorHex,
                sortOrder = 50,
                isSystem = false
            )
        )
    }

    suspend fun deleteCategory(category: CategoryEntity) {
        if (!category.isSystem) {
            categoryDao.delete(category)
        }
    }

    suspend fun insertTransaction(transaction: TransactionEntity): Long {
        val insertedId = transactionDao.insert(transaction)
        val persisted = transaction.copy(id = insertedId)
        try {
            changeListener?.onTransactionInserted(persisted)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
        }
        return insertedId
    }

    suspend fun updateTransaction(transaction: TransactionEntity, learnMerchant: Boolean = true) {
        val previous = transactionDao.getById(transaction.id) ?: return
        transactionDao.update(transaction)
        if (learnMerchant && transaction.merchant.isNotBlank()) {
            learnMerchantRule(
                merchant = transaction.merchant,
                categoryId = transaction.categoryId,
                categoryName = transaction.categoryName,
                type = TransactionType.fromName(transaction.type),
                source = RuleSource.USER_LEARNED
            )
        }
        try {
            changeListener?.onTransactionUpdated(previous, transaction)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
        }
    }

    suspend fun setTransactionPinned(id: Long, pinned: Boolean) {
        transactionDao.setPinned(id, pinned)
    }

    suspend fun deleteTransaction(transaction: TransactionEntity) {
        val persisted = transactionDao.getById(transaction.id) ?: return
        transactionDao.delete(persisted)
        try {
            changeListener?.onTransactionDeleted(persisted)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
        }
    }

    suspend fun getTransactionById(id: Long): TransactionEntity? = transactionDao.getById(id)

    suspend fun findRecentDuplicate(fingerprint: String, windowMs: Long = 15_000L): TransactionEntity? {
        if (fingerprint.isBlank()) return null
        val since = System.currentTimeMillis() - windowMs
        return transactionDao.findRecentByFingerprint(fingerprint, since)
    }

    suspend fun findRecentDuplicates(
        fingerprint: String,
        windowMs: Long = 20_000L,
        referenceTimestamp: Long = System.currentTimeMillis()
    ): List<TransactionEntity> {
        if (fingerprint.isBlank()) return emptyList()
        return transactionDao.findRecentListByFingerprint(
            fingerprint = fingerprint,
            minMs = referenceTimestamp - windowMs,
            maxMs = referenceTimestamp + windowMs
        )
    }

    suspend fun findRecentByAmountAndType(
        type: TransactionType,
        amountCents: Long,
        windowMs: Long = 15_000L
    ): TransactionEntity? {
        val since = System.currentTimeMillis() - windowMs
        return transactionDao.findRecentByAmountAndType(type.name, amountCents, since)
    }

    suspend fun findRecentListByAmountAndType(
        type: TransactionType,
        amountCents: Long,
        windowMs: Long = 20_000L,
        referenceTimestamp: Long = System.currentTimeMillis()
    ): List<TransactionEntity> {
        return transactionDao.findRecentListByAmountAndType(
            type = type.name,
            amountCents = amountCents,
            minMs = referenceTimestamp - windowMs,
            maxMs = referenceTimestamp + windowMs
        )
    }

    suspend fun getRulesForType(type: TransactionType): List<MerchantRuleEntity> {
        ensureInitialized()
        return ruleDao.getByType(type.name)
    }

    suspend fun recordRuleHit(ruleId: Long) {
        ruleDao.incrementHit(ruleId)
    }

    suspend fun learnMerchantRule(
        merchant: String,
        categoryId: Long,
        categoryName: String,
        type: TransactionType,
        source: RuleSource = RuleSource.USER_LEARNED
    ) {
        val normalized = normalizeMerchant(merchant)
        if (normalized.length < 2 || isGenericMerchant(normalized)) return
        val priority = when (source) {
            RuleSource.USER_LEARNED -> 100
            RuleSource.AI_LEARNED -> 80
            RuleSource.BUILTIN -> 50
        }
        ruleDao.upsert(
            MerchantRuleEntity(
                keyword = normalized,
                matchMode = RuleMatchMode.EXACT_MERCHANT.name,
                categoryId = categoryId,
                categoryName = categoryName,
                transactionType = type.name,
                priority = priority,
                source = source.name,
                hitCount = 1,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun addCustomRule(
        keyword: String,
        matchMode: RuleMatchMode,
        category: CategoryEntity
    ) {
        val clean = keyword.trim()
        if (clean.isEmpty()) return
        ruleDao.upsert(
            MerchantRuleEntity(
                keyword = clean,
                matchMode = matchMode.name,
                categoryId = category.id,
                categoryName = category.name,
                transactionType = category.type,
                priority = 95,
                source = RuleSource.USER_LEARNED.name,
                hitCount = 0,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun deleteRule(rule: MerchantRuleEntity) {
        ruleDao.delete(rule)
    }

    suspend fun logCapture(
        source: String,
        packageName: String,
        status: CaptureStatus,
        summary: String,
        rawText: String
    ) {
        logDao.insert(
            CaptureLogEntity(
                source = source,
                packageName = packageName,
                status = status.name,
                summary = summary,
                rawText = rawText.take(4000)
            )
        )
        logDao.trimOld()
    }

    suspend fun clearLogs() {
        logDao.clearAll()
    }

    suspend fun exportCsv(): String {
        val list = transactionDao.getAll()
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
        val sb = StringBuilder()
        // UTF-8 BOM for Microsoft Excel compatibility on Windows
        sb.append('\uFEFF')
        sb.appendLine("时间,类型,分类,金额(元),商户/对象,支付渠道,支付方式,来源,备注")
        for (tx in list) {
            val typeLabel = TransactionType.fromName(tx.type).label
            val channelLabel = PaymentChannel.fromName(tx.paymentChannel).label
            val cols = listOf(
                sdf.format(Date(tx.timestamp)),
                typeLabel,
                tx.categoryName,
                MoneyFormat.centsToYuanString(tx.amountCents),
                tx.merchant,
                channelLabel,
                tx.paymentMethod,
                tx.captureSource,
                tx.note
            )
            sb.appendLine(cols.joinToString(",") { escapeCsv(it) })
        }
        return sb.toString()
    }

    suspend fun exportBackupJson(): String {
        ensureInitialized()
        val root = JSONObject()
        root.put("version", 1)
        root.put("exportedAt", System.currentTimeMillis())

        val catsArr = JSONArray()
        categoryDao.getAll().forEach { c ->
            catsArr.put(
                JSONObject()
                    .put("name", c.name)
                    .put("type", c.type)
                    .put("iconKey", c.iconKey)
                    .put("colorHex", c.colorHex)
                    .put("sortOrder", c.sortOrder)
                    .put("isSystem", c.isSystem)
            )
        }
        root.put("categories", catsArr)

        val rulesArr = JSONArray()
        ruleDao.getAll().filter { it.source != RuleSource.BUILTIN.name }.forEach { r ->
            rulesArr.put(
                JSONObject()
                    .put("keyword", r.keyword)
                    .put("matchMode", r.matchMode)
                    .put("categoryName", r.categoryName)
                    .put("transactionType", r.transactionType)
                    .put("priority", r.priority)
                    .put("source", r.source)
                    .put("hitCount", r.hitCount)
            )
        }
        root.put("rules", rulesArr)

        val txArr = JSONArray()
        transactionDao.getAll().forEach { t ->
            txArr.put(
                JSONObject()
                    .put("amountCents", t.amountCents)
                    .put("type", t.type)
                    .put("categoryName", t.categoryName)
                    .put("merchant", t.merchant)
                    .put("paymentChannel", t.paymentChannel)
                    .put("paymentMethod", t.paymentMethod)
                    .put("note", t.note)
                    .put("timestamp", t.timestamp)
                    .put("captureSource", t.captureSource)
                    .put("rawSummary", t.rawSummary)
                    .put("fingerprint", t.fingerprint)
                    .put("isPinned", t.isPinned)
            )
        }
        root.put("transactions", txArr)

        return root.toString(2)
    }

    suspend fun importBackupJson(jsonStr: String): Pair<Int, Int> {
        ensureInitialized()
        val root = JSONObject(jsonStr)

        // Restore custom categories
        val catsArr = root.optJSONArray("categories")
        if (catsArr != null) {
            for (i in 0 until catsArr.length()) {
                val obj = catsArr.getJSONObject(i)
                categoryDao.insert(
                    CategoryEntity(
                        name = obj.getString("name"),
                        type = obj.getString("type"),
                        iconKey = obj.optString("iconKey", "more_horiz"),
                        colorHex = obj.optLong("colorHex", 0xFF546E7A),
                        sortOrder = obj.optInt("sortOrder", 50),
                        isSystem = obj.optBoolean("isSystem", false)
                    )
                )
            }
        }

        val allCats = categoryDao.getAll().associateBy { "${it.type}:${it.name}" }

        var importedRules = 0
        val rulesArr = root.optJSONArray("rules")
        if (rulesArr != null) {
            for (i in 0 until rulesArr.length()) {
                val obj = rulesArr.getJSONObject(i)
                val type = obj.getString("transactionType")
                val catName = obj.getString("categoryName")
                val cat = allCats["$type:$catName"] ?: continue
                ruleDao.upsert(
                    MerchantRuleEntity(
                        keyword = obj.getString("keyword"),
                        matchMode = obj.optString("matchMode", RuleMatchMode.EXACT_MERCHANT.name),
                        categoryId = cat.id,
                        categoryName = cat.name,
                        transactionType = type,
                        priority = obj.optInt("priority", 95),
                        source = obj.optString("source", RuleSource.USER_LEARNED.name),
                        hitCount = obj.optInt("hitCount", 1)
                    )
                )
                importedRules++
            }
        }

        var importedTx = 0
        val txArr = root.optJSONArray("transactions")
        if (txArr != null) {
            for (i in 0 until txArr.length()) {
                val obj = txArr.getJSONObject(i)
                val type = obj.getString("type")
                val catName = obj.getString("categoryName")
                val fallbackCat = allCats.values.firstOrNull { it.type == type } ?: allCats.values.first()
                val cat = allCats["$type:$catName"] ?: fallbackCat
                transactionDao.insert(
                    TransactionEntity(
                        amountCents = obj.getLong("amountCents"),
                        type = type,
                        categoryId = cat.id,
                        categoryName = cat.name,
                        merchant = obj.optString("merchant", ""),
                        paymentChannel = obj.optString("paymentChannel", PaymentChannel.OTHER.name),
                        paymentMethod = obj.optString("paymentMethod", ""),
                        note = obj.optString("note", ""),
                        timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
                        captureSource = obj.optString("captureSource", "MANUAL"),
                        rawSummary = obj.optString("rawSummary", ""),
                        fingerprint = obj.optString("fingerprint", ""),
                        isPinned = obj.optBoolean("isPinned", false)
                    )
                )
                importedTx++
            }
        }
        return importedTx to importedRules
    }

    private fun escapeCsv(value: String): String {
        val escaped = value.replace("\"", "\"\"").replace("\n", " ").replace("\r", " ")
        return "\"$escaped\""
    }

    companion object {
        private val BRANCH_SUFFIX_REGEX = Regex("[（(][^()（）]{1,18}(店|分店|分公司|广场|中心|站|校区|门店)[)）]$")

        fun normalizeMerchant(raw: String): String {
            return raw.trim()
                .replace(BRANCH_SUFFIX_REGEX, "")
                .replace(Regex("\\s+"), " ")
                .trim()
        }

        fun isGenericMerchant(merchant: String): Boolean {
            val generic = setOf(
                "微信支付", "支付宝", "京东支付", "京东购物", "京东白条消费",
                "淘宝购物", "美团消费", "美团月付消费", "抖音消费", "抖音月付消费",
                "抖音支付", "抖省省", "合众易宝", "武汉合众易宝", "武汉合众易宝科技有限公司",
                "拼多多购物", "云闪付", "云闪付消费", "银联商务", "网联", "银行卡交易",
                "收款方", "商户", "未知商户", "消费", "转账", "红包", "付款", "收款"
            )
            return merchant.isBlank() ||
                generic.contains(merchant) ||
                com.pocket.autoledger.parser.DynamicRuleEngine.genericMerchantNames().contains(merchant)
        }
    }
}
