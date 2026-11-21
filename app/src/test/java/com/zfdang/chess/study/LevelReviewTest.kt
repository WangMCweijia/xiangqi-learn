package com.zfdang.chess.study

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LevelReviewTest {

    private fun day(day: Long, answered: Int, correct: Int) =
        DailyStat(day = day, answered = answered, correct = correct)

    @Test
    fun `sustained low accuracy lowers the level`() {
        val state = ProgressState(
            dailyLog = listOf(day(8L, 10, 3), day(9L, 10, 2)),
        )
        val review = LevelReviewEngine.review(5, state, today = 10L)
        assertEquals(4, review?.level)
        assertEquals(20, review?.answered)
        assertEquals(5, review?.previous)
    }

    @Test
    fun `one day or small sample does not change the level`() {
        assertNull(LevelReviewEngine.review(5, ProgressState(dailyLog = listOf(day(9L, 20, 2))), 10L))
        assertNull(
            LevelReviewEngine.review(
                5,
                ProgressState(dailyLog = listOf(day(9L, 5, 0), day(10L, 5, 0))),
                10L,
            )
        )
    }

    @Test
    fun `decent accuracy keeps the level`() {
        val state = ProgressState(
            dailyLog = listOf(day(8L, 10, 5), day(9L, 10, 5)),
        )
        assertNull(LevelReviewEngine.review(5, state, 10L))
    }

    @Test
    fun `a level change today blocks another review`() {
        val state = ProgressState(
            dailyLog = listOf(day(8L, 10, 2), day(9L, 10, 2)),
            levelHistory = listOf(LevelChange(day = 10L, level = 5, previous = 6, source = "测评")),
        )
        assertNull(LevelReviewEngine.review(5, state, 10L))
    }

    @Test
    fun `level floor is respected`() {
        val state = ProgressState(
            dailyLog = listOf(day(8L, 10, 0), day(9L, 10, 0)),
        )
        assertNull(LevelReviewEngine.review(1, state, 10L))
    }
}
