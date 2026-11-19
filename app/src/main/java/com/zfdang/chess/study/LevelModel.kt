package com.zfdang.chess.study

/**
 * 等级模型：内部 1–9 级，映射棋协业余称号。
 *
 * 定级按"最高解出到几连杀"取证，而不是答对几道就给几分：
 * 旧版只考一至三步杀，几乎人人都能全对，结果普遍定到 8–9 级，准确度极低。
 */
object LevelModel {

    /** 内部等级描述，index = level-1。 */
    private val LEVEL_TITLES = listOf(
        "入门", "初级", "初中级", "业四", "业三", "业二", "业一", "候补棋协大师", "棋协大师",
    )

    const val MIN_LEVEL = 1
    const val MAX_LEVEL = 9

    fun title(level: Int): String =
        LEVEL_TITLES[level.coerceIn(MIN_LEVEL, MAX_LEVEL) - 1]

    /**
     * 首次测评定级：按难度阶梯取证。
     *
     * 测评卷：一步杀×1、二步杀×2、三步杀×2、四步杀×2、五步杀×2，另加 1 道开局常识。
     * 规则只看"哪一档真的解出来了"，不因总用时快就白送一级：
     * - 一步杀都解不出 → 1；只会一步杀 → 2；只会一、二步杀 → 3；依此类推
     * - 四步杀解出 1 道 → 5；四步杀 2 道但五步杀全灭 → 6；四步杀 2 道 + 五步杀 1 道 → 7
     * - 四步杀 2 道 + 五步杀 2 道 → 8；再答对开局常识 → 9
     *
     * @param mate 每题（连杀步数, 是否答对）
     * @param openingCorrect 开局常识答对数
     * @param openingTotal 开局常识题数（0 = 本次不考）
     */
    fun levelFromAssessment(
        mate: List<Pair<Int, Boolean>>,
        openingCorrect: Int = 0,
        openingTotal: Int = 0,
    ): Int {
        if (mate.isEmpty()) return MIN_LEVEL
        fun solved(steps: Int): Int = mate.count { it.first == steps && it.second }
        val s1 = solved(1)
        val s2 = solved(2)
        val s3 = solved(3)
        val s4 = solved(4)
        val s5 = solved(5)
        val openingOk = openingTotal > 0 && openingCorrect >= openingTotal
        return when {
            s1 == 0 -> 1
            s2 == 0 -> 2
            s3 == 0 -> 3
            s4 == 0 -> 4
            // 五步杀解出两道：即使四步杀只对一道，也说明计算力到位
            s5 >= 2 -> if (openingOk) MAX_LEVEL else 8
            s5 == 1 -> if (s4 >= 2) 7 else 5
            else -> if (s4 >= 2) 6 else 5
        }
    }

    /**
     * 校准测试（自报等级后）：结果显著偏离自报档 ±1 以上时才修正，否则尊重自报。
     *
     * @param claimedLevel 用户自报等级
     * @param score        校准测试得分（0.0–1.0 正确率）
     */
    fun calibrate(claimedLevel: Int, score: Double): Int {
        val expectedLow = 0.30
        val expectedHigh = 0.85
        return when {
            score < expectedLow -> (claimedLevel - 1).coerceAtLeast(MIN_LEVEL)
            score > expectedHigh -> (claimedLevel + 1).coerceAtMost(MAX_LEVEL)
            else -> claimedLevel
        }
    }
}
