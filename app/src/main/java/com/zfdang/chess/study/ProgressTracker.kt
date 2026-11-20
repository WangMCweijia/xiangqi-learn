package com.zfdang.chess.study

/**
 * 一道错题：题号 + 下次到期日 + 当前复习阶段（0→1 天，1→3 天，2→7 天）。
 */
data class ReviewItem(
    val puzzleId: String,
    val dueDay: Long,
    val stage: Int = 0,
    /** 属于哪个模块：错题本要能按「杀法 / 中局战术 / 实用残局 / 开局」分组重做。 */
    val module: StudyModule = StudyModule.MATE,
)

/**
 * 长期错题记录：只统计"这道题历史上错了多少次"，答对也不删除。
 *
 * 与 [ProgressState.reviewQueue] 分工不同：
 * - reviewQueue 决定"什么时候再练"，答对就毕业；
 * - wrongBook 决定"哪些题最该多练"，按错误次数长期排序，两者互不影响。
 */
data class WrongItem(
    val puzzleId: String,
    val module: StudyModule = StudyModule.MATE,
    val wrongCount: Int = 1,
    val lastWrongDay: Long = 0,
)

/**
 * 一次棋力（等级）变化。用户要的是"什么时候是多少、什么时候变成多少"的时间线，
 * 所以每次等级真正变化都追加一条，带来源（测评 / 自报 / 自动校准）和日期。
 */
data class LevelChange(
    val day: Long,
    val level: Int,
    /** 变更前的等级；0 表示首次定级。 */
    val previous: Int = 0,
    /** 来源：测评 / 自报 / 自动校准。 */
    val source: String = "",
    val note: String = "",
)

/** 某个模块 / 技能在一天里的答题数与答对数。 */
data class DayCount(val answered: Int = 0, val correct: Int = 0) {
    val accuracy: Double? get() = if (answered == 0) null else correct.toDouble() / answered

    fun plus(correct: Boolean): DayCount =
        DayCount(answered + 1, this.correct + if (correct) 1 else 0)
}

/** 单日练习统计：用于"每天给一次棋力评估"，不用每次重新测评。 */
data class DailyStat(
    val day: Long,
    val answered: Int = 0,
    val correct: Int = 0,
    val games: Int = 0,
    /** 实战得分累加（胜 1 / 和 0.5 / 负 0）。 */
    val score: Double = 0.0,
    /** 今日各模块答题数 / 答对数（key = StudyModule.name），用于诊断今日完成率。 */
    val modules: Map<String, DayCount> = emptyMap(),
    /** 今日各技能答题数 / 答对数（key = CourseSkill.id），精确到知识点。 */
    val skills: Map<String, DayCount> = emptyMap(),
) {
    fun accuracy(): Double? = if (answered == 0) null else correct.toDouble() / answered
    fun winRate(): Double? = if (games == 0) null else score / games

    fun module(module: StudyModule): DayCount? = modules[module.name]

    fun skill(skillId: String): DayCount? = skills[skillId]
}

/** 单项技能的答题记录：最近若干题的滚动结果 + 练过的日期（用于"至少练过两天"）。 */
data class SkillLog(
    val recent: List<Boolean> = emptyList(),
    val days: List<Long> = emptyList(),
) {
    val answered: Int get() = recent.size
    val accuracy: Double? get() = if (recent.isEmpty()) null else recent.count { it }.toDouble() / recent.size
}

/**
 * 技能达标判定（P2 硬门槛）：近 10 题正确率 ≥80%，且覆盖 ≥2 个练习日。
 *
 * 只看最近 10 题，不拿历史成绩充数；两个练习日是为了排除"一天里反复重做同一批题"造成的假熟练。
 */
object SkillMastery {
    const val WINDOW = 10
    const val PASS_ACCURACY = 0.8
    const val MIN_DAYS = 2

    fun isMastered(log: SkillLog?): Boolean {
        if (log == null || log.recent.size < WINDOW) return false
        val rate = log.recent.count { it }.toDouble() / log.recent.size
        return rate >= PASS_ACCURACY && log.days.size >= MIN_DAYS
    }
}

data class ProgressState(
    /** 各模块最近答题结果（true=对），用于滚动窗口。 */
    val recentAnswers: Map<StudyModule, List<Boolean>> = emptyMap(),
    /** 逐技能答题记录（课程技能 ID → 最近结果与练习日），用于晋级门槛。 */
    val skills: Map<String, SkillLog> = emptyMap(),
    /** 错题队列：记住题号，复习时才能把原题重新摆出来，而不是只显示一个数字。 */
    val reviewQueue: List<ReviewItem> = emptyList(),
    /** 长期错题账本：按错误次数排行，做对不清零。 */
    val wrongBook: List<WrongItem> = emptyList(),
    /** 实战最近 10 盘（1.0 胜 / 0.5 和 / 0.0 负）。 */
    val recentGames: List<Double> = emptyList(),
    /** 最近实战诊断记录（最多 20 盘，含阶段损失与失误类型）。 */
    val gameRecords: List<GameRecord> = emptyList(),
    /** 棋力变化时间线（按日期升序，至少保留最近一年）。 */
    val levelHistory: List<LevelChange> = emptyList(),
    /** 逐日练习统计（按日期升序，至少保留最近一年）。 */
    val dailyLog: List<DailyStat> = emptyList(),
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

    /** 棋力时间线按天保留：至少覆盖一年（含闰年余量）。 */
    const val LEVEL_HISTORY_DAYS = 400L

    /** 条数上限只作防护，不能小于一年内的最大可能变更数（每天最多一次）。 */
    const val MAX_LEVEL_HISTORY = 1000

    /** 逐日统计保留天数：至少一年。 */
    const val MAX_DAILY_LOG = 400

    /** 实战诊断记录保留盘数。 */
    const val MAX_GAME_RECORDS = 20

    fun recordAnswer(
        state: ProgressState,
        module: StudyModule,
        correct: Boolean,
        epochDay: Long,
        puzzleId: String? = null,
        skillIds: List<String> = emptyList(),
    ): ProgressState {
        val list = (state.recentAnswers[module] ?: emptyList()) + correct
        val trimmed = list.takeLast(WINDOW)
        val queue = state.reviewQueue.toMutableList()
        if (!correct && puzzleId != null) {
            // 同一题再次做错：重置到第一阶段，避免队列里堆叠同一题号。
            queue.removeAll { it.puzzleId == puzzleId }
            queue.add(ReviewItem(puzzleId, epochDay + REVIEW_INTERVALS[0], stage = 0, module = module))
        }
        val wrongBook = if (!correct && puzzleId != null) {
            noteWrong(state.wrongBook, puzzleId, module, epochDay)
        } else {
            state.wrongBook
        }
        // 知识点归因：答一题就把结果写进对应技能（课程页按技能开练时由会话指定，
        // 普通训练由 SkillAttribution 按标签反查），并落到当天逐技能统计里。
        var skills = state.skills
        for (skillId in skillIds.distinct()) {
            skills = skills + (skillId to appendSkillLog(skills[skillId], correct, epochDay))
        }
        return state.copy(
            recentAnswers = state.recentAnswers + (module to trimmed),
            skills = skills,
            reviewQueue = queue,
            wrongBook = wrongBook,
            dailyLog = updateDaily(state.dailyLog, epochDay) {
                it.copy(
                    answered = it.answered + 1,
                    correct = it.correct + if (correct) 1 else 0,
                    modules = it.modules + (module.name to (it.modules[module.name] ?: DayCount()).plus(correct)),
                    skills = skillIds.distinct().fold(it.skills) { acc, id ->
                        acc + (id to (acc[id] ?: DayCount()).plus(correct))
                    },
                )
            },
        )
    }

    private fun appendSkillLog(old: SkillLog?, correct: Boolean, epochDay: Long): SkillLog =
        SkillLog(
            recent = ((old?.recent ?: emptyList()) + correct).takeLast(SkillMastery.WINDOW),
            days = ((old?.days ?: emptyList()) + epochDay).distinct().takeLast(60),
        )

    /**
     * 记录一次技能练习结果（课程页按技能开练时调用）。
     * 滚动窗口 10 题，练习日去重后最多保留 60 天。
     */
    fun recordSkillAnswer(
        state: ProgressState,
        skillId: String,
        correct: Boolean,
        epochDay: Long,
    ): ProgressState {
        return state.copy(
            skills = state.skills + (skillId to appendSkillLog(state.skills[skillId], correct, epochDay)),
            dailyLog = updateDaily(state.dailyLog, epochDay) {
                it.copy(
                    skills = it.skills + (skillId to (it.skills[skillId] ?: DayCount()).plus(correct)),
                )
            },
        )
    }

    /** 在长期错题账本里累加一次错误；同一题只保留一条记录。 */
    private fun noteWrong(
        book: List<WrongItem>,
        puzzleId: String,
        module: StudyModule?,
        epochDay: Long,
    ): List<WrongItem> {
        val result = book.toMutableList()
        val idx = result.indexOfFirst { it.puzzleId == puzzleId }
        if (idx >= 0) {
            val old = result[idx]
            result[idx] = old.copy(
                wrongCount = old.wrongCount + 1,
                lastWrongDay = epochDay,
                module = module ?: old.module,
            )
        } else {
            result.add(WrongItem(puzzleId, module ?: StudyModule.MATE, 1, epochDay))
        }
        return result
    }

    /**
     * 错题复习完成：逐题结算。
     * 做对毕业；做错推进到下一段间隔（1→3→7 天，最后一段之后停在 7 天）。
     * 未出现在 [results] 里的题（中途退出）保持原状，不作废。
     */
    fun settleReview(state: ProgressState, epochDay: Long, results: List<Pair<String, Boolean>>): ProgressState {
        if (results.isEmpty()) return state
        val queue = state.reviewQueue.toMutableList()
        var book = state.wrongBook
        for ((puzzleId, correct) in results) {
            // 长期账本与复习队列独立：复习里再次做错也要累计，做对不清零。
            if (!correct) {
                val module = queue.firstOrNull { it.puzzleId == puzzleId }?.module
                    ?: book.firstOrNull { it.puzzleId == puzzleId }?.module
                book = noteWrong(book, puzzleId, module, epochDay)
            }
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
        return state.copy(reviewQueue = queue, wrongBook = book)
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

    /**
     * 长期易错排行：按累计错误次数从多到少；次数相同则最近错的排前面。
     * 与"今日到期"队列完全独立，做对也不从排行榜消失。
     */
    fun wrongRanking(state: ProgressState): List<WrongItem> =
        state.wrongBook.sortedWith(
            compareByDescending<WrongItem> { it.wrongCount }
                .thenByDescending { it.lastWrongDay }
                .thenBy { it.puzzleId }
        )

    /** 某个模块的易错排行。 */
    fun wrongRanking(state: ProgressState, module: StudyModule): List<WrongItem> =
        wrongRanking(state).filter { it.module == module }

    fun recordGame(state: ProgressState, result: Double, epochDay: Long): ProgressState =
        state.copy(
            recentGames = (state.recentGames + result).takeLast(10),
            dailyLog = updateDaily(state.dailyLog, epochDay) {
                it.copy(games = it.games + 1, score = it.score + result)
            },
        )

    /** 追加一盘实战诊断记录（只存摘要，不存完整着法树），最多保留 20 盘。 */
    fun recordGameRecord(state: ProgressState, record: GameRecord): ProgressState =
        state.copy(gameRecords = (state.gameRecords + record).takeLast(MAX_GAME_RECORDS))

    /**
     * 追加一条棋力变化记录（等级本身由 StudyStore 保存）。
     * 按天裁剪而不是只按条数：一年内每天都可能调级，条数上限会提前吃掉历史。
     */
    fun noteLevelHistory(
        state: ProgressState,
        epochDay: Long,
        previous: Int,
        level: Int,
        source: String,
        note: String = "",
    ): ProgressState {
        val cutoff = epochDay - LEVEL_HISTORY_DAYS
        return state.copy(
            levelHistory = (state.levelHistory + LevelChange(epochDay, level, previous, source, note))
                .filter { it.day >= cutoff }
                .takeLast(MAX_LEVEL_HISTORY),
        )
    }

    /** 按日期更新（或新建）当日统计，并清理过旧数据。 */
    private fun updateDaily(
        log: List<DailyStat>,
        day: Long,
        change: (DailyStat) -> DailyStat,
    ): List<DailyStat> {
        val result = log.toMutableList()
        val idx = result.indexOfFirst { it.day == day }
        if (idx >= 0) result[idx] = change(result[idx]) else result.add(change(DailyStat(day)))
        return result.sortedBy { it.day }.takeLast(MAX_DAILY_LOG)
    }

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
