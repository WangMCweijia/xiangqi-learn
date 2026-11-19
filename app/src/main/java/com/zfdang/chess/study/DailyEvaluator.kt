package com.zfdang.chess.study

/**
 * 每日棋力评估。
 *
 * 用户不想每次都重新测评定级，所以每天练习结束后用当天的答题正确率
 * 与之前几天的基准比较，直接给出"进步 / 持平 / 退步"的结论。
 *
 * 规则（保守优先，样本不足不下结论）：
 * - 取最近一个练习日（今天数据够了就用今天，否则用上一个练习日）
 * - 当天至少答 [MIN_DAY_SAMPLES] 题才评估
 * - 基准 = 该日之前最多 [BASELINE_DAYS] 天的合计正确率，至少 [BASELINE_MIN_SAMPLES] 题
 * - 正确率变化 ≥ [TREND_DELTA] 算进步，≤ -[TREND_DELTA] 算退步，其余持平
 * - 实战胜率只作为说明补充，不单独改变结论
 */
object DailyEvaluator {

    const val MIN_DAY_SAMPLES = 5
    const val BASELINE_DAYS = 7
    const val BASELINE_MIN_SAMPLES = 10
    const val TREND_DELTA = 0.08

    data class Result(
        val trend: TrainingTrend,
        /** 被评估的那一天（epochDay）。 */
        val day: Long,
        val answered: Int,
        val correct: Int,
        val accuracy: Double?,
        val baselineAccuracy: Double?,
        val games: Int,
        val winRate: Double?,
        /** 直接展示给用户的一句话。 */
        val message: String,
    )

    fun evaluate(state: ProgressState, today: Long): Result {
        val todayStat = state.dailyLog.lastOrNull { it.day == today }
        val lastCompleted = state.dailyLog.filter { it.day < today }.maxByOrNull { it.day }
        val target = when {
            todayStat != null && todayStat.answered >= MIN_DAY_SAMPLES -> todayStat
            lastCompleted != null -> lastCompleted
            else -> todayStat
        }

        if (target == null || target.answered < MIN_DAY_SAMPLES) {
            return Result(
                trend = TrainingTrend.UNKNOWN,
                day = target?.day ?: today,
                answered = target?.answered ?: 0,
                correct = target?.correct ?: 0,
                accuracy = target?.accuracy(),
                baselineAccuracy = null,
                games = target?.games ?: 0,
                winRate = target?.winRate(),
                message = "还没有足够的练习数据。每天做几道题，第二天就会自动给出棋力评估。",
            )
        }

        val prior = state.dailyLog.filter { it.day < target.day }.takeLast(BASELINE_DAYS)
        val priorAnswered = prior.sumOf { it.answered }
        val priorCorrect = prior.sumOf { it.correct }
        val baseline = if (priorAnswered >= BASELINE_MIN_SAMPLES) {
            priorCorrect.toDouble() / priorAnswered
        } else {
            null
        }

        val accuracy = target.accuracy() ?: 0.0
        val delta = baseline?.let { accuracy - it }
        val trend = when {
            delta == null -> TrainingTrend.UNKNOWN
            delta >= TREND_DELTA -> TrainingTrend.IMPROVING
            delta <= -TREND_DELTA -> TrainingTrend.DECLINING
            else -> TrainingTrend.STEADY
        }

        val dayLabel = if (target.day == today) "今天" else "上次练习"
        val accPct = (accuracy * 100).toInt()
        val baselinePct = baseline?.let { (it * 100).toInt() } ?: 0
        val deltaPct = delta?.let { kotlin.math.abs(it * 100).toInt() } ?: 0
        val gameNote = target.winRate()?.let {
            "；实战 ${target.games} 盘，得分率 ${(it * 100).toInt()}%"
        } ?: ""

        val message = when {
            delta == null -> "${dayLabel}做了 ${target.answered} 题，正确率 $accPct%$gameNote。" +
                "再积累几次练习（基准至少 $BASELINE_MIN_SAMPLES 题）就能判断棋力涨跌。"
            trend == TrainingTrend.IMPROVING -> "${dayLabel}做了 ${target.answered} 题，正确率 $accPct%$gameNote，" +
                "比之前 $baselinePct% 高 $deltaPct 个百分点 —— 棋力在进步，训练会相应提高难度。"
            trend == TrainingTrend.DECLINING -> "${dayLabel}做了 ${target.answered} 题，正确率 $accPct%$gameNote，" +
                "比之前 $baselinePct% 低 $deltaPct 个百分点 —— 状态有回落，训练会先巩固基础。"
            else -> "${dayLabel}做了 ${target.answered} 题，正确率 $accPct%$gameNote，" +
                "与之前 $baselinePct% 基本持平 —— 保持当前节奏即可。"
        }

        return Result(
            trend = trend,
            day = target.day,
            answered = target.answered,
            correct = target.correct,
            accuracy = accuracy,
            baselineAccuracy = baseline,
            games = target.games,
            winRate = target.winRate(),
            message = message,
        )
    }
}
