package com.zfdang.chess.study

import kotlin.random.Random

/**
 * 抽题去重：优先取最近 [windowDays] 天没出过的题，池子不够时按最久未出补足。
 *
 * 题库扩充后仍会有小池子技能（例如某个残局子力组合只有几十题），
 * 这里保证"题库够大时绝不重复、题库不够时优先轮换最久没练的"。
 */
object PuzzlePicker {

    /** 默认回看窗口：10 天。每天 8 题时，一个技能约有 80 题就能整轮不重复。 */
    const val WINDOW_DAYS = 10

    fun choose(
        pool: List<Puzzle>,
        count: Int,
        recent: Map<String, Long> = emptyMap(),
        today: Long = Long.MIN_VALUE,
        windowDays: Int = WINDOW_DAYS,
        rng: Random = Random,
    ): List<Puzzle> {
        if (count <= 0 || pool.isEmpty()) return emptyList()
        if (recent.isEmpty() || today == Long.MIN_VALUE) {
            return pool.shuffled(rng).take(count)
        }
        val cutoff = today - windowDays
        val (fresh, stale) = pool.partition { (recent[it.id] ?: Long.MIN_VALUE) < cutoff }
        val picked = ArrayList<Puzzle>(minOf(count, pool.size))
        fresh.shuffled(rng).forEach { if (picked.size < count) picked.add(it) }
        if (picked.size < count) {
            stale.sortedBy { recent[it.id] ?: Long.MIN_VALUE }
                .forEach { if (picked.size < count) picked.add(it) }
        }
        return picked
    }
}
