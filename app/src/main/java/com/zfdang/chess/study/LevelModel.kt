package com.zfdang.chess.study

/**
 * 等级模型：内部 1–9 级，映射棋协业余称号。
 *
 * 测评按"正确题数 + 用时"打分，映射到等级；支持自报等级 + 校准测试微调。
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
     * 首次测评定级。
     *
     * 计分：杀法 7 题各 2 分、残局判断 2 题各 2 分、开局常识 1 题 2 分，满分 20。
     * 全对（20 分）= 候补大师档（8 级）；5 分钟内完成且接近满分再 +1（封顶 9 级棋协大师）。
     *
     * @param mateCorrect    杀法题正确数（共 7：一步杀×3、二步杀×2、三步杀×2）
     * @param endgameCorrect 残局判断正确数（共 2）
     * @param openingCorrect 开局常识正确数（共 1）
     * @param secondsUsed    总用时（秒）
     */
    fun levelFromAssessment(
        mateCorrect: Int,
        endgameCorrect: Int,
        openingCorrect: Int,
        secondsUsed: Int,
    ): Int {
        val score = (mateCorrect + endgameCorrect + openingCorrect) * 2.0
        return scoreToLevel(score, secondsUsed)
    }

    /**
     * 按实际出题量比例化的定级（部分模块题库未接入时使用）。
     * 得分 = (答对数 / 实际出题数) × 20，保证只测杀法+开局时满分仍可达 20。
     */
    fun levelFromAssessmentScaled(
        correctTotal: Int,
        administeredTotal: Int,
        secondsUsed: Int,
    ): Int {
        if (administeredTotal <= 0) return 1
        val score = correctTotal * 20.0 / administeredTotal
        return scoreToLevel(score, secondsUsed)
    }

    private fun scoreToLevel(score: Double, secondsUsed: Int): Int {
        val base = when {
            score < 3.0 -> 1
            score < 6.0 -> 2
            score < 9.0 -> 3
            score < 12.0 -> 4
            score < 14.5 -> 5
            score < 16.5 -> 6
            score < 18.5 -> 7
            else -> 8
        }
        // 用时修正：接近满分且快速完成者上调一级。
        val fast = secondsUsed in 1..300
        return if (fast && score >= 16.5 && base < MAX_LEVEL) base + 1 else base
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
