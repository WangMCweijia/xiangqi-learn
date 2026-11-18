package com.zfdang.chess.study

/**
 * 解题判定（纯逻辑，便于单测）。
 *
 * 关键约定：只要攻方这步**把对方将死/困毙**，就算解题成功 —— 不要求与题库正解字串完全一致。
 * 原因有二：
 * 1. 杀法题普遍存在多解，正解只是引擎首选；
 * 2. 旧题库（v1）部分题目的 solution 与局面不自洽（坐标错位），严格比对会让正确着法被判错并悔棋。
 */
object PuzzleJudge {

    /**
     * @param expected 题库正解里这一步应有的着法（UCCI），可能为 null（数据缺失）
     * @param actual 用户实际走的着法（UCCI）
     * @param attackerStep 当前是否轮到攻方（解题者）走
     * @param deliveredMate 走完这步后局面是否已终局（将死/困毙）
     */
    fun isAccepted(expected: String?, actual: String?, attackerStep: Boolean, deliveredMate: Boolean): Boolean {
        if (actual == null) return false
        if (attackerStep && deliveredMate) return true
        return expected != null && actual == expected
    }

    /**
     * 这步被接受之后，整条正解是否已经走完。
     * 将死即结束（题库里可能还带着杀后的防守着法，不能继续播）。
     */
    fun isLineFinished(deliveredMate: Boolean, nextIndex: Int, solutionSize: Int): Boolean {
        return deliveredMate || nextIndex >= solutionSize
    }
}
