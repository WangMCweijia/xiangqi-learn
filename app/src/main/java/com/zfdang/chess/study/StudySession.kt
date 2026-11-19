package com.zfdang.chess.study

/**
 * 解题会话（内存总线）：StudyHubActivity 构建、PuzzleActivity 消费。
 *
 * 两种模式：
 * - ASSESSMENT：首测评定级（杀法 7 题 + 开局常识 1 题），完成后写入等级。
 * - PRACTICE：日常模块训练，结果记入 ProgressTracker。
 */
object StudySession {

    enum class Mode { ASSESSMENT, PRACTICE }

    /** 当前会话（Activity 间传递，仅内存）。 */
    var puzzles: List<Puzzle> = emptyList()
    var index: Int = 0
    var results: MutableList<Boolean> = mutableListOf()
    var mode: Mode = Mode.PRACTICE
    var module: StudyModule = StudyModule.MATE
    /**
     * 本次是"错题重做"会话：错题队列由 settleReview 统一结算，
     * 普通训练才走 recordAnswer 新增错题，避免同一题被结算两次、复习间隔被跳级。
     */
    var isReviewSession: Boolean = false
    /** 训练结果是否已被学习中心取走（防止每次 onResume 都弹一次小结）。 */
    var resultsConsumed: Boolean = true

    fun start(list: List<Puzzle>, mode: Mode, module: StudyModule, fromReview: Boolean = false) {
        puzzles = list
        index = 0
        results = mutableListOf()
        this.mode = mode
        this.module = module
        isReviewSession = fromReview
        resultsConsumed = false
    }

    /** 取走本次训练结果（取一次即清空标记）；非训练模式或已取过则返回空。 */
    fun consumePracticeResults(): List<Boolean> {
        if (mode != Mode.PRACTICE || resultsConsumed || results.isEmpty()) return emptyList()
        resultsConsumed = true
        return results.toList()
    }

    fun current(): Puzzle? = puzzles.getOrNull(index)

    fun record(correct: Boolean) {
        results.add(correct)
        index += 1
    }

    fun hasNext(): Boolean = index < puzzles.size

    /** 测评完成：按每题的实际难度（连杀步数）取证定级，开局常识题另行传入。 */
    fun assessmentLevel(extraCorrect: Int = 0, extraTotal: Int = 0): Int {
        val mate = puzzles.take(results.size).zip(results) { p, ok -> p.steps to ok }
        return LevelModel.levelFromAssessment(mate, extraCorrect, extraTotal)
    }
}
