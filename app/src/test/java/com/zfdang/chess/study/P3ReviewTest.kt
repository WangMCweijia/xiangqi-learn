package com.zfdang.chess.study

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** P3：分级复盘、四维棋力、等级折线与最弱项加权（纯逻辑，不依赖 Android）。 */
class P3ReviewTest {

    private fun puzzle() = Puzzle(
        id = "p1",
        fen = "3k5/9/9/9/9/9/9/9/9/4K4 w - - 0 1",
        solution = listOf("h2e2", "h9g7", "h0g2"),
        uciMate = 3,
        steps = 3,
        theme = "闷杀",
        source = "test",
        alternatives = listOf(listOf("h0g2", "h9g7", "h2e2")),
        firstMoves = listOf("h2e2", "h0g2"),
    )

    // ---------- 分级复盘 ----------

    @Test
    fun `level 1 and 2 review only shows key mistake and better move`() {
        val note = ReviewCoach.review(1, puzzle(), listOf("a0a1"), revealed = false, usedHint = false)!!
        assertEquals(2, note.lines.size)
        assertTrue(note.lines[0].contains("关键错误"))
        assertTrue(note.lines[1].contains("更好走法"))
        assertFalse(note.lines.any { it.contains("战术归类") })
    }

    @Test
    fun `level 3 to 5 adds tactic category`() {
        val note = ReviewCoach.review(4, puzzle(), listOf("a0a1"), revealed = false, usedHint = false)!!
        assertEquals(3, note.lines.size)
        assertTrue(note.lines.any { it.contains("战术归类") })
        assertFalse(note.lines.any { it.contains("完整变化") })
    }

    @Test
    fun `level 6 plus adds candidates and line length`() {
        val note = ReviewCoach.review(7, puzzle(), listOf("a0a1"), revealed = false, usedHint = false)!!
        assertTrue(note.lines.any { it.contains("其他可行着法") })
        assertTrue(note.lines.any { it.contains("完整变化") })
    }

    @Test
    fun `no review when revealed or hinted or no wrong move`() {
        assertNull(ReviewCoach.review(5, puzzle(), listOf("a0a1"), revealed = true, usedHint = false))
        assertNull(ReviewCoach.review(5, puzzle(), listOf("a0a1"), revealed = false, usedHint = true))
        assertNull(ReviewCoach.review(5, puzzle(), emptyList(), revealed = false, usedHint = false))
    }

    // ---------- 四维棋力 ----------

    @Test
    fun `weakest ignores small samples and picks lowest accuracy`() {
        val state = ProgressState(
            recentAnswers = mapOf(
                StudyModule.OPENING to List(3) { false },
                StudyModule.MIDDLEGAME to listOf(true, true, true, true, false),
                StudyModule.ENDGAME to listOf(false, false),
            ),
            recentGames = listOf(1.0, 0.5),
        )
        assertEquals(StudyModule.OPENING, StrengthProfile.weakest(state))
        assertEquals(4, StrengthProfile.of(state).size)
        assertTrue(StrengthProfile.text(state).contains("开局 0%（3题）"))
    }

    @Test
    fun `weakest null when every sample is too small`() {
        val state = ProgressState(
            recentAnswers = mapOf(StudyModule.OPENING to listOf(true)),
            recentGames = listOf(1.0),
        )
        assertNull(StrengthProfile.weakest(state))
    }

    @Test
    fun `level trend maps levels to blocks and needs two points`() {
        assertNull(StrengthProfile.levelTrend(ProgressState()))

        val state = ProgressState(
            levelHistory = listOf(
                LevelChange(1, 1),
                LevelChange(2, 5),
                LevelChange(3, 9),
            ),
        )
        assertEquals("▁▄█", StrengthProfile.levelTrend(state))
    }

    // ---------- 主攻技能标注 ----------

    private fun recipe(focusSkillId: String?, focusModule: StudyModule?, focusLabel: String = "") =
        RecipeEngine.generate(
            level = 5,
            budgetMinutes = 30,
            moduleTiers = emptyMap(),
            errorRates = emptyMap(),
            dueReviewCount = 0,
            focusSkillId = focusSkillId,
            focusModule = focusModule,
            focusLabel = focusLabel,
        )

    @Test
    fun `focus skill marks its module and does not inflate item count`() {
        val baseline = recipe(null, null).tasks.first { it.module == StudyModule.MATE }
        val focused = recipe("mate-3", StudyModule.MATE, "三步杀")
        val task = focused.tasks.first { it.module == StudyModule.MATE }
        assertEquals(baseline.items, task.items)
        assertTrue(task.reason.contains("主攻 · 三步杀"))
        assertEquals("mate-3", focused.focusSkillId)
    }

    @Test
    fun `play module is never marked as focus`() {
        val baseline = recipe(null, null)
        val focused = recipe("mate-3", StudyModule.PLAY, "三步杀")
        assertEquals(
            baseline.tasks.first { it.module == StudyModule.PLAY }.items,
            focused.tasks.first { it.module == StudyModule.PLAY }.items,
        )
    }
}
