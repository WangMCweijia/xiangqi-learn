package com.zfdang.chess.study

/**
 * 解题会话（内存总线）：StudyHubActivity 构建、PuzzleActivity 消费。
 *
 * 两种模式：
 * - ASSESSMENT：首测评定级（杀法 7 题 + 开局常识 1 题），完成后写入等级。
 * - PRACTICE：日常模块训练，结果记入 ProgressTracker。
 */
object StudySession {

    enum class Mode {
        ASSESSMENT,
        PRACTICE,
        /** 老用户定位验证（10 题），通过后承认当前等级。 */
        PLACEMENT,
        /** 晋级测试（10 题），通过后升一级。 */
        PROMOTION,
    }

    /** 非普通训练的关卡会话类型；由课程页发起、课程页结算。 */
    enum class Gate { NONE, PLACEMENT, PROMOTION }

    data class GateResult(val gate: Gate, val level: Int, val total: Int, val correct: Int)

    /** 当前会话（Activity 间传递，仅内存）。 */
    var puzzles: List<Puzzle> = emptyList()
    var index: Int = 0
    var results: MutableList<Boolean> = mutableListOf()
    var mode: Mode = Mode.PRACTICE
    var module: StudyModule = StudyModule.MATE
    /**
     * 本次训练对应的课程技能 ID（课程页按技能开练时设置）。
     * 结算时按它写回技能掌握度；普通模块训练为 null。
     */
    var skillId: String? = null
    /** 本次是否为关卡会话；Gate.NONE = 普通训练。 */
    var gate: Gate = Gate.NONE
    /** 关卡会话对应的等级（定位 = 当前级，晋级 = 要离开的那一级）。 */
    var gateLevel: Int = 0
    /**
     * 本次练习属于今日队列的第几步（focus / secondary:&lt;skillId&gt; / play）。
     * null = 自由加练，不计入今日方案完成度。
     */
    var planStepKey: String? = null
    /**
     * 本次练习里属于"到期错题"的题号。普通练习会话答对它们时按单题毕业，
     * 否则主攻里的错题会天天回到队列开头（review 队列只在 settleReview 里清理）。
     */
    var reviewPuzzleIds: Set<String> = emptySet()
    /**
     * 本次是"错题重做"会话：错题队列由 settleReview 统一结算，
     * 普通训练才走 recordAnswer 新增错题，避免同一题被结算两次、复习间隔被跳级。
     */
    var isReviewSession: Boolean = false
    /** 训练结果是否已被学习中心取走（防止每次 onResume 都弹一次小结）。 */
    var resultsConsumed: Boolean = true

    fun start(
        list: List<Puzzle>,
        mode: Mode,
        module: StudyModule,
        fromReview: Boolean = false,
        skillId: String? = null,
        gate: Gate = Gate.NONE,
        gateLevel: Int = 0,
        planStepKey: String? = null,
        reviewPuzzleIds: Set<String> = emptySet(),
    ) {
        puzzles = list
        index = 0
        results = mutableListOf()
        this.mode = mode
        this.module = module
        isReviewSession = fromReview
        resultsConsumed = false
        this.skillId = skillId
        this.gate = gate
        this.gateLevel = gateLevel
        this.planStepKey = planStepKey
        this.reviewPuzzleIds = reviewPuzzleIds
    }

    /** 取走关卡会话结果（取一次即清空标记）；非关卡或已取过返回 null。 */
    fun consumeGateResults(): GateResult? {
        if (gate == Gate.NONE || resultsConsumed || results.isEmpty()) return null
        resultsConsumed = true
        return GateResult(gate, gateLevel, results.size, results.count { it })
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
