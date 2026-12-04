package com.pocket.autoledger.farm.model

import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class FarmWeather(val label: String, val bonusLabel: String, val growthMultiplier: Float, val sellMultiplier: Float) {
    SUNNY("晴空微风", "成长 +20%", 1.20f, 1.00f),
    RAINY("温柔细雨", "自动润土免浇", 0.95f, 1.00f),
    RAINBOW("丰收彩虹", "售价 +30%", 1.15f, 1.30f);

    companion object {
        fun fromName(name: String): FarmWeather = entries.firstOrNull { it.name == name } ?: SUNNY
    }
}

enum class FarmBuildingType(val title: String, val subtitle: String) {
    FARMHOUSE("农舍小屋", "日常预算 · 结余结算 · 零消费打卡"),
    MARKET("种子集市", "常规种子 · 省钱契约作物"),
    BARN("丰收粮仓", "作物仓库 · 一键售卖 · 植物志"),
    WISH_TREE("心愿果树", "真实攒钱目标 · 5阶成长里程碑"),
    WEED_WELL("溪畔许愿井", "拔草树洞 · 把忍住没买变成营养液")
}

enum class ContractStatus(val label: String) {
    NONE("普通生长"),
    ACTIVE("省钱契约守护中"),
    GOLDEN("契约达成·金品"),
    DOWNGRADED("已破功·普通生长");

    companion object {
        fun fromName(name: String): ContractStatus = entries.firstOrNull { it.name == name } ?: NONE
    }
}

enum class PlotSoilType(val label: String, val growthBonus: Float) {
    NORMAL("普通耕地", 1.0f),
    FERTILE("肥沃黑土", 1.15f),
    GREENHOUSE("毛玻璃温室", 1.25f);

    companion object {
        fun fromName(name: String): PlotSoilType = entries.firstOrNull { it.name == name } ?: NORMAL
    }
}

data class SpriteRect(val x: Int, val y: Int, val w: Int, val h: Int)

data class CropDef(
    val id: String,
    val name: String,
    val tag: String,
    val description: String,
    val seedCostCoins: Int,
    val sellBaseCoins: Int,
    val goldenMultiplier: Float,
    val growDurationMinutes: Int,
    val isContract: Boolean = false,
    val contractCategories: Set<String> = emptySet(),
    val contractLimitCents: Long = 0L,
    val accentColorHex: Long,
    val iconRect: SpriteRect,
    val stageRects: List<SpriteRect> // 4 stages: 0=sprout, 1=young, 2=growing, 3=mature
)

object FarmCatalog {

    val crops: List<CropDef> = listOf(
        CropDef(
            id = "strawberry",
            name = "奶油草莓",
            tag = "省钱契约",
            description = "生长期间「饮品零食」支出 ≤ ¥15，成熟必出 2.4 倍金品草莓",
            seedCostCoins = 22,
            sellBaseCoins = 56,
            goldenMultiplier = 2.4f,
            growDurationMinutes = 360, // 6h
            isContract = true,
            contractCategories = setOf("饮品零食"),
            contractLimitCents = 1500L,
            accentColorHex = 0xFFE11D48,
            iconRect = SpriteRect(640, 320, 32, 32),
            stageRects = listOf(
                SpriteRect(640, 352, 32, 32),
                SpriteRect(640, 416, 32, 32),
                SpriteRect(640, 480, 32, 32),
                SpriteRect(640, 544, 32, 32)
            )
        ),
        CropDef(
            id = "corn",
            name = "烟火甜玉米",
            tag = "省钱契约",
            description = "生长期间「餐饮美食」支出 ≤ ¥45，达标收获 2.2 倍金品甜玉米",
            seedCostCoins = 26,
            sellBaseCoins = 66,
            goldenMultiplier = 2.2f,
            growDurationMinutes = 480, // 8h
            isContract = true,
            contractCategories = setOf("餐饮美食"),
            contractLimitCents = 4500L,
            accentColorHex = 0xFFD97706,
            iconRect = SpriteRect(992, 0, 32, 32),
            stageRects = listOf(
                SpriteRect(992, 32, 32, 32),
                SpriteRect(992, 64, 32, 64),
                SpriteRect(992, 128, 32, 64),
                SpriteRect(992, 192, 32, 64)
            )
        ),
        CropDef(
            id = "tomato",
            name = "阳光大番茄",
            tag = "省钱契约",
            description = "生长期间「日用购物/服饰美妆」≤ ¥80，克制剁手收获 2.3 倍金品",
            seedCostCoins = 28,
            sellBaseCoins = 72,
            goldenMultiplier = 2.3f,
            growDurationMinutes = 600, // 10h
            isContract = true,
            contractCategories = setOf("日用购物", "服饰美妆"),
            contractLimitCents = 8000L,
            accentColorHex = 0xFFDC2626,
            iconRect = SpriteRect(896, 320, 32, 32),
            stageRects = listOf(
                SpriteRect(896, 352, 32, 32),
                SpriteRect(896, 416, 32, 32),
                SpriteRect(896, 448, 32, 64),
                SpriteRect(896, 512, 32, 64)
            )
        ),
        CropDef(
            id = "carrot",
            name = "元气胡萝卜",
            tag = "速生作物",
            description = "3 小时快速成熟，清脆稳健，适合日常随手收菜攒币",
            seedCostCoins = 12,
            sellBaseCoins = 32,
            goldenMultiplier = 1.6f,
            growDurationMinutes = 180, // 3h
            accentColorHex = 0xFFEA580C,
            iconRect = SpriteRect(160, 0, 32, 32),
            stageRects = listOf(
                SpriteRect(160, 32, 32, 32),
                SpriteRect(160, 96, 32, 32),
                SpriteRect(160, 160, 32, 32),
                SpriteRect(160, 224, 32, 32)
            )
        ),
        CropDef(
            id = "cabbage",
            name = "清甜甘蓝",
            tag = "速生作物",
            description = "4 小时成熟，叶片饱满水灵，新手稳定周转之选",
            seedCostCoins = 16,
            sellBaseCoins = 42,
            goldenMultiplier = 1.7f,
            growDurationMinutes = 240, // 4h
            accentColorHex = 0xFF16A34A,
            iconRect = SpriteRect(192, 320, 32, 32),
            stageRects = listOf(
                SpriteRect(192, 352, 32, 32),
                SpriteRect(192, 416, 32, 32),
                SpriteRect(192, 480, 32, 32),
                SpriteRect(192, 544, 32, 32)
            )
        ),
        CropDef(
            id = "pepper",
            name = "脆甜彩椒",
            tag = "稳健收益",
            description = "7 小时成熟的高杆红椒，浇水后长势喜人",
            seedCostCoins = 20,
            sellBaseCoins = 54,
            goldenMultiplier = 1.8f,
            growDurationMinutes = 420, // 7h
            accentColorHex = 0xFFEF4444,
            iconRect = SpriteRect(608, 0, 32, 32),
            stageRects = listOf(
                SpriteRect(608, 32, 32, 32),
                SpriteRect(608, 96, 32, 32),
                SpriteRect(608, 128, 32, 64),
                SpriteRect(608, 192, 32, 64)
            )
        ),
        CropDef(
            id = "watermelon",
            name = "夏日西瓜",
            tag = "高产瓜果",
            description = "12 小时成熟的大西瓜，结余达标时售出格外划算",
            seedCostCoins = 32,
            sellBaseCoins = 88,
            goldenMultiplier = 2.0f,
            growDurationMinutes = 720, // 12h
            accentColorHex = 0xFF059669,
            iconRect = SpriteRect(736, 0, 32, 32),
            stageRects = listOf(
                SpriteRect(736, 32, 32, 32),
                SpriteRect(736, 96, 32, 32),
                SpriteRect(736, 160, 32, 32),
                SpriteRect(736, 224, 32, 32)
            )
        ),
        CropDef(
            id = "pumpkin",
            name = "黄金南瓜",
            tag = "佛系丰收",
            description = "18 小时慢养大南瓜，睡前种下、次日丰收高额丰收币",
            seedCostCoins = 38,
            sellBaseCoins = 108,
            goldenMultiplier = 2.1f,
            growDurationMinutes = 1080, // 18h
            accentColorHex = 0xFFF97316,
            iconRect = SpriteRect(864, 0, 32, 32),
            stageRects = listOf(
                SpriteRect(864, 32, 32, 32),
                SpriteRect(864, 96, 32, 32),
                SpriteRect(864, 160, 32, 32),
                SpriteRect(864, 224, 32, 32)
            )
        )
    )

    private val cropById: Map<String, CropDef> = crops.associateBy { it.id }

    fun findCrop(id: String?): CropDef? = if (id == null) null else cropById[id]

    /**
     * Sub-linear reward curve for budget surplus so users are rewarded for genuine frugality
     * without being able to game unlimited coins by setting an absurdly high daily budget.
     */
    fun computeSurplusCoins(savedCents: Long): Int {
        if (savedCents <= 0L) return 0
        val yuan = (savedCents / 100.0).coerceAtMost(200.0)
        return (10.0 + sqrt(yuan) * 5.2).roundToInt().coerceIn(12, 85)
    }

    /**
     * Wish Tree visual stage (0..4) derived from real saving progress ratio.
     */
    fun wishTreeStage(savedCents: Long, goalCents: Long): Int {
        val safeGoal = goalCents.coerceAtLeast(100L)
        val ratio = savedCents.toFloat() / safeGoal.toFloat()
        return when {
            ratio >= 0.95f -> 4
            ratio >= 0.70f -> 3
            ratio >= 0.45f -> 2
            ratio >= 0.20f -> 1
            else -> 0
        }
    }

    fun wishTreeStageTitle(stage: Int): String = when (stage.coerceIn(0, 4)) {
        0 -> "初生树苗"
        1 -> "抽枝成长"
        2 -> "绿荫繁茂"
        3 -> "樱花盛开"
        else -> "金橘满枝"
    }

    val wishTreeRects: List<SpriteRect> = listOf(
        SpriteRect(28, 451, 39, 60),    // Stage 0: Oak sapling
        SpriteRect(20, 313, 50, 71),    // Stage 1: Young oak
        SpriteRect(11, 155, 71, 101),   // Stage 2: Lush leafy oak
        SpriteRect(292, 2054, 83, 122), // Stage 3: Full fruited oak
        SpriteRect(388, 2054, 83, 122)  // Stage 4: Heavy ripe golden citrus oak
    )
}
