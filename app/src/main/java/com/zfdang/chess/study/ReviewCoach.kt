package com.zfdang.chess.study

/** 一题结束后的复盘内容。行数按等级控制，低等级不堆信息。 */
data class ReviewNote(val title: String, val lines: List<String>)

/**
 * 分级复盘：
 * - 1–2 级：只给"一个关键错误 + 一个更好走法"两行，避免信息过载；
 * - 3–5 级：增加战术归类，知道错在哪一类；
 * - 6 级以上：再给多候选着法与完整变化长度。
 *
 * 只有"干净做对"才复盘；用过提示或看答案的题，成绩本身已打折，不再补复盘。
 */
object ReviewCoach {

    fun review(
        level: Int,
        puzzle: Puzzle,
        wrongMoves: List<String>,
        revealed: Boolean,
        usedHint: Boolean,
    ): ReviewNote? {
        if (revealed || usedHint) return null
        val firstWrong = wrongMoves.firstOrNull() ?: return null
        val best = puzzle.solution.firstOrNull() ?: return null
        val l = level.coerceIn(LevelModel.MIN_LEVEL, LevelModel.MAX_LEVEL)

        val lines = mutableListOf(
            "关键错误：${move(firstWrong)} 不是成杀着法",
            "更好走法：${move(best)}",
        )
        if (l >= 3) {
            lines.add("战术归类：" + tacticOf(puzzle))
        }
        if (l >= 6) {
            val candidates = (listOf(best) + puzzle.firstMoves + puzzle.alternatives.mapNotNull { it.firstOrNull() })
                .distinct()
                .take(3)
            if (candidates.size > 1) {
                lines.add("其他可行着法：" + candidates.joinToString("、") { move(it) })
            }
            lines.add("完整变化：${puzzle.solution.size} 步")
        }
        return ReviewNote("本题复盘", lines)
    }

    private fun tacticOf(puzzle: Puzzle): String = when {
        puzzle.motifs.isNotEmpty() -> {
            val motif = TacticMotifs.of(puzzle.motifs.first())?.label ?: puzzle.motifs.first()
            "$motif · ${puzzle.steps} 步连杀"
        }
        puzzle.theme.isNotEmpty() -> puzzle.theme
        else -> "${puzzle.steps} 步连杀 · 中局战术"
    }

    /** 题库着法是 UCCI（如 h2e2），原样展示，保证与棋谱一致且不臆造棋子名。 */
    private fun move(ucci: String): String = ucci
}
