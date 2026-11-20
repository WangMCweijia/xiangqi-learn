package com.zfdang.chess.study

/** 学习模块。 */
enum class StudyModule {
    /** 杀法（一步杀到多步杀）。 */
    MATE,

    /** 实用残局（子力精简的收宫杀法，和"杀法"分开入口）。 */
    ENDGAME,

    /** 中局战术（牵制 / 闪击 / 兑子 / 先弃后取 / 顿挫 / 腾挪）。 */
    MIDDLEGAME,

    /** 开局（布局走法 / 错误应对）。 */
    OPENING,

    /** 人机实战。 */
    PLAY,
}

/** 单个训练任务。 */
data class StudyTask(
    val module: StudyModule,
    /** 建议时长（分钟）。答题类任务与题量二选一或并存。 */
    val minutes: Int,
    /** 建议题量（杀法/实用残局/中局战术/开局题数；PLAY 模块为盘数）。 */
    val items: Int,
    /** 该模块内的难度档（1 起；杀法档位 = 连杀步数）。 */
    val tier: Int,
    /** 生成原因，便于 UI 解释（如"错误率>40%，加大题量"）。 */
    val reason: String = "",
)

/** 每日练习评估出的棋力走向。 */
enum class TrainingTrend {
    /** 有进步。 */
    IMPROVING,

    /** 基本持平。 */
    STEADY,

    /** 有退步。 */
    DECLINING,

    /** 数据不足，还不能判断。 */
    UNKNOWN,
}

/** 每日学习配方。 */
data class DailyRecipe(
    val tasks: List<StudyTask>,
    /** 生成配方时的等级快照。 */
    val level: Int,
    /** 面向用户的一句话说明。 */
    val summary: String = "",
    /** 生成配方时依据的每日评估结论（配方内容已按它调整）。 */
    val trend: TrainingTrend = TrainingTrend.UNKNOWN,
    /** 生成配方时认定的主攻技能（精确到知识点）；null = 本级已全达标。 */
    val focusSkillId: String? = null,
    /** 主攻技能名，便于直接显示在任务 reason 里。 */
    val focusLabel: String = "",
)

/** 杀法难度档（tier 1..5 → 连杀步数 1..5+）。 */
object MateTiers {
    fun stepsFor(tier: Int): Int = tier.coerceIn(1, 5)
    fun tierForSteps(steps: Int): Int = steps.coerceIn(1, 5)
}
