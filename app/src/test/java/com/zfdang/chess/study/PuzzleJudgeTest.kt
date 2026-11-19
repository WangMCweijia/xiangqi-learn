package com.zfdang.chess.study

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PuzzleJudgeTest {

    @Test
    fun `exact match is accepted without asking the engine`() {
        assertEquals(
            PuzzleJudge.Verdict.ACCEPT,
            PuzzleJudge.classify("h2e2", "h2e2", attackerStep = true, deliveredMate = false),
        )
    }

    /** 与正解不同但没将死：不直接判错，交引擎确认是否仍能成杀。 */
    @Test
    fun `different move without mate asks the engine`() {
        assertEquals(
            PuzzleJudge.Verdict.ASK_ENGINE,
            PuzzleJudge.classify("h2e2", "b0c2", attackerStep = true, deliveredMate = false),
        )
    }

    /** 多解/旧题库错解：只要攻方这步真的将死了，就认，不必核验。 */
    @Test
    fun `any mating move is accepted even if it differs from stored line`() {
        assertEquals(
            PuzzleJudge.Verdict.ACCEPT,
            PuzzleJudge.classify("h2e2", "c5c8", attackerStep = true, deliveredMate = true),
        )
        assertEquals(
            PuzzleJudge.Verdict.ACCEPT,
            PuzzleJudge.classify(null, "c5c8", attackerStep = true, deliveredMate = true),
        )
    }

    /** 防守方着法一律不参与判定（不能因"终局"就算用户解出）。 */
    @Test
    fun `defender moves are ignored`() {
        assertEquals(
            PuzzleJudge.Verdict.IGNORE,
            PuzzleJudge.classify("h9g7", "b2b9", attackerStep = false, deliveredMate = false),
        )
        assertEquals(
            PuzzleJudge.Verdict.IGNORE,
            PuzzleJudge.classify("h9g7", "h9g7", attackerStep = false, deliveredMate = false),
        )
    }

    @Test
    fun `null actual is ignored`() {
        assertEquals(
            PuzzleJudge.Verdict.IGNORE,
            PuzzleJudge.classify("h2e2", null, attackerStep = true, deliveredMate = false),
        )
    }

    /**
     * 引擎应招模式下题库正解与局面已经不对应：哪怕字串碰巧一致也不能直接采信，
     * 一律交引擎核验（否则会在错误的局面上接受一步并不成立的"正解"）。
     */
    @Test
    fun `engine driven mode never trusts the stored line`() {
        assertEquals(
            PuzzleJudge.Verdict.ASK_ENGINE,
            PuzzleJudge.classify("h2e2", "h2e2", attackerStep = true, deliveredMate = false, engineDriven = true),
        )
        // 但将死依然直接通过
        assertEquals(
            PuzzleJudge.Verdict.ACCEPT,
            PuzzleJudge.classify("h2e2", "h2e2", attackerStep = true, deliveredMate = true, engineDriven = true),
        )
    }

    /**
     * score 是"轮到走的一方"视角。用户走完轮到黑方：mate 且为负才是红方赢。
     * 正分（黑方反杀）与非 mate 分值都不能算"仍能成杀"。
     */
    @Test
    fun `only negative mate score proves red still mates`() {
        assertTrue(PuzzleJudge.engineProvesRedMate(isMate = true, score = -3))
        assertTrue(PuzzleJudge.engineProvesRedMate(isMate = true, score = -1))
        assertFalse(PuzzleJudge.engineProvesRedMate(isMate = true, score = 3))
        assertFalse(PuzzleJudge.engineProvesRedMate(isMate = true, score = 0))
        // 评估值再高也不算：没有算清杀就不能放宽
        assertFalse(PuzzleJudge.engineProvesRedMate(isMate = false, score = -30000))
        assertFalse(PuzzleJudge.engineProvesRedMate(isMate = false, score = 900))
    }

    /** 题库自带的备选线：同一位置同一着法即可整条切换。 */
    @Test
    fun `alternative line matches at the same index`() {
        val alts = listOf(
            listOf("h2e2", "h9g7", "c5c8"),
            listOf("b0c2", "b9c7", "c3c4"),
        )
        assertEquals(alts[1], PuzzleJudge.matchAlternative(alts, 0, emptyList(), "b0c2"))
        assertEquals(alts[0], PuzzleJudge.matchAlternative(alts, 2, listOf("h2e2", "h9g7"), "c5c8"))
    }

    /** 之前走过的着法必须完全一致，否则局面不同，不能套用备选线。 */
    @Test
    fun `alternative line requires identical prefix`() {
        val alts = listOf(listOf("h2e2", "h9g7", "c5c8"))
        assertNull(PuzzleJudge.matchAlternative(alts, 2, listOf("h2e2", "b9c7"), "c5c8"))
    }

    @Test
    fun `alternative line rejects unknown move and out of range index`() {
        val alts = listOf(listOf("h2e2"))
        assertNull(PuzzleJudge.matchAlternative(alts, 0, emptyList(), "b0c2"))
        assertNull(PuzzleJudge.matchAlternative(alts, 5, emptyList(), "h2e2"))
    }
}
