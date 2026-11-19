package com.zfdang.chess.study

import com.zfdang.chess.gamelogic.Move
import com.zfdang.chess.gamelogic.PvInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class WeakPlayTest {

    private fun pv(score: Int, isMate: Boolean = false, first: String = "h2e2"): PvInfo {
        val m = Move(null, null)
        m.fromUCCIString(first)
        return PvInfo(6, score, 0, 0, 0, 0, 0, 0, isMate, false, false, arrayListOf(m))
    }

    private val fixed = Random(42)

    @Test
    fun `tier mapping from study level`() {
        // 整体比旧映射低一档：会做五步杀不等于实战棋力，5 级仍给入门
        assertEquals(AiTier.NEWBIE, AiTier.fromStudyLevel(1))
        assertEquals(AiTier.NEWBIE, AiTier.fromStudyLevel(3))
        assertEquals(AiTier.EASY, AiTier.fromStudyLevel(5))
        assertEquals(AiTier.NORMAL, AiTier.fromStudyLevel(7))
        assertEquals(AiTier.MEDIUM, AiTier.fromStudyLevel(8))
        assertEquals(AiTier.HARD, AiTier.fromStudyLevel(9))
    }

    @Test
    fun `weak tiers use weighted draw, strong tiers do not`() {
        assertTrue(AiTier.NEWBIE.useWeakPlay)
        assertTrue(AiTier.NORMAL.useWeakPlay)
        assertTrue(!AiTier.MEDIUM.useWeakPlay)
        assertTrue(!AiTier.EXPERT.useWeakPlay)
    }

    @Test
    fun `always takes own mate`() {
        // 引擎输出 score mate N 中 N 为 mate 距离（1=一步杀），非已换算的厘兵分
        val cands = listOf(pv(50), pv(1, isMate = true, first = "e6e9"), pv(-10))
        for (i in 1..20) {
            assertEquals("e6e9", WeakPlay.pickUcci(cands, 60, fixed))
        }
    }

    @Test
    fun `never walks into forced mate while alternatives exist`() {
        // 送杀候选(-mate)分值表面最高(comparable 会把它算成很低)，验证不被选中
        val hangMate = pv(-1, isMate = true, first = "a0a1")
        val safe1 = pv(100, first = "b0c2")
        val safe2 = pv(60, first = "c3e2")
        val cands = listOf(hangMate, safe1, safe2)
        for (i in 1..50) {
            val got = WeakPlay.pickUcci(cands, 60, fixed)
            assertTrue(got == "b0c2" || got == "c3e2")
        }
    }

    @Test
    fun `better moves are picked more often`() {
        val best = pv(300, first = "b0c2")
        val worse = pv(60, first = "c3e2")
        val cands = listOf(best, worse)
        var bestCount = 0
        repeat(200) { if (WeakPlay.pickUcci(cands, 60, fixed) == "b0c2") bestCount++ }
        // spread=60 时差 240cp 的候选概率约 e^-4 ≈ 1.8%，最佳应占绝大多数
        assertTrue("best picked $bestCount/200", bestCount > 170)
        assertNotNull(WeakPlay.pickUcci(emptyList(), 60, fixed) ?: "null fallback ok")
    }

    @Test
    fun `empty candidates fall back to null`() {
        assertEquals(null, WeakPlay.pickUcci(emptyList(), 60, fixed))
    }
}
