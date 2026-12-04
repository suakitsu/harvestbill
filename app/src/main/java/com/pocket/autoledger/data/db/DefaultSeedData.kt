package com.pocket.autoledger.data.db

import com.pocket.autoledger.data.model.RuleMatchMode
import com.pocket.autoledger.data.model.RuleSource
import com.pocket.autoledger.data.model.TransactionType

object DefaultSeedData {

    fun defaultCategories(): List<CategoryEntity> = listOf(
        // 支出分类
        CategoryEntity(name = "餐饮美食", type = TransactionType.EXPENSE.name, iconKey = "restaurant", colorHex = 0xFFEF6C00, sortOrder = 1),
        CategoryEntity(name = "饮品零食", type = TransactionType.EXPENSE.name, iconKey = "coffee", colorHex = 0xFF8D6E63, sortOrder = 2),
        CategoryEntity(name = "交通出行", type = TransactionType.EXPENSE.name, iconKey = "directions_car", colorHex = 0xFF1976D2, sortOrder = 3),
        CategoryEntity(name = "日用购物", type = TransactionType.EXPENSE.name, iconKey = "shopping_bag", colorHex = 0xFF00897B, sortOrder = 4),
        CategoryEntity(name = "服饰美妆", type = TransactionType.EXPENSE.name, iconKey = "checkroom", colorHex = 0xFFD81B60, sortOrder = 5),
        CategoryEntity(name = "居家水电", type = TransactionType.EXPENSE.name, iconKey = "home", colorHex = 0xFF5E35B1, sortOrder = 6),
        CategoryEntity(name = "通讯网络", type = TransactionType.EXPENSE.name, iconKey = "wifi", colorHex = 0xFF0288D1, sortOrder = 7),
        CategoryEntity(name = "娱乐休闲", type = TransactionType.EXPENSE.name, iconKey = "sports_esports", colorHex = 0xFF7B1FA2, sortOrder = 8),
        CategoryEntity(name = "医疗健康", type = TransactionType.EXPENSE.name, iconKey = "local_hospital", colorHex = 0xFFE53935, sortOrder = 9),
        CategoryEntity(name = "教育学习", type = TransactionType.EXPENSE.name, iconKey = "school", colorHex = 0xFF3949AB, sortOrder = 10),
        CategoryEntity(name = "人情红包", type = TransactionType.EXPENSE.name, iconKey = "card_giftcard", colorHex = 0xFFF4511E, sortOrder = 11),
        CategoryEntity(name = "其他支出", type = TransactionType.EXPENSE.name, iconKey = "more_horiz", colorHex = 0xFF546E7A, sortOrder = 99),

        // 收入分类
        CategoryEntity(name = "工资薪酬", type = TransactionType.INCOME.name, iconKey = "payments", colorHex = 0xFF2E7D32, sortOrder = 1),
        CategoryEntity(name = "红包收款", type = TransactionType.INCOME.name, iconKey = "redeem", colorHex = 0xFFE53935, sortOrder = 2),
        CategoryEntity(name = "退款报销", type = TransactionType.INCOME.name, iconKey = "replay", colorHex = 0xFF00897B, sortOrder = 3),
        CategoryEntity(name = "理财收益", type = TransactionType.INCOME.name, iconKey = "trending_up", colorHex = 0xFFF9A825, sortOrder = 4),
        CategoryEntity(name = "兼职副业", type = TransactionType.INCOME.name, iconKey = "work", colorHex = 0xFF1565C0, sortOrder = 5),
        CategoryEntity(name = "其他收入", type = TransactionType.INCOME.name, iconKey = "more_horiz", colorHex = 0xFF546E7A, sortOrder = 99),

        // 其他分类（转账/借贷/其他）
        CategoryEntity(name = "转账划转", type = TransactionType.TRANSFER.name, iconKey = "swap_horiz", colorHex = 0xFF455A64, sortOrder = 1),
        CategoryEntity(name = "还款借贷", type = TransactionType.TRANSFER.name, iconKey = "payments", colorHex = 0xFF5C6BC0, sortOrder = 2),
        CategoryEntity(name = "其他记录", type = TransactionType.TRANSFER.name, iconKey = "more_horiz", colorHex = 0xFF78909C, sortOrder = 99)
    )

    private val expenseKeywordGroups: Map<String, List<String>> = mapOf(
        "餐饮美食" to listOf(
            "美团外卖", "饿了么", "美团", "大众点评", "肯德基", "KFC", "麦当劳", "汉堡王", "必胜客",
            "海底捞", "沙县", "兰州拉面", "牛肉面", "麻辣烫", "杨国福", "张亮", "米村拌饭", "老乡鸡",
            "大米先生", "乡村基", "真功夫", "吉野家", "味千", "西贝", "太二", "外婆家", "绿茶餐厅",
            "烧烤", "火锅", "烤肉", "饺子", "包子", "快餐", "食堂", "餐厅", "饭店", "小炒", "盖浇饭",
            "烤鱼", "冒菜", "螺蛳粉", "米粉", "面馆", "粥店", "餐饮", "美食", "煎饼", "炸鸡", "华莱士",
            "塔斯汀", "达美乐", "萨莉亚", "袁记云饺", "紫燕百味鸡", "绝味", "周黑鸭", "煌上煌"
        ),
        "饮品零食" to listOf(
            "瑞幸", "luckin", "星巴克", "Starbucks", "库迪", "Manner", "M Stand", "挪瓦", "幸运咖",
            "蜜雪冰城", "喜茶", "奈雪", "霸王茶姬", "茶百道", "古茗", "沪上阿姨", "一点点", "CoCo",
            "书亦烧仙草", "茶颜悦色", "爷爷不泡茶", "益禾堂", "奶茶", "咖啡", "甜品", "烘焙", "面包",
            "好利来", "鲍师傅", "泸溪河", "桃李", "良品铺子", "三只松鼠", "来伊份", "零食很忙", "赵一鸣",
            "水果", "百果园", "鲜丰水果", "切果NOW", "冰淇淋", "DQ", "哈根达斯"
        ),
        "交通出行" to listOf(
            "滴滴", "花小猪", "高德打车", "曹操出行", "T3出行", "享道出行", "如祺出行", "哈啰", "青桔",
            "美团单车", "摩拜", "12306", "铁路", "高铁", "火车", "地铁", "公交", "通卡", "一卡通",
            "羊城通", "深圳通", "北京公交", "上海交通", "停车", "ETC", "高速", "中石化", "中石油",
            "中国石化", "中国石油", "壳牌", "加油", "充电桩", "特来电", "星星充电", "国家电网充电",
            "携程", "去哪儿", "飞猪", "同程", "航旅", "航空", "机场", "出租车", "打车", "顺风车"
        ),
        "日用购物" to listOf(
            "淘宝", "天猫", "京东", "拼多多", "抖音电商", "得物", "唯品会", "闲鱼", "小红书",
            "盒马", "山姆", "胖东来", "沃尔玛", "大润发", "永辉", "华润万家", "物美", "联华", "奥乐齐",
            "叮咚买菜", "小象超市", "多多买菜", "美团优选", "朴朴超市",
            "全家", "FamilyMart", "罗森", "LAWSON", "7-11", "7Eleven", "美宜佳", "便利蜂", "今日便利",
            "名创优品", "MINISO", "无印良品", "MUJI", "宜家", "IKEA", "迪卡侬", "屈臣氏", "超市",
            "便利店", "百货", "菜市场", "生鲜", "顺丰", "菜鸟", "中通", "圆通", "韵达", "申通", "京东快递",
            "丰巢", "快递"
        ),
        "服饰美妆" to listOf(
            "优衣库", "UNIQLO", "ZARA", "H&M", "UR", "耐克", "Nike", "阿迪达斯", "Adidas", "安踏",
            "李宁", "波司登", "海澜之家", "太平鸟", "丝芙兰", "Sephora", "完美日记", "花西子",
            "理发", "美发", "造型", "美甲", "洗鞋", "干洗", "服装", "鞋城"
        ),
        "居家水电" to listOf(
            "国家电网", "南方电网", "电费", "水费", "水务", "燃气", "煤气", "天然气", "热力", "暖气",
            "物业", "房租", "自如", "贝壳", "链家", "生活缴费", "家政", "保洁", "维修", "五金"
        ),
        "通讯网络" to listOf(
            "中国移动", "中国联通", "中国电信", "中国广电", "话费", "流量", "宽带", "充值中心",
            "iCloud", "Apple", "Google", "云存储", "百度网盘", "夸克网盘", "阿里云", "腾讯云", "Cloudflare"
        ),
        "娱乐休闲" to listOf(
            "猫眼", "淘票票", "万达影城", "影院", "电影", "大麦", "演出", "演唱会", "KTV", "网吧", "网咖",
            "台球", "剧本杀", "密室", "游乐场", "迪士尼", "环球影城", "门票", "景区",
            "腾讯视频", "爱奇艺", "优酷", "芒果TV", "哔哩哔哩", "B站", "bilibili", "网易云音乐", "QQ音乐",
            "酷狗", "喜马拉雅", "知乎", "微博会员", "QQ会员", "Steam", "PlayStation", "Nintendo",
            "米哈游", "腾讯游戏", "网易游戏", "点券", "健身", "Keep", "游泳", "羽毛球"
        ),
        "医疗健康" to listOf(
            "医院", "诊所", "卫生院", "社区卫生", "口腔", "牙科", "眼科", "体检", "美年大健康", "爱康国宾",
            "大药房", "药店", "药房", "老百姓大药房", "益丰", "一心堂", "大参林", "海王星辰", "国大药房",
            "叮当快药", "阿里健康", "京东健康", "挂号", "医保"
        ),
        "教育学习" to listOf(
            "书店", "新华书店", "当当", "微信读书", "得到", "极客时间", "慕课", "多邻国", "打印", "复印",
            "文具", "晨光", "培训", "报名费", "考试", "学费", "教辅"
        ),
        "人情红包" to listOf(
            "微信红包", "支付宝红包", "QQ红包", "发QQ红包", "发微信红包", "发支付宝红包",
            "发红包", "群收款", "AA收款", "礼金", "鲜花", "花店", "蛋糕"
        )
    )

    private val incomeKeywordGroups: Map<String, List<String>> = mapOf(
        "工资薪酬" to listOf("工资", "薪资", "发薪", "奖金", "年终奖", "绩效"),
        "红包收款" to listOf("红包", "QQ红包收款", "支付宝红包收款", "二维码收款", "收款助手", "转账收款", "已存入零钱", "已存入余额"),
        "退款报销" to listOf("退款", "退货", "原路退回", "报销", "赔付", "理赔", "返现"),
        "理财收益" to listOf("余额宝收益", "零钱通收益", "利息", "分红", "基金赎回", "理财")
    )

    fun buildDefaultRules(categories: List<CategoryEntity>): List<MerchantRuleEntity> {
        val catMap = categories.associateBy { "${it.type}:${it.name}" }
        val rules = mutableListOf<MerchantRuleEntity>()

        expenseKeywordGroups.forEach { (catName, keywords) ->
            val cat = catMap["${TransactionType.EXPENSE.name}:$catName"] ?: return@forEach
            keywords.forEach { kw ->
                rules += MerchantRuleEntity(
                    keyword = kw,
                    matchMode = RuleMatchMode.CONTAINS_KEYWORD.name,
                    categoryId = cat.id,
                    categoryName = cat.name,
                    transactionType = TransactionType.EXPENSE.name,
                    priority = 50,
                    source = RuleSource.BUILTIN.name
                )
            }
        }

        incomeKeywordGroups.forEach { (catName, keywords) ->
            val cat = catMap["${TransactionType.INCOME.name}:$catName"] ?: return@forEach
            keywords.forEach { kw ->
                rules += MerchantRuleEntity(
                    keyword = kw,
                    matchMode = RuleMatchMode.CONTAINS_KEYWORD.name,
                    categoryId = cat.id,
                    categoryName = cat.name,
                    transactionType = TransactionType.INCOME.name,
                    priority = 50,
                    source = RuleSource.BUILTIN.name
                )
            }
        }

        return rules
    }
}
