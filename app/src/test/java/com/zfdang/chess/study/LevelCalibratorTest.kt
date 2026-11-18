package com.zfdang.chess.study

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** 等级自动校准（不动等级就等着配方永远不变）。 */
class LevelCalibratorTest {

    private fun state(
        correct: Int,
        wrong: Int,
        games: List<Double> = emptyList(),
        lastChangeDay: Long = -1,
    ): ProgressState {
        val answers = List(correct) { true } + List(wrong) { false }
        return ProgressState(
            recentAnswers = mapOf(StudyModule.MATE to answers),
            recentGames = games,
            lastLevelChangeDay = lastChangeDay,
        )
    }

    @Test
    fun `too few samples never changes level`() {
        // 只做了 5 题全对，样本太小，不足以证明水平
        assertNull(LevelCalibrator.calibrate(state(correct = 5, wrong = 0), 5, 100))
    }

    @Test
    fun `high accuracy promotes one level`() {
        val r = LevelCalibrator.calibrate(state(correct = 16, wrong = 1), 5, 100)
        assertNotNull(r)
        assertEquals(6, r!!.newLevel)
        assertEquals(1, r.delta)
    }

    @Test
    fun `low accuracy demotes one level`() {
        val r = LevelCalibrator.calibrate(state(correct = 3, wrong = 15), 5, 100)
        assertNotNull(r)
        assertEquals(4, r!!.newLevel)
        assertEquals(-1, r.delta)
    }

    @Test
    fun `middling accuracy leaves level alone`() {
        // 70% 左右属于正常波动区间，不该上下乱跳
        assertNull(LevelCalibrator.calibrate(state(correct = 14, wrong = 6), 5, 100))
    }

    @Test
    fun `bad game record vetoes promotion`() {
        // 题做得漂亮但实战一直输：先别升，避免刷题升档上桌挨打
        val s = state(correct = 16, wrong = 1, games = listOf(0.0, 0.0, 0.0, 1.0))
        assertNull(LevelCalibrator.calibrate(s, 5, 100))
    }

    @Test
    fun `good game record vetoes demotion`() {
        val s = state(correct = 2, wrong = 16, games = listOf(1.0, 1.0, 0.5, 1.0))
        assertNull(LevelCalibrator.calibrate(s, 5, 100))
    }

    @Test
    fun `level changes at most once per day`() {
        // 今天已经调过一次，再进学习中心不该继续跳
        val s = state(correct = 16, wrong = 1, lastChangeDay = 100)
        assertNull(LevelCalibrator.calibrate(s, 5, 100))
    }

    @Test
    fun `cannot promote beyond max level`() {
        assertNull(LevelCalibrator.calibrate(state(correct = 18, wrong = 0), LevelModel.MAX_LEVEL, 100))
    }

    @Test
    fun `cannot demote below min level`() {
        assertNull(LevelCalibrator.calibrate(state(correct = 0, wrong = 18), LevelModel.MIN_LEVEL, 100))
    }

    @Test
    fun `unassessed user is never calibrated`() {
        assertNull(LevelCalibrator.calibrate(state(correct = 18, wrong = 0), 0, 100))
    }
}
