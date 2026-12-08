package com.pocket.autoledger.classifier

import com.pocket.autoledger.data.db.CategoryEntity
import com.pocket.autoledger.data.model.RuleMatchMode
import com.pocket.autoledger.data.model.RuleSource
import com.pocket.autoledger.data.model.TransactionType
import com.pocket.autoledger.data.prefs.AppSettings
import com.pocket.autoledger.data.repository.LedgerRepository

enum class MatchTier(val label: String) {
    EXACT_MERCHANT("商户记忆"),
    KEYWORD_RULE("本地词库"),
    AI_MODEL("AI 分类"),
    DEFAULT_FALLBACK("默认分类")
}

data class ClassificationResult(
    val categoryId: Long,
    val categoryName: String,
    val matchedTier: MatchTier,
    val matchedRuleKeyword: String = ""
)

class BillClassifier(
    private val repository: LedgerRepository,
    private val aiClient: AiCategoryClient = AiCategoryClient()
) {

    suspend fun classify(
        merchant: String,
        rawSummary: String,
        amountCents: Long,
        type: TransactionType,
        settings: AppSettings
    ): ClassificationResult {
        val categories = repository.getCategoriesByType(type)
        val fallbackCategory = categories.lastOrNull()
            ?: CategoryEntity(
                id = 0L,
                name = when (type) {
                    TransactionType.EXPENSE -> "其他支出"
                    TransactionType.INCOME -> "其他收入"
                    TransactionType.TRANSFER -> "内部转账"
                },
                type = type.name,
                iconKey = "more_horiz",
                colorHex = 0xFF546E7A,
                sortOrder = 99,
                isSystem = true
            )

        // Transfers use the default transfer category directly unless custom rule exists
        val rules = repository.getRulesForType(type)
        val normalizedMerchant = LedgerRepository.normalizeMerchant(merchant)
        val searchHaystack = "$merchant $rawSummary".lowercase()

        // Layer 1: Exact Merchant Memory (USER_LEARNED / AI_LEARNED)
        if (normalizedMerchant.isNotBlank()) {
            val exactRule = rules.firstOrNull { rule ->
                rule.matchMode == RuleMatchMode.EXACT_MERCHANT.name &&
                    (rule.keyword.equals(normalizedMerchant, ignoreCase = true) ||
                        rule.keyword.equals(merchant.trim(), ignoreCase = true))
            }
            if (exactRule != null) {
                repository.recordRuleHit(exactRule.id)
                return ClassificationResult(
                    categoryId = exactRule.categoryId,
                    categoryName = exactRule.categoryName,
                    matchedTier = MatchTier.EXACT_MERCHANT,
                    matchedRuleKeyword = exactRule.keyword
                )
            }
        }

        // Layer 2: Keyword & Regex local dictionary
        // Match against merchant first so promo/UI text in rawSummary never hijacks a specific merchant's category!
        val merchantLower = merchant.trim().lowercase()
        val nonExactRules = rules.filter { it.matchMode != RuleMatchMode.EXACT_MERCHANT.name }
        fun findKeywordHit(targetText: String) = nonExactRules.firstOrNull { rule ->
            when (RuleMatchMode.fromName(rule.matchMode)) {
                RuleMatchMode.CONTAINS_KEYWORD ->
                    targetText.contains(rule.keyword.lowercase())
                RuleMatchMode.REGEX ->
                    runCatching { Regex(rule.keyword, RegexOption.IGNORE_CASE).containsMatchIn(targetText) }
                        .getOrDefault(false)
                RuleMatchMode.EXACT_MERCHANT -> false
            }
        }
        val keywordHit = findKeywordHit(merchantLower)
            ?: if (LedgerRepository.isGenericMerchant(normalizedMerchant)) {
                findKeywordHit(searchHaystack)
            } else {
                null
            }

        if (keywordHit != null) {
            repository.recordRuleHit(keywordHit.id)
            return ClassificationResult(
                categoryId = keywordHit.categoryId,
                categoryName = keywordHit.categoryName,
                matchedTier = MatchTier.KEYWORD_RULE,
                matchedRuleKeyword = keywordHit.keyword
            )
        }

        // Layer 3: Optional OpenAI-compatible AI fallback for unknown merchants
        if (settings.aiEnabled &&
            settings.aiApiKey.isNotBlank() &&
            type != TransactionType.TRANSFER &&
            !LedgerRepository.isGenericMerchant(normalizedMerchant)
        ) {
            val categoryNames = categories.map { it.name }
            val aiCategoryName = aiClient.classifyMerchant(
                baseUrl = settings.aiBaseUrl,
                apiKey = settings.aiApiKey,
                model = settings.aiModel,
                merchant = normalizedMerchant,
                amountCents = amountCents,
                type = type,
                candidateCategories = categoryNames
            )
            val matchedCat: CategoryEntity? = categories.firstOrNull { it.name == aiCategoryName }
            if (matchedCat != null) {
                // Save back to local rule cache so next purchase is instant & offline
                repository.learnMerchantRule(
                    merchant = normalizedMerchant,
                    categoryId = matchedCat.id,
                    categoryName = matchedCat.name,
                    type = type,
                    source = RuleSource.AI_LEARNED
                )
                return ClassificationResult(
                    categoryId = matchedCat.id,
                    categoryName = matchedCat.name,
                    matchedTier = MatchTier.AI_MODEL,
                    matchedRuleKeyword = normalizedMerchant
                )
            }
        }

        return ClassificationResult(
            categoryId = fallbackCategory.id,
            categoryName = fallbackCategory.name,
            matchedTier = MatchTier.DEFAULT_FALLBACK
        )
    }
}
