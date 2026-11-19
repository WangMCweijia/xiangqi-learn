package com.zfdang.chess.study

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** 中局/残局题材筛选 + 开局常识题的正确性约束。 */
class StudyModulesTest {

    private fun puzzle(id: String, fen: String, steps: Int) = Puzzle(
        id = id,
        fen = fen,
        solution = List(steps * 2 - 1) { "h2e2" },
        uciMate = steps,
        steps = steps,
        theme = "",
        source = "test",
    )

    // 9 子：车马炮兵 vs 士象将
    private val fewPieces = "3ak4/4a4/4b4/9/9/9/9/4C4/4R4/4K4 w - - 0 1"
    // 20 子：双车马炮全
    private val manyPieces = "r1ba1a3/4kn3/2n1b4/p1p1p3p/6p2/9/P1P1P1P1P/1C2B4/N2AB4/2R1K2R1 w - - 0 1"

    @Test
    fun `piece count is read from fen board part`() {
        assertEquals(7, Puzzle.countPieces(fewPieces))
        assertEquals(26, Puzzle.countPieces(manyPieces))
        // 只数棋盘部分，不吃后半段的 "w - - 0 1"
        assertEquals(0, Puzzle.countPieces("9/9/9/9/9/9/9/9/9/9 w - - 0 1"))
    }

    @Test
    fun `endgame category keeps few pieces and non trivial mates`() {
        val all = listOf(
            puzzle("e1", fewPieces, 3),
            puzzle("e2", fewPieces, 2),      // 太浅，不算残局收束
            puzzle("m1", manyPieces, 5),
        )
        val endgame = PuzzleBank.filterCategory(all, PuzzleCategory.ENDGAME).map { it.id }
        assertEquals(listOf("e1"), endgame)
    }

    @Test
    fun `middlegame category keeps many pieces and multi move attack`() {
        val all = listOf(
            puzzle("m1", manyPieces, 5),
            puzzle("m2", manyPieces, 2),     // 子多但只是浅杀，不入中局档
            puzzle("e1", fewPieces, 5),
        )
        val mid = PuzzleBank.filterCategory(all, PuzzleCategory.MIDDLEGAME).map { it.id }
        assertEquals(listOf("m1"), mid)
    }

    @Test
    fun `mate category does not filter anything out`() {
        val all = listOf(puzzle("a", fewPieces, 1), puzzle("b", manyPieces, 7))
        assertEquals(all.size, PuzzleBank.filterCategory(all, PuzzleCategory.MATE).size)
    }

    @Test
    fun `pick by category never returns more than asked and prefers in category`() {
        val all = (1..30).map { puzzle("e$it", fewPieces, 3 + it % 4) } +
            (1..10).map { puzzle("m$it", manyPieces, 4 + it % 3) }
        val endgame = PuzzleBank.pickCategory(all, PuzzleCategory.ENDGAME, 6, level = 5, rng = Random(1))
        assertEquals(6, endgame.size)
        assertTrue(endgame.all { it.pieceCount <= 10 })
    }

    @Test
    fun `pick by category falls back to whole category when difficulty slice is too thin`() {
        // 只有 1 道题时，等级收窄也不该把唯一的题筛掉（否则用户点进去是空的）
        val all = listOf(puzzle("only", fewPieces, 5))
        val picked = PuzzleBank.pickCategory(all, PuzzleCategory.ENDGAME, 6, level = 9, rng = Random(1))
        assertEquals(1, picked.size)
        assertEquals("only", picked[0].id)
    }

    @Test
    fun `opening questions keep the same correct answer after shuffling options`() {
        // 同一道题反复抽取，正确答案文本必须始终一致 —— 洗牌若写错，这里立刻暴露
        val answerByQuestion = mutableMapOf<String, String>()
        repeat(80) {
            OpeningQuestions.pickMany(10, Random(it)).forEach { q ->
                val answer = q.options[q.answerIndex]
                val previous = answerByQuestion.put(q.question, answer)
                assertEquals("题目『${q.question}』的正确项在洗牌后变了", previous ?: answer, answer)
            }
        }
        assertEquals(10, answerByQuestion.size)
    }

    @Test
    fun `pickMany returns distinct questions with four options each`() {
        val got = OpeningQuestions.pickMany(5, Random(3))
        assertEquals(5, got.size)
        assertEquals(5, got.map { it.question }.distinct().size)
        got.forEach { q ->
            assertEquals(4, q.options.size)
            assertTrue(q.answerIndex in q.options.indices)
        }
    }

    @Test
    fun `pickMany never asks for more questions than the bank has`() {
        val got = OpeningQuestions.pickMany(999, Random(1))
        assertTrue(got.isNotEmpty())
        assertTrue(got.size <= 10)
    }

    @Test
    fun `every opening question has a stable unique id and can be looked up`() {
        // 错题本靠题号把原题找回来，题号必须唯一且洗牌后不变
        val all = OpeningQuestions.pickMany(999, Random(7))
        assertEquals(all.size, all.map { it.id }.distinct().size)
        all.forEach { q ->
            assertTrue(q.id.startsWith("opening-"))
            // 洗牌后按 id 取回来，题目文本必须还是同一道
            assertEquals(q.question, OpeningQuestions.byId(q.id)?.question)
        }
    }

    @Test
    fun `wrong answer book entry remembers its module`() {
        var state = ProgressState()
        state = ProgressTracker.recordAnswer(state, StudyModule.OPENING, false, 100, "opening-01")
        state = ProgressTracker.recordAnswer(state, StudyModule.ENDGAME, false, 100, "mate-0002")
        val opening = state.reviewQueue.single { it.puzzleId == "opening-01" }
        val endgame = state.reviewQueue.single { it.puzzleId == "mate-0002" }
        assertEquals(StudyModule.OPENING, opening.module)
        assertEquals(StudyModule.ENDGAME, endgame.module)
        // 错题本展示全量，不只看今日到期
        assertEquals(2, ProgressTracker.allReviewItems(state).size)
    }

    @Test
    fun `wrong book keeps counting after the review item graduates`() {
        var state = ProgressState()
        state = ProgressTracker.recordAnswer(state, StudyModule.MATE, false, 100, "mate-a")
        state = ProgressTracker.recordAnswer(state, StudyModule.MATE, false, 100, "mate-b")
        state = ProgressTracker.recordAnswer(state, StudyModule.MATE, false, 101, "mate-a")
        // 复习队列里做对才毕业；普通练习做对不动队列
        state = ProgressTracker.settleReview(state, 102, listOf("mate-a" to true))

        // 队列里做对就毕业，但长期账本不清零
        assertTrue(state.reviewQueue.none { it.puzzleId == "mate-a" })
        assertEquals(2, state.wrongBook.single { it.puzzleId == "mate-a" }.wrongCount)
        // 排行榜按错误次数降序，错的多的排前面
        assertEquals(listOf("mate-a", "mate-b"), ProgressTracker.wrongRanking(state).map { it.puzzleId })
    }

    @Test
    fun `settleReview counts repeated mistakes even outside the daily queue`() {
        // 按排行榜重练时，条目可能不在今日队列里；再次做错仍要累计
        var state = ProgressState(wrongBook = listOf(WrongItem("mate-x", StudyModule.MATE, 2, 10)))
        state = ProgressTracker.settleReview(state, 11, listOf("mate-x" to false))
        assertEquals(3, state.wrongBook.single().wrongCount)
        assertEquals(11, state.wrongBook.single().lastWrongDay)
    }
}
