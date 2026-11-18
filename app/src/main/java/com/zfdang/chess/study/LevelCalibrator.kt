package com.zfdang.chess.study

/**
 * 等级自动校准。
 *
 * 用户的核心要求是「配方按实时水平调整」。但如果等级只能靠测评/自报来改，
 * 定完就永远不动了，配方也就固定了 —— 所以必须有这条自动校准通道。
 *
 * 规则（保守优先，宁可不调也不要乱跳）：
 * - 滚动窗口合计不足 [MIN_SAMPLES] 题时不动（样本太小的波动不算数）
 * - 正确率 ≥ [PROMOTE_ACCURACY] 升一档；≤ [DEMOTE_ACCURACY] 降一档
 * - 实战胜率一票否决：胜率 < 30% 时题目做得再好也不升（防「刷题升档、上桌挨打」）；
 *   胜率 > 70% 时题目暂时不顺也不降
 * - 每天最多调一次（[ProgressTracker.allowLevelChange] 守门）
 * - 等级夹在 1–9
 */
object LevelCalibrator {

    const val MIN_SAMPLES = 12
    const val PROMOTE_ACCURACY = 0.85
    const val DEMOTE_ACCURACY = 0.45
    const val WIN_RATE_VETO_PROMOTE = 0.30
    const val WIN_RATE_VETO_DEMOTE = 0.70

    /** 校准结果；null = 今天不该动（样本不足 / 波动在区间内 / 已被胜率否决 / 今天已调过）。 */
    data class Result(val newLevel: Int, val delta: Int, val reason: String)

    fun calibrate(state: ProgressState, currentLevel: Int, epochDay: Long): Result? {
        if (currentLevel <= 0) return null

        val answers = StudyModule.values()
            .filter { it != StudyModule.PLAY }
            .flatMap { state.recentAnswers[it].orEmpty() }
        if (answers.size < MIN_SAMPLES) return null

        val accuracy = answers.count { it }.toDouble() / answers.size
        val dir = when {
            accuracy >= PROMOTE_ACCURACY -> 1
            accuracy <= DEMOTE_ACCURACY -> -1
            else -> 0
        }
        if (dir == 0) return null

        val winRate = state.winRateLast10()
        if (dir > 0 && winRate != null && winRate < WIN_RATE_VETO_PROMOTE) return null
        if (dir < 0 && winRate != null && winRate > WIN_RATE_VETO_DEMOTE) return null

        if (ProgressTracker.allowLevelChange(state, epochDay, dir) == 0) return null

        val target = (currentLevel + dir).coerceIn(LevelModel.MIN_LEVEL, LevelModel.MAX_LEVEL)
        if (target == currentLevel) return null

        val pct = (accuracy * 100).toInt()
        val reason = if (dir > 0) {
            "近 ${answers.size} 题正确率 $pct%，等级上调到 ${LevelModel.title(target)}"
        } else {
            "近 ${answers.size} 题正确率仅 $pct%，等级下调到 ${LevelModel.title(target)}"
        }
        return Result(target, dir, reason)
    }
}
