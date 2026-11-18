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
    var startElapsedMs: Long = 0
    /** 训练结果是否已被学习中心取走（防止每次 onResume 都弹一次小结）。 */
    var resultsConsumed: Boolean = true

    fun start(list: List<Puzzle>, mode: Mode, module: StudyModule) {
        puzzles = list
        index = 0
        results = mutableListOf()
        this.mode = mode
        this.module = module
        resultsConsumed = false
        startElapsedMs = android.os.SystemClock.elapsedRealtime()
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

    fun secondsUsed(): Int =
        ((android.os.SystemClock.elapsedRealtime() - startElapsedMs) / 1000).toInt()

    /** 测评完成：按实际出题量比例定级。开局常识题由 Hub 侧另行计分后传入。 */
    fun assessmentLevel(extraCorrect: Int = 0, extraTotal: Int = 0): Int {
        val correct = results.count { it } + extraCorrect
        val total = results.size + extraTotal
        return LevelModel.levelFromAssessmentScaled(correct, total, secondsUsed())
    }
}
