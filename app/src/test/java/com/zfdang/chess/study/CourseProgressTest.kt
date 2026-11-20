package com.zfdang.chess.study

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P2 课程门槛核心逻辑：技能达标、题库盘点、抽题放宽、模块解锁、晋级门槛与迁移。
 * 全部是纯函数，不依赖 Android。
 */
class CourseProgressTest {

    private val endgameFen = "3k5/9/9/9/9/9/9/9/9/4K4 w - - 0 1"
    private val middlegameFen = "rnbakabnr/9/1c5c1/p1p1p1p1p/9/9/P1P1P1P1P/1C5C1/9/RNBAKABNR w - - 0 1"

    private fun puzzle(
        id: String,
        steps: Int,
        fen: String = endgameFen,
        skills: List<String> = emptyList(),
    ) = Puzzle(
        id = id,
        fen = fen,
        solution = listOf("a0a1"),
        uciMate = steps,
        steps = steps,
        theme = "",
        source = "test",
        skills = skills,
    )

    // ---------- 技能达标 ----------

    @Test
    fun `mastery requires 10 answers, 80 percent and two days`() {
        assertFalse(SkillMastery.isMastered(null))
        assertFalse(SkillMastery.isMastered(SkillLog(List(9) { true }, listOf(1L, 2L))))
        assertFalse(SkillMastery.isMastered(SkillLog(List(10) { true }, listOf(1L))))
        assertFalse(SkillMastery.isMastered(SkillLog(List(10) { it < 7 }, listOf(1L, 2L))))
        assertTrue(SkillMastery.isMastered(SkillLog(List(10) { it < 8 }, listOf(1L, 2L))))
    }

    @Test
    fun `skill answers keep a rolling window and distinct days`() {
        var state = ProgressState()
        repeat(12) { state = ProgressTracker.recordSkillAnswer(state, "mate-1", it < 9, 100L) }
        val log = state.skills.getValue("mate-1")
        assertEquals(10, log.recent.size)
        assertEquals(1, log.days.size)
        assertFalse(SkillMastery.isMastered(log))

        state = ProgressTracker.recordSkillAnswer(state, "mate-1", true, 101L)
        assertEquals(2, state.skills.getValue("mate-1").days.size)
    }

    // ---------- 题库盘点与标签 ----------

    @Test
    fun `inventory reports target and gap per skill`() {
        val all = listOf(
            puzzle("m1", 1),
            puzzle("e1", 3),
            puzzle("x1", 2),
        )
        val inventory = Curriculum.inventory(all, Curriculum.of(1), openingCount = 4)
        val byId = inventory.skills.associateBy { it.skill.id }

        assertEquals(Curriculum.TARGET_PER_SKILL, byId.getValue("mate-1").target)
        assertEquals(1, byId.getValue("mate-1").available)
        assertEquals(7, byId.getValue("mate-1").gap)
        assertEquals(1, byId.getValue("endgame-1").available)
        assertEquals(4, byId.getValue("opening-rules").available)
        assertEquals(0, byId.getValue("theory-moves").available)
        assertEquals(8, byId.getValue("theory-moves").gap)
        assertEquals(4, inventory.totalSkills)
    }

    @Test
    fun `explicit skill tag wins over automatic rule`() {
        val tagged = puzzle("p1", 7, skills = listOf("mate-1"))
        val mate1 = Curriculum.of(1).skills.first { it.id == "mate-1" }
        val endgame1 = Curriculum.of(1).skills.first { it.id == "endgame-1" }

        assertTrue(SkillTags.matches(mate1, tagged))
        assertFalse(SkillTags.matches(endgame1, tagged))
    }

    @Test
    fun `manual correction overrides both tag and rule`() {
        val p = puzzle("p1", 1)
        val mate1 = Curriculum.of(1).skills.first { it.id == "mate-1" }
        val endgame1 = Curriculum.of(1).skills.first { it.id == "endgame-1" }
        val overrides = mapOf("p1" to listOf("endgame-1"))

        assertFalse(SkillTags.matches(mate1, p, overrides))
        assertTrue(SkillTags.matches(endgame1, p, overrides))
    }

    // ---------- 抽题 ----------

    @Test
    fun `pickForSkill relaxes step range and explains why`() {
        val mate1 = Curriculum.of(1).skills.first { it.id == "mate-1" }
        val all = listOf(puzzle("a", 2), puzzle("b", 2))

        val picks = PuzzleBank.pickForSkill(all, mate1, 3)

        assertEquals(2, picks.puzzles.size)
        assertTrue(picks.relaxed)
        assertTrue(picks.note.contains("放宽") || picks.note.contains("只有"))
    }

    @Test
    fun `pickForLevel fills the gate paper when course bank is short`() {
        val course = Curriculum.of(1)
        val all = listOf(puzzle("in", 1), puzzle("out", 8))

        val picked = PuzzleBank.pickForLevel(all, course, 2)

        assertEquals(2, picked.size)
        assertEquals(2, picked.map { it.id }.distinct().size)
    }

    // ---------- 晋级门槛 ----------

    @Test
    fun `current level needs mastery or placement before promotion`() {
        val state = ProgressState()

        val learning = CourseProgress.levelGate(state, 1, 1, 0)
        assertEquals(CourseProgress.LevelState.CURRENT_LEARNING, learning.state)
        assertFalse(learning.canPromote)
        assertTrue(learning.blockers.any { it.contains("定位验证") })
        assertEquals(4, learning.total)

        val verified = CourseProgress.levelGate(state, 1, 1, 1)
        assertEquals(CourseProgress.LevelState.CURRENT_READY, verified.state)
        assertTrue(verified.canPromote)

        val locked = CourseProgress.levelGate(state, 2, 1, 0)
        assertEquals(CourseProgress.LevelState.LOCKED, locked.state)
        assertFalse(locked.canPromote)
    }

    @Test
    fun `all skills mastered unlocks promotion without placement`() {
        var state = ProgressState()
        for (skill in Curriculum.of(1).skills) {
            repeat(10) { state = ProgressTracker.recordSkillAnswer(state, skill.id, it < 9, 10L + it % 2) }
        }
        val gate = CourseProgress.levelGate(state, 1, 1, 0)
        assertEquals(CourseProgress.LevelState.CURRENT_READY, gate.state)
        assertEquals(4, gate.mastered)
        assertTrue(gate.canPromote)
    }

    @Test
    fun `max level has no promotion`() {
        val gate = CourseProgress.levelGate(ProgressState(), 9, 9, 9)
        assertEquals(CourseProgress.LevelState.MAX_LEVEL, gate.state)
        assertFalse(gate.canPromote)
    }

    // ---------- 模块解锁 ----------

    @Test
    fun `middlegame module locks until level three`() {
        assertTrue(Curriculum.unlock(StudyModule.MATE, 1).unlocked)
        val locked = Curriculum.unlock(StudyModule.MIDDLEGAME, 2)
        assertFalse(locked.unlocked)
        assertEquals(3, locked.minLevel)
        assertTrue(locked.reason.isNotEmpty())
        assertTrue(Curriculum.unlock(StudyModule.MIDDLEGAME, 3).unlocked)
    }

    // ---------- 迁移 ----------

    @Test
    fun `migration marks levels below current as passed`() {
        assertEquals(5, CurriculumMigration.verifiedAfterUpgrade(6, 0))
        assertEquals(0, CurriculumMigration.verifiedAfterUpgrade(0, 0))
        assertEquals(7, CurriculumMigration.verifiedAfterUpgrade(6, 7))
        assertTrue(CurriculumMigration.needsMigration(Curriculum.VERSION - 1))
        assertFalse(CurriculumMigration.needsMigration(Curriculum.VERSION))
    }

    // ---------- 阶段配方 ----------

    @Test
    fun `enlighten recipe has no middlegame and opening is principles only`() {
        val recipe = RecipeEngine.generate(
            level = 1,
            budgetMinutes = 30,
            moduleTiers = emptyMap(),
            errorRates = emptyMap(),
            dueReviewCount = 0,
        )
        assertFalse(recipe.tasks.any { it.module == StudyModule.MIDDLEGAME })
        val opening = recipe.tasks.first { it.module == StudyModule.OPENING }
        assertTrue(opening.reason.contains("不出定式"))
    }
}
