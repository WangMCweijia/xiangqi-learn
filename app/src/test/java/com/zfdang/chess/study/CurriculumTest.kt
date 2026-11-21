package com.zfdang.chess.study

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 九级课程表：结构完整性 + 题库盘点的筛选规则。 */
class CurriculumTest {

    // 8 子（少子力）：车炮兵 vs 士象将
    private val fewPieces = "3ak4/4a4/4b4/9/9/9/9/P3C4/4R4/4K4 w - - 0 1"

    // 26 子（多子力）：双车马炮全
    private val manyPieces = "r1ba1a3/4kn3/2n1b4/p1p1p3p/6p2/9/P1P1P1P1P/1C2B4/N2AB4/2R1K2R1 w - - 0 1"

    private fun puzzle(id: String, fen: String, steps: Int, motifs: List<String> = emptyList()) = Puzzle(
        id = id,
        fen = fen,
        solution = List(steps * 2 - 1) { "h2e2" },
        uciMate = steps,
        steps = steps,
        theme = "",
        source = "test",
        motifs = motifs,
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
    fun `every level exposes at least three drillable knowledge points`() {
        // P4 验收线：每级至少 3 个能落到题的知识点（题库技能或开局题库）
        Curriculum.allLevels().forEach { course ->
            val drillable = course.skills.count {
                it.bank != null || it.domain == SkillDomain.OPENING
            }
            assertTrue(
                "level ${course.level} 只有 $drillable 个可练知识点，少于 3 个",
                drillable >= 3,
            )
        }
    }

    @Test
    fun `six tactic motifs are wired to curriculum skills`() {
        assertEquals(6, TacticMotifs.ALL.size)
        TacticMotifs.ALL.forEach { motif ->
            val skill = Curriculum.tacticSkill(motif.id)
            assertNotNull("战术主题 ${motif.id} 没有对应课程技能", skill)
            assertEquals(SkillDomain.TACTICS, skill!!.domain)
        }
        // 除"战术综合"外，每个中局战术技能都必须指向一个具体主题
        Curriculum.allLevels().flatMap { it.skillsOf(SkillDomain.TACTICS) }
            .filter { it.id != "tactics-7" }
            .forEach { assertNotNull("${it.id} 缺少战术主题标签", it.bank?.motif) }
    }

    @Test
    fun `motif tags only match puzzles carrying the motif`() {
        val pinned = puzzle("pin", manyPieces, 4, motifs = listOf("pin", "tempo"))
        val plain = puzzle("plain", manyPieces, 4)
        assertTrue(BankTag(2, 5, motif = TacticMotifs.PIN).matches(pinned))
        assertTrue(!BankTag(2, 5, motif = TacticMotifs.PIN).matches(plain))
        assertTrue(!BankTag(2, 5, motif = TacticMotifs.DISCOVERY).matches(pinned))
    }

    @Test
    fun `replay skills are backed by real-game fragments`() {
        val replay = Curriculum.allLevels().flatMap { it.skillsOf(SkillDomain.REPLAY) }
        assertTrue("课程里没有打谱技能", replay.isNotEmpty())
        replay.forEach { skill ->
            assertEquals(SkillDomain.REPLAY, skill.domain)
            assertEquals(PuzzleBank.GAME_FRAGMENT_THEME, skill.bank?.theme)
            assertTrue("${skill.id} 的步数范围不合法", (skill.bank?.minSteps ?: 0) >= 1)
        }
        val fragment = puzzle("g1", manyPieces, 3).copy(theme = PuzzleBank.GAME_FRAGMENT_THEME)
        assertTrue(BankTag(3, 3, theme = PuzzleBank.GAME_FRAGMENT_THEME).matches(fragment))
        assertTrue(!BankTag(3, 3, theme = PuzzleBank.GAME_FRAGMENT_THEME).matches(puzzle("g2", manyPieces, 3)))
    }

    @Test
    fun `material tag only matches the attacking side`() {
        val horseCannon = "3k5/9/9/9/9/9/9/4N4/9/2C1K4 w - - 0 1"
        val horseOnly = "3k5/9/9/9/9/9/9/4N4/9/4K4 w - - 0 1"
        val blackHorseCannon = "3k5/9/9/9/9/9/9/4n4/9/2c1K4 w - - 0 1"
        val tag = BankTag(1, 9, pieces = setOf('N', 'C'))
        assertTrue(tag.matches(puzzle("a", horseCannon, 5)))
        assertTrue(!tag.matches(puzzle("b", horseOnly, 5)))
        // 黑方有马炮不算：课程说的是"我方用马炮收宫"。
        assertTrue(!tag.matches(puzzle("c", blackHorseCannon, 5)))
    }

    @Test
    fun `endgame skills filter by their own material`() {
        val maPao = Curriculum.of(4).skills.first { it.id == "endgame-4" }.bank!!
        assertTrue(maPao.matches(puzzle("a", "3k5/9/9/9/9/9/9/4N4/9/2C1K4 w - - 0 1", 5)))
        assertTrue(!maPao.matches(puzzle("b", "3k5/9/9/9/9/9/9/4R4/9/2C1K4 w - - 0 1", 5)))
    }

    @Test
    fun `pickForSkill returns only the requested tactic motif`() {
        val all = listOf(
            puzzle("p1", manyPieces, 4, motifs = listOf("pin")),
            puzzle("p2", manyPieces, 4, motifs = listOf("pin")),
            puzzle("p3", manyPieces, 4, motifs = listOf("discovery")),
        )
        val skill = Curriculum.tacticSkill(TacticMotifs.PIN)!!
        val picks = PuzzleBank.pickForSkill(all, skill, 2)
        assertEquals(2, picks.puzzles.size)
        assertTrue(picks.puzzles.all { TacticMotifs.PIN in it.motifs })
    }

    @Test
    fun `replay skill picks only game fragments`() {
        val fragment = puzzle("g1", fewPieces, 3).copy(theme = PuzzleBank.GAME_FRAGMENT_THEME)
        val bookPuzzle = puzzle("b1", fewPieces, 3)
        val skill = Curriculum.of(7).skillsOf(SkillDomain.REPLAY).first()
        val picks = PuzzleBank.pickForSkill(listOf(fragment, bookPuzzle), skill, 1)
        assertEquals(listOf("g1"), picks.puzzles.map { it.id })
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
        // 2 级：二步杀（2..2）+ 车兵收宫（ENDGAME 3..4）+ 开局常识
        val inv = Curriculum.inventory(all, Curriculum.of(2), openingCount = 7)
        val mate2 = inv.skills.single { it.skill.id == "mate-2" }
        assertEquals(1, mate2.available)
        // ENDGAME 要求子力 ≤10：两道路多子的四步杀不算进来；五步残局也超出本级范围
        val endgame2 = inv.skills.single { it.skill.id == "endgame-2" }
        assertEquals(1, endgame2.available)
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
