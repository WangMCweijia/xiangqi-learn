package com.zfdang.chess.study

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 九级课程表：结构完整性 + 题库盘点的筛选规则。 */
class CurriculumTest {

    // 7 子（少子力）：车炮兵 vs 士象将
    private val fewPieces = "3ak4/4a4/4b4/9/9/9/9/4C4/4R4/4K4 w - - 0 1"

    // 26 子（多子力）：双车马炮全
    private val manyPieces = "r1ba1a3/4kn3/2n1b4/p1p1p3p/6p2/9/P1P1P1P1P/1C2B4/N2AB4/2R1K2R1 w - - 0 1"

    private fun puzzle(id: String, fen: String, steps: Int) = Puzzle(
        id = id,
        fen = fen,
        solution = List(steps * 2 - 1) { "h2e2" },
        uciMate = steps,
        steps = steps,
        theme = "",
        source = "test",
    )

    @Test
    fun `all nine levels are defined and ordered`() {
        assertEquals((1..9).toList(), Curriculum.allLevels().map { it.level })
        Curriculum.allLevels().forEach { course ->
            assertTrue("level ${course.level} has no skill", course.skills.isNotEmpty())
        }
    }

    @Test
    fun `stage mapping covers every level`() {
        assertEquals(CurriculumStage.ENLIGHTEN, CurriculumStage.of(1))
        assertEquals(CurriculumStage.ENLIGHTEN, CurriculumStage.of(2))
        assertEquals(CurriculumStage.BEGINNER, CurriculumStage.of(3))
        assertEquals(CurriculumStage.BEGINNER, CurriculumStage.of(4))
        assertEquals(CurriculumStage.ELEMENTARY, CurriculumStage.of(5))
        assertEquals(CurriculumStage.ELEMENTARY, CurriculumStage.of(6))
        assertEquals(CurriculumStage.INTERMEDIATE, CurriculumStage.of(7))
        assertEquals(CurriculumStage.INTERMEDIATE, CurriculumStage.of(8))
        assertEquals(CurriculumStage.ADVANCED, CurriculumStage.of(9))
        // 越界等级收敛到边界课程，不抛异常
        assertEquals(1, Curriculum.of(0).level)
        assertEquals(9, Curriculum.of(99).level)
    }

    @Test
    fun `skill ids are unique across the whole curriculum`() {
        val ids = Curriculum.allLevels().flatMap { course -> course.skills.map { it.id } }
        assertEquals(ids.size, ids.distinct().size)
    }

    @Test
    fun `every level teaches mate and opening`() {
        Curriculum.allLevels().forEach { course ->
            assertNotNull(
                "level ${course.level} 缺少杀法技能",
                course.skillsOf(SkillDomain.MATE).firstOrNull(),
            )
            assertNotNull(
                "level ${course.level} 缺少开局技能",
                course.skillsOf(SkillDomain.OPENING).firstOrNull(),
            )
        }
    }

    @Test
    fun `replay is not taught at the very beginning`() {
        // 打谱放在最后：1–4 级不开打谱技能
        (1..4).forEach { level ->
            assertTrue(
                "level $level 不应有打谱技能",
                Curriculum.of(level).skillsOf(SkillDomain.REPLAY).isEmpty(),
            )
        }
        assertTrue(Curriculum.of(5).skillsOf(SkillDomain.REPLAY).isNotEmpty())
    }

    @Test
    fun `inventory counts mate by step range`() {
        val all = listOf(
            puzzle("s2", manyPieces, 2),
            puzzle("s3", manyPieces, 3),
            puzzle("s4", fewPieces, 4),
            puzzle("s5", fewPieces, 5),
            puzzle("s4b", manyPieces, 4),
        )
        // 2 级：二步杀（2..2）+ 车兵收宫（ENDGAME 4..5）+ 开局常识
        val inv = Curriculum.inventory(all, Curriculum.of(2), openingCount = 7)
        val mate2 = inv.skills.single { it.skill.id == "mate-2" }
        assertEquals(1, mate2.available)
        // ENDGAME 要求子力 ≤10：两道路多子的四步杀不算进来
        val endgame2 = inv.skills.single { it.skill.id == "endgame-2" }
        assertEquals(2, endgame2.available)
        val opening = inv.skills.single { it.skill.id == "opening-taboo" }
        assertEquals(7, opening.available)
    }

    @Test
    fun `skills without bank tags report zero instead of borrowing mate puzzles`() {
        val all = listOf(puzzle("s1", fewPieces, 1), puzzle("s3", manyPieces, 3))
        val inv = Curriculum.inventory(all, Curriculum.of(1), openingCount = 0)
        val theory = inv.skills.single { it.skill.id == "theory-moves" }
        assertEquals(0, theory.available)
        assertEquals(1, inv.skills.single { it.skill.id == "mate-1" }.available)
    }

    @Test
    fun `covered count only includes puzzles matching the level skills`() {
        // 1 级只覆盖一步杀；8 步杀题不属于本级任一技能，不能算进"可练题数"
        val easy = puzzle("easy", fewPieces, 1)
        val tooHard = puzzle("hard", manyPieces, 8)
        assertEquals(1, Curriculum.coveredCount(listOf(easy, tooHard), Curriculum.of(1)))
        // 题库总题量仍然如实统计
        assertTrue(Curriculum.bankSummary(listOf(easy, tooHard), 1).contains("题库共 2 题"))
    }

    @Test
    fun `opening questions are counted from the bank`() {
        assertEquals(10, OpeningQuestions.count())
        val inv = Curriculum.inventory(emptyList(), Curriculum.of(1))
        assertEquals(
            OpeningQuestions.count(),
            inv.skills.single { it.skill.id == "opening-rules" }.available,
        )
    }

    @Test
    fun `bank summary mentions current level coverage`() {
        val all = listOf(puzzle("s1", fewPieces, 1), puzzle("s2", manyPieces, 2))
        val summary = Curriculum.bankSummary(all, 1)
        assertTrue(summary.contains("题库共 2 题"))
        assertTrue(summary.contains("本级课程可练 1 题"))
    }
}
