package com.zfdang.chess.study

/** 四维棋力中的一项。accuracy 为 null 表示样本不足，不拿 0% 冤枉人。 */
data class DimensionScore(
    val module: StudyModule,
    val label: String,
    val accuracy: Double?,
    val sample: Int,
)

/**
 * 四维棋力：开局 / 战术 / 残局 / 实战。
 *
 * 数据全部来自既有记录：题目的滚动正确率 + 近 10 盘实战胜率，
 * 不额外让用户做测试。样本少于 [MIN_SAMPLE] 的维度不参与"最弱项"判断。
 */
object StrengthProfile {

    const val MIN_SAMPLE = 3

    private val DIMENSIONS = listOf(
        StudyModule.OPENING to "开局",
        StudyModule.MIDDLEGAME to "战术",
        StudyModule.ENDGAME to "残局",
        StudyModule.PLAY to "实战",
    )

    fun of(state: ProgressState): List<DimensionScore> = DIMENSIONS.map { (module, label) ->
        if (module == StudyModule.PLAY) {
            DimensionScore(module, label, state.winRateLast10(), state.recentGames.size)
        } else {
            val sample = state.recentAnswers[module]?.size ?: 0
            val accuracy = state.errorRate(module)?.let { 1.0 - it }
            DimensionScore(module, label, accuracy, sample)
        }
    }

    /** 最弱的一项（只给 P3 配方做加权，不据此改等级）。 */
    fun weakest(state: ProgressState): StudyModule? = of(state)
        .filter { it.sample >= MIN_SAMPLE && it.accuracy != null }
        .minByOrNull { it.accuracy ?: 1.0 }
        ?.module

    /** 一行文本：开局 62%（12 题）　战术 48%（9 题）… */
    fun text(state: ProgressState): String = of(state).joinToString("　") { d ->
        val pct = d.accuracy?.let { "${(it * 100).toInt()}%" } ?: "暂无"
        val unit = if (d.module == StudyModule.PLAY) "盘" else "题"
        "${d.label} $pct（${d.sample}$unit）"
    }

    /** 等级变化折线：把 1–9 级映射成方块字符，看不出趋势时返回 null。 */
    fun levelTrend(state: ProgressState): String? {
        val levels = state.levelHistory.sortedBy { it.day }.map { it.level }.takeLast(10)
        if (levels.size < 2) return null
        val blocks = "▁▂▃▄▅▆▇█"
        return levels.joinToString("") { level ->
            val index = ((level - LevelModel.MIN_LEVEL) * (blocks.length - 1) /
                (LevelModel.MAX_LEVEL - LevelModel.MIN_LEVEL)).coerceIn(0, blocks.length - 1)
            blocks[index].toString()
        }
    }
}
