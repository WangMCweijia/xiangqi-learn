package com.zfdang.chess.study

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LevelModelTest {

    @Test
    fun `title maps level to rank name`() {
        assertEquals("入门", LevelModel.title(1))
        assertEquals("业一", LevelModel.title(7))
        assertEquals("棋协大师", LevelModel.title(9))
        assertEquals("棋协大师", LevelModel.title(99)) // 越界钳制
    }

    @Test
    fun `assessment maps low scores to beginner`() {
        assertEquals(1, LevelModel.levelFromAssessment(1, 0, 0, 600)) // 2 分
        assertEquals(4, LevelModel.levelFromAssessment(4, 1, 0, 600)) // 10 分
    }

    @Test
    fun `assessment full score at normal speed is candidate-master`() {
        // (7,2,1) 全对 = 20 分 → 8 级候补棋协大师
        assertEquals(8, LevelModel.levelFromAssessment(7, 2, 1, 600))
    }

    @Test
    fun `fast completion bumps level within cap`() {
        // 全对且 5 分钟内 → 9 级棋协大师
        assertEquals(9, LevelModel.levelFromAssessment(7, 2, 1, 200))
        // 18 分（7,2,0）：普通速度 7 级，快速 +1 → 8
        assertEquals(7, LevelModel.levelFromAssessment(7, 2, 0, 900))
        assertEquals(8, LevelModel.levelFromAssessment(7, 2, 0, 200))
    }

    @Test
    fun `calibrate respects claimed level within band`() {
        assertEquals(7, LevelModel.calibrate(7, 0.5))
        assertEquals(6, LevelModel.calibrate(7, 0.2))
        assertEquals(8, LevelModel.calibrate(7, 0.9))
    }
}

class RecipeEngineTest {

    private val tiers = mapOf(
        StudyModule.MATE to 2,
        StudyModule.ENDGAME to 1,
        StudyModule.MIDDLEGAME to 1,
        StudyModule.OPENING to 1,
        StudyModule.PLAY to 1,
    )

    @Test
    fun `level 7 recipe matches confirmed mix`() {
        val recipe = RecipeEngine.generate(7, 30, tiers, emptyMap(), 0)
        val byModule = recipe.tasks.associateBy { it.module }
        assertEquals(6, byModule[StudyModule.MATE]!!.minutes)
        assertEquals(6, byModule[StudyModule.ENDGAME]!!.minutes)
        assertEquals(8, byModule[StudyModule.MIDDLEGAME]!!.minutes)
        assertEquals(5, byModule[StudyModule.OPENING]!!.minutes)
        assertEquals(2, byModule[StudyModule.PLAY]!!.items)
    }

    @Test
    fun `low level has no middlegame`() {
        val recipe = RecipeEngine.generate(1, 30, tiers, emptyMap(), 0)
        assertFalse(recipe.tasks.any { it.module == StudyModule.MIDDLEGAME })
        assertEquals(1, recipe.tasks.first { it.module == StudyModule.PLAY }.items)
    }

    @Test
    fun `high error rate boosts items`() {
        val rates = mapOf(StudyModule.MATE to 0.5)
        val recipe = RecipeEngine.generate(7, 30, tiers, rates, 0)
        val mate = recipe.tasks.first { it.module == StudyModule.MATE }
        assertEquals(12, mate.items) // 8 * 1.5
        assertTrue(mate.reason.contains("加大题量"))
    }

    @Test
    fun `low error rate bumps tier`() {
        val rates = mapOf(StudyModule.MATE to 0.10)
        val recipe = RecipeEngine.generate(7, 30, tiers, rates, 0)
        val mate = recipe.tasks.first { it.module == StudyModule.MATE }
        assertEquals(3, mate.tier)
        assertTrue(mate.reason.contains("难度上调"))
    }

    @Test
    fun `budget scales minutes`() {
        val recipe = RecipeEngine.generate(7, 15, tiers, emptyMap(), 0)
        val mate = recipe.tasks.first { it.module == StudyModule.MATE }
        assertEquals(3, mate.minutes) // 6 * 0.5
        assertEquals(4, mate.items) // 8 * 0.5：题量必须跟着预算一起缩
    }

    @Test
    fun `due reviews add review task`() {
        val recipe = RecipeEngine.generate(7, 30, tiers, emptyMap(), 5)
        val review = recipe.tasks.last()
        assertEquals(5, review.items)
        assertTrue(review.reason.contains("错题复习"))
    }

    @Test
    fun `ai tier delta follows win rate`() {
        assertEquals(1, RecipeEngine.aiTierDelta(0.8))
        assertEquals(0, RecipeEngine.aiTierDelta(0.5))
        assertEquals(-1, RecipeEngine.aiTierDelta(0.2))
    }
}

class ProgressTrackerTest {

    @Test
    fun `error rate uses rolling window of 20`() {
        var state = ProgressState()
        repeat(25) { state = ProgressTracker.recordAnswer(state, StudyModule.MATE, it < 2, 100) }
        // 最近 20 题：前 0 对（第 2..21 题 false），最后第 22..25 题中 it<2 均 false → 全错
        // 实际：it<2 对 it=0,1；窗口取最后 20（it=5..24 全 false）
        assertEquals(1.0, state.errorRate(StudyModule.MATE)!!, 1e-9)
    }

    @Test
    fun `wrong answer schedules review after 1 day`() {
        var state = ProgressState()
        state = ProgressTracker.recordAnswer(state, StudyModule.ENDGAME, false, 100, "mate-0001")
        assertEquals(0, ProgressTracker.dueReviews(state, 100))
        assertEquals(1, ProgressTracker.dueReviews(state, 101))
        assertEquals("mate-0001", state.reviewQueue.single().puzzleId) // 记住的是题号
    }

    @Test
    fun `settle review graduates when all correct`() {
        var state = ProgressState()
        state = ProgressTracker.recordAnswer(state, StudyModule.ENDGAME, false, 100, "mate-0001")
        state = ProgressTracker.settleReview(state, 101, listOf("mate-0001" to true))
        assertEquals(0, ProgressTracker.dueReviews(state, 101))
    }

    @Test
    fun `settle review reschedules when not all correct`() {
        var state = ProgressState()
        state = ProgressTracker.recordAnswer(state, StudyModule.ENDGAME, false, 100, "mate-0001")
        state = ProgressTracker.settleReview(state, 101, listOf("mate-0001" to false))
        assertEquals(0, ProgressTracker.dueReviews(state, 101))
        assertEquals(1, ProgressTracker.dueReviews(state, 104)) // 101 + 3：进入第二段间隔
        // 再错一次进入第三段（+7 天），不再无限后推
        state = ProgressTracker.settleReview(state, 104, listOf("mate-0001" to false))
        assertEquals(1, ProgressTracker.dueReviews(state, 111))
    }

    @Test
    fun `win rate over last 10 games`() {
        var state = ProgressState()
        repeat(8) { state = ProgressTracker.recordGame(state, 1.0) }
        repeat(4) { state = ProgressTracker.recordGame(state, 0.0) }
        assertEquals(0.6, state.winRateLast10()!!, 1e-9)
    }

    @Test
    fun `no data returns null`() {
        val state = ProgressState()
        assertNull(state.errorRate(StudyModule.MATE))
        assertNull(state.winRateLast10())
    }

    @Test
    fun `level change allowed once per day`() {
        val state = ProgressState(lastLevelChangeDay = 100, lastLevelChangeDir = 1)
        assertEquals(0, ProgressTracker.allowLevelChange(state, 100, -1))
        assertEquals(0, ProgressTracker.allowLevelChange(state, 100, 1))
        assertEquals(1, ProgressTracker.allowLevelChange(state, 101, 1))
    }
}

class ScaledAssessmentTest {

    @Test
    fun `scaled assessment keeps full score reachable when modules are missing`() {
        // 只测杀法7+开局1（残局题库未接入）：全对仍应达到 8 级（候补大师）
        assertEquals(8, LevelModel.levelFromAssessmentScaled(8, 8, 600))
        // 接近满分且快速完成 → 9
        assertEquals(9, LevelModel.levelFromAssessmentScaled(8, 8, 200))
        // 全错 → 1 级
        assertEquals(1, LevelModel.levelFromAssessmentScaled(0, 8, 600))
        // 零出题兜底 → 1 级
        assertEquals(1, LevelModel.levelFromAssessmentScaled(0, 0, 600))
    }

    @Test
    fun `original assessment mapping unchanged`() {
        // 全套 10 题全对 = 20 分 → 8 级；快速 → 9
        assertEquals(8, LevelModel.levelFromAssessment(7, 2, 1, 600))
        assertEquals(9, LevelModel.levelFromAssessment(7, 2, 1, 200))
        assertEquals(1, LevelModel.levelFromAssessment(0, 0, 0, 600))
    }
}

class UcciConversionTest {

    @Test
    fun `ucci string converts to board coordinates`() {
        // h2e2: from = (x='h'-'a'=7, y=9-2=7), to = (4, 7)
        val (fx, fy) = PuzzleBank.positionFromUcci("h2e2")
        val (tx, ty) = PuzzleBank.targetFromUcci("h2e2")
        assertEquals(7, fx); assertEquals(7, fy)
        assertEquals(4, tx); assertEquals(7, ty)
    }

    @Test
    fun `rank 0 maps to row 9`() {
        val (fy) = Pair(PuzzleBank.positionFromUcci("a0b0").second, 0)
        assertEquals(9, fy)
        val (ty) = Pair(PuzzleBank.targetFromUcci("a0b0").second, 0)
        assertEquals(9, ty)
    }
}
