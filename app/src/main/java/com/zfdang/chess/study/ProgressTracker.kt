package com.zfdang.chess.study

import kotlin.math.max

/**
 * 学习进度追踪（纯逻辑，持久化由 StudyStore 负责）。
 *
 * - 模块滚动正确率：窗口 20 题
 * - 错题间隔复习：1/3/7 天（简化 SM-2，全对毕业）
 * - 实战胜率：滚动 10 盘
 * - 防震荡：等级每天最多单向调整一次
 */
data class ProgressState(
    /** 各模块最近答题结果（true=对），用于滚动窗口。 */
    val recentAnswers: Map<StudyModule, List<Boolean>> = emptyMap(),
    /** 错题队列：到期日（epochDay）→ 剩余题数。 */
    val reviewQueue: Map<Long, Int> = emptyMap(),
    /** 实战最近 10 盘（1.0 胜 / 0.5 和 / 0.0 负）。 */
    val recentGames: List<Double> = emptyList(),
    /** 最近一次等级调整的 epochDay 与方向。 */
    val lastLevelChangeDay: Long = -1,
    val lastLevelChangeDir: Int = 0,
) {
    fun errorRate(module: StudyModule): Double? {
        val list = recentAnswers[module] ?: return null
        if (list.isEmpty()) return null
        return list.count { !it }.toDouble() / list.size
    }

    fun winRateLast10(): Double? =
        if (recentGames.isEmpty()) null else recentGames.takeLast(10).average()
}

object ProgressTracker {

    private const val WINDOW = 20
    private val REVIEW_INTERVALS = longArrayOf(1, 3, 7)

    fun recordAnswer(
        state: ProgressState,
        module: StudyModule,
        correct: Boolean,
        epochDay: Long,
    ): ProgressState {
        val list = (state.recentAnswers[module] ?: emptyList()) + correct
        val trimmed = list.takeLast(WINDOW)
        val queue = state.reviewQueue.toMutableMap()
        if (!correct) queue[epochDay + REVIEW_INTERVALS[0]] = (queue[epochDay + REVIEW_INTERVALS[0]] ?: 0) + 1
        return state.copy(recentAnswers = state.recentAnswers + (module to trimmed), reviewQueue = queue)
    }

    /** 错题复习完成：毕业或进入下一段间隔。 */
    fun settleReview(state: ProgressState, epochDay: Long, count: Int, allCorrect: Boolean): ProgressState {
        val queue = state.reviewQueue.toMutableMap()
        val remaining = (queue[epochDay] ?: 0) - count
        if (remaining > 0) queue[epochDay] = remaining else queue.remove(epochDay)
        if (!allCorrect) {
            // 未全对 → 按当前所处间隔推入下一段（最短 3 天）。
            val next = epochDay + max(REVIEW_INTERVALS[1], REVIEW_INTERVALS.last())
            queue[next] = (queue[next] ?: 0) + count
        }
        return state.copy(reviewQueue = queue)
    }

    /** 今日到期错题数。 */
    fun dueReviews(state: ProgressState, epochDay: Long): Int =
        state.reviewQueue.filter { it.key <= epochDay }.values.sum()

    fun recordGame(state: ProgressState, result: Double): ProgressState =
        state.copy(recentGames = (state.recentGames + result).takeLast(10))

    /**
     * 等级调整守门：每天最多调整一次（无论方向）。
     * @param direction 建议方向（+1/-1）
     * @return 实际允许的方向（0 = 今天已调整过）
     */
    fun allowLevelChange(state: ProgressState, epochDay: Long, direction: Int): Int {
        if (direction == 0) return 0
        if (state.lastLevelChangeDay == epochDay) return 0
        return direction
    }

    /** 记录一次实际的等级调整，供次日守门判断。 */
    fun noteLevelChange(state: ProgressState, epochDay: Long, direction: Int): ProgressState =
        state.copy(lastLevelChangeDay = epochDay, lastLevelChangeDir = direction)
}
