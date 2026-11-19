package com.zfdang.chess.study

/**
 * 解题判定（纯逻辑，便于单测）。
 *
 * 三层容忍度，逐级放宽：
 * 1. 这步直接把对方将死/困毙 ⇒ 通过（杀法题普遍多解，正解只是引擎首选）；
 * 2. 与题库正解一致 ⇒ 通过（快速路，不惊动引擎）；
 * 3. 都不是 ⇒ 不判错，而是请引擎确认"红方是否仍能强制成杀"（[ASK_ENGINE]）。
 *
 * 第 3 层是"正确解法也提示错误"的根治手段：题库里那三条备选线只覆盖了约四成题，
 * 靠枚举线永远补不全；而 mate 分值是引擎证明过的结论，放宽判定也不会把错的判对。
 */
object PuzzleJudge {

    /** 一次落子该怎么处理。 */
    enum class Verdict {
        /** 通过：与正解一致，或这步已将死/困毙。 */
        ACCEPT,

        /** 不判错也不放过：请引擎核验是否仍能成杀。 */
        ASK_ENGINE,

        /** 防守方着法（题库脚本或引擎出的），不参与判定。 */
        IGNORE,
    }

    /**
     * @param expected 题库正解里这一步应有的着法（UCCI），可能为 null（数据缺失/正解已走完）
     * @param actual 用户实际走的着法（UCCI）
     * @param attackerStep 当前是否轮到攻方（解题者）走
     * @param deliveredMate 走完这步后局面是否已终局（将死/困毙）
     * @param engineDriven 是否已进入引擎应招模式（此时题库正解与局面不再对应，只能靠引擎核验）
     */
    fun classify(
        expected: String?,
        actual: String?,
        attackerStep: Boolean,
        deliveredMate: Boolean,
        engineDriven: Boolean = false,
    ): Verdict {
        if (actual == null) return Verdict.IGNORE
        if (!attackerStep) return Verdict.IGNORE
        if (deliveredMate) return Verdict.ACCEPT
        if (!engineDriven && expected != null && expected == actual) return Verdict.ACCEPT
        return Verdict.ASK_ENGINE
    }

    /**
     * 在题库自带的备选线里找一条与当前走法一致的线。
     *
     * 备选线是 build_mate_puzzles.py 枚举、verify_alts.py 校验过的完整着法序列，
     * 每步都合法且确实收杀。用户走到哪一步偏离正解，只要某条备选线在**同一位置**
     * 有同样的着法、且之前走过的着法完全一致，就切换到那条线 —— 后续防守继续按
     * 这条线播，不必每步都惊动引擎（引擎核验只作为题库没覆盖到的兜底）。
     *
     * @param alternatives 题库备选线
     * @param index 当前这一步在整条线中的下标（攻守合计）
     * @param playedBefore 这一步之前已经走过的着法（UCCI，按顺序）
     * @param actual 用户刚走的着法（UCCI）
     * @return 匹配到的线；没有则 null
     */
    fun matchAlternative(
        alternatives: List<List<String>>,
        index: Int,
        playedBefore: List<String>,
        actual: String,
    ): List<String>? = alternatives.firstOrNull { line ->
        line.size > index &&
            line[index] == actual &&
            line.take(playedBefore.size) == playedBefore
    }

    /**
     * 引擎核验结果是否证明"红方仍能强制成杀"。
     *
     * UCI 的 score 是**轮到走的一方**视角。用户刚走完，轮到黑方，
     * 所以 `score mate` 且分值为负 ⇔ 黑方被将死 ⇔ 红方的这步仍然成立。
     *
     * 注意：只认 mate 分值，不认大幅评估值 —— 评估再高也不等于已经算清杀棋，
     * 用评估值放宽判定会把错的着法判对。
     */
    fun engineProvesRedMate(isMate: Boolean, score: Int): Boolean {
        return isMate && score < 0
    }
}
