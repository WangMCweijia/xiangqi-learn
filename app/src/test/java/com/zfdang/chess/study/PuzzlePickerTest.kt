package com.zfdang.chess.study

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 抽题去重：最近窗口内的题优先排除，池子不够时按最久未出补足。 */
class PuzzlePickerTest {

    private fun puzzle(id: String) = Puzzle(
        id = id,
        fen = "3k5/9/9/9/9/9/9/9/9/4K4 w - - 0 1",
        solution = listOf("h2e2", "h9g7", "h0g2"),
        uciMate = 3,
        steps = 3,
        theme = "",
        source = "test",
    )

    @Test
    fun `recent puzzles are excluded when pool is large enough`() {
        val pool = (1..20).map { puzzle("p$it") }
        val recent = mapOf("p1" to 100L, "p2" to 99L, "p3" to 98L)
        val picked = PuzzlePicker.choose(pool, 10, recent, today = 100L, windowDays = 10)
        assertEquals(10, picked.size)
        assertTrue(picked.none { it.id in setOf("p1", "p2", "p3") })
        assertEquals(10, picked.map { it.id }.distinct().size)
    }

    @Test
    fun `window boundary is respected`() {
        val pool = listOf(puzzle("old"), puzzle("edge"), puzzle("new"))
        val recent = mapOf("old" to 80L, "edge" to 90L)
        val picked = PuzzlePicker.choose(pool, 3, recent, today = 100L, windowDays = 10)
        // cutoff = 90：old 已出窗口，edge 仍在窗口内，new 从未出现
        assertEquals(3, picked.size)
        assertEquals("edge", picked.last().id)
        assertTrue(picked.take(2).any { it.id == "new" })
        assertTrue(picked.take(2).any { it.id == "old" })
    }

    @Test
    fun `fills from least recently seen when fresh pool is short`() {
        val pool = (1..5).map { puzzle("p$it") }
        val recent = mapOf("p1" to 100L, "p2" to 95L, "p3" to 90L, "p4" to 85L)
        val picked = PuzzlePicker.choose(pool, 5, recent, today = 100L, windowDays = 10)
        assertEquals(5, picked.size)
        // p5 是新题排最前；p1 最近出过，只能最后补
        assertEquals("p5", picked.first().id)
        assertEquals("p1", picked.last().id)
        assertFalse(picked.take(3).any { it.id == "p1" })
    }

    @Test
    fun `empty recent behaves like plain shuffle`() {
        val pool = (1..10).map { puzzle("p$it") }
        val picked = PuzzlePicker.choose(pool, 6, emptyMap(), today = 100L)
        assertEquals(6, picked.size)
        assertEquals(6, picked.map { it.id }.distinct().size)
    }
}
