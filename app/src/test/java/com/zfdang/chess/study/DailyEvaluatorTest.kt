package com.zfdang.chess.study

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DailyEvaluatorTest {

    private fun stat(day: Long, answered: Int, correct: Int, games: Int = 0, score: Double = 0.0) =
        DailyStat(day, answered, correct, games, score)

    @Test
    fun `improving when today's accuracy beats the baseline`() {
        val state = ProgressState(
            dailyLog = listOf(
                stat(100, 10, 7),
                stat(101, 10, 7),
                stat(102, 12, 11), // 今日 92%
            ),
        )
        val result = DailyEvaluator.evaluate(state, 102)
        assertEquals(TrainingTrend.IMPROVING, result.trend)
        assertTrue(result.message.contains("进步"))
    }

    @Test
    fun `declining when today's accuracy drops below the baseline`() {
        val state = ProgressState(
            dailyLog = listOf(
                stat(100, 10, 8),
                stat(101, 10, 8),
                stat(102, 12, 6), // 今日 50%
            ),
        )
        val result = DailyEvaluator.evaluate(state, 102)
        assertEquals(TrainingTrend.DECLINING, result.trend)
        assertTrue(result.message.contains("回落"))
    }

    @Test
    fun `steady when change is inside the tolerance band`() {
        val state = ProgressState(
            dailyLog = listOf(
                stat(100, 10, 8),
                stat(101, 10, 8),
                stat(102, 12, 9), // 75%，与 80% 基本持平
            ),
        )
        assertEquals(TrainingTrend.STEADY, DailyEvaluator.evaluate(state, 102).trend)
    }

    @Test
    fun `unknown without enough samples`() {
        val state = ProgressState(dailyLog = listOf(stat(102, 3, 3)))
        assertEquals(TrainingTrend.UNKNOWN, DailyEvaluator.evaluate(state, 102).trend)
    }

    @Test
    fun `evaluates last completed day when today has no data`() {
        val state = ProgressState(
            dailyLog = listOf(
                stat(100, 10, 8),
                stat(101, 10, 8),
                stat(102, 12, 11),
            ),
        )
        val result = DailyEvaluator.evaluate(state, 103)
        assertEquals(102, result.day)
        assertEquals(TrainingTrend.IMPROVING, result.trend)
    }

    @Test
    fun `recordAnswer and recordGame maintain the daily log`() {
        var state = ProgressState()
        state = ProgressTracker.recordAnswer(state, StudyModule.MATE, true, 100, "p1")
        state = ProgressTracker.recordAnswer(state, StudyModule.MATE, false, 100, "p2")
        state = ProgressTracker.recordGame(state, 1.0, 100)

        val day = state.dailyLog.single()
        assertEquals(2, day.answered)
        assertEquals(1, day.correct)
        assertEquals(1, day.games)
        assertEquals(1.0, day.score, 1e-9)
    }

    @Test
    fun `declining trend adds more practice items`() {
        val base = RecipeEngine.generate(7, 30, emptyMap(), emptyMap(), 0, TrainingTrend.UNKNOWN)
        val decline = RecipeEngine.generate(7, 30, emptyMap(), emptyMap(), 0, TrainingTrend.DECLINING)
        val baseMate = base.tasks.first { it.module == StudyModule.MATE }
        val declineMate = decline.tasks.first { it.module == StudyModule.MATE }
        assertTrue("declining should add items", declineMate.items > baseMate.items)
        assertEquals(TrainingTrend.DECLINING, decline.trend)
    }

    @Test
    fun `daily log keeps at least a full year`() {
        var state = ProgressState()
        for (day in 1L..401L) {
            state = ProgressTracker.recordAnswer(state, StudyModule.MATE, true, day, "p$day")
        }
        assertEquals(ProgressTracker.MAX_DAILY_LOG, state.dailyLog.size)
        assertTrue(ProgressTracker.MAX_DAILY_LOG >= 366)
        // 最近一年（366 天）的数据必须还在
        assertTrue(state.dailyLog.any { it.day == 401L - 365 })
    }

    @Test
    fun `level history keeps more than one year`() {
        var state = ProgressState()
        state = ProgressTracker.noteLevelHistory(state, 100, 0, 2, "测评")
        state = ProgressTracker.noteLevelHistory(state, 100 + 365, 2, 3, "自动校准")
        state = ProgressTracker.noteLevelHistory(state, 100 + 366, 3, 4, "自动校准")
        // 相隔一年多的记录都还在
        assertEquals(3, state.levelHistory.size)

        // 距 day=100 超过 400 天后，才允许把这条老记录裁掉
        state = ProgressTracker.noteLevelHistory(state, 100 + 405, 4, 5, "自动校准")
        assertEquals(3, state.levelHistory.size)
        assertEquals(100 + 365, state.levelHistory.first().day)
    }
}
