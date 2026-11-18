package com.zfdang.chess.study

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PuzzleJudgeTest {

    @Test
    fun `exact match is accepted`() {
        assertTrue(PuzzleJudge.isAccepted("h2e2", "h2e2", attackerStep = true, deliveredMate = false))
    }

    @Test
    fun `different move without mate is rejected`() {
        assertFalse(PuzzleJudge.isAccepted("h2e2", "b0c2", attackerStep = true, deliveredMate = false))
    }

    /** 多解/旧题库错解：只要攻方这步真的将死了，就认。 */
    @Test
    fun `any mating move is accepted even if it differs from stored line`() {
        assertTrue(PuzzleJudge.isAccepted("h2e2", "c5c8", attackerStep = true, deliveredMate = true))
        assertTrue(PuzzleJudge.isAccepted(null, "c5c8", attackerStep = true, deliveredMate = true))
    }

    /** 轮到防守方时不会因"终局"直接算解题成功（只有与题解一致才算）。 */
    @Test
    fun `mate on defender step does not complete by itself`() {
        assertFalse(PuzzleJudge.isAccepted("h9g7", "b2b9", attackerStep = false, deliveredMate = true))
        assertTrue(PuzzleJudge.isAccepted("h9g7", "h9g7", attackerStep = false, deliveredMate = true))
    }

    @Test
    fun `null actual is never accepted`() {
        assertFalse(PuzzleJudge.isAccepted("h2e2", null, attackerStep = true, deliveredMate = false))
    }

    @Test
    fun `line is finished when mate delivered or line exhausted`() {
        // 题库尾部可能带一步杀后着法：将死后就算走完，不能再播防守
        assertTrue(PuzzleJudge.isLineFinished(deliveredMate = true, nextIndex = 1, solutionSize = 2))
        assertTrue(PuzzleJudge.isLineFinished(deliveredMate = false, nextIndex = 4, solutionSize = 4))
        assertFalse(PuzzleJudge.isLineFinished(deliveredMate = false, nextIndex = 1, solutionSize = 4))
    }
}
