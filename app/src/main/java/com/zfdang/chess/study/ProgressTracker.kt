package com.zfdang.chess.study

/**
 * 一道错题：题号 + 下次到期日 + 当前复习阶段（0→1 天，1→3 天，2→7 天）。
 */
data class ReviewItem(
    val puzzleId: String,
    val dueDay: Long,
    val stage: Int = 0,
    /** 属于哪个模块：错题本要能按「杀法 / 少子力 / 多子力 / 开局」分组重做。 */
    val module: StudyModule = StudyModule.MATE,
)

data class ProgressState(
    /** 各模块最近答题结果（true=对），用于滚动窗口。 */
    val recentAnswers: Map<StudyModule, List<Boolean>> = emptyMap(),
    /** 错题队列：记住题号，复习时才能把原题重新摆出来，而不是只显示一个数字。 */
    val reviewQueue: List<ReviewItem> = emptyList(),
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

    /**
     * 学习进度追踪（纯逻辑，持久化由 StudyStore 负责）。
     *
     * - 模块滚动正确率：窗口 20 题
     * - 错题间隔复习：1/3/7 天（简化 SM-2，全对毕业）
     * - 实战胜率：滚动 10 盘
     * - 防震荡：等级每天最多单向调整一次
     */

    private const val WINDOW = 20
    private val REVIEW_INTERVALS = longArrayOf(1, 3, 7)

    fun recordAnswer(
        state: ProgressState,
        module: StudyModule,
        correct: Boolean,
        epochDay: Long,
        puzzleId: String? = null,
    ): ProgressState {
        val list = (state.recentAnswers[module] ?: emptyList()) + correct
        val trimmed = list.takeLast(WINDOW)
        val queue = state.reviewQueue.toMutableList()
        if (!correct && puzzleId != null) {
            // 同一题再次做错：重置到第一阶段，避免队列里堆叠同一题号。
            queue.removeAll { it.puzzleId == puzzleId }
            queue.add(ReviewItem(puzzleId, epochDay + REVIEW_INTERVALS[0], stage = 0, module = module))
        }
        return state.copy(recentAnswers = state.recentAnswers + (module to trimmed), reviewQueue = queue)
    }

    /**
     * 错题复习完成：逐题结算。
     * 做对毕业；做错推进到下一段间隔（1→3→7 天，最后一段之后停在 7 天）。
     * 未出现在 [results] 里的题（中途退出）保持原状，不作废。
     */
    fun settleReview(state: ProgressState, epochDay: Long, results: List<Pair<String, Boolean>>): ProgressState {
        if (results.isEmpty()) return state
        val queue = state.reviewQueue.toMutableList()
        for ((puzzleId, correct) in results) {
            val idx = queue.indexOfFirst { it.puzzleId == puzzleId }
            if (idx < 0) continue
            val item = queue[idx]
            if (correct) {
                queue.removeAt(idx)
            } else {
                val nextStage = (item.stage + 1).coerceAtMost(REVIEW_INTERVALS.size - 1)
                queue[idx] = item.copy(dueDay = epochDay + REVIEW_INTERVALS[nextStage], stage = nextStage)
            }
        }
        return state.copy(reviewQueue = queue)
    }

    /** 今日到期错题数。 */
    fun dueReviews(state: ProgressState, epochDay: Long): Int =
        state.reviewQueue.count { it.dueDay <= epochDay }

    /** 今日到期错题（按到期日排序），用于"错题重做"取题。 */
    fun dueReviewItems(state: ProgressState, epochDay: Long): List<ReviewItem> =
        state.reviewQueue.filter { it.dueDay <= epochDay }.sortedBy { it.dueDay }

    /** 错题本全量条目（含未到期），按到期日排序 —— 错题本要能看到"我错了哪些题"。 */
    fun allReviewItems(state: ProgressState): List<ReviewItem> =
        state.reviewQueue.sortedBy { it.dueDay }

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
