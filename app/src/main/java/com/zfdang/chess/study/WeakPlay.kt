package com.zfdang.chess.study

import com.zfdang.chess.gamelogic.Move
import com.zfdang.chess.gamelogic.PvInfo
import kotlin.math.abs
import kotlin.math.exp
import kotlin.random.Random

/**
 * 人机难度档位。移植自 yingwang/chinese_chess_mobile 的 WeakPlay 校准数据：
 * Pikafish 没有 skill level 限制器，低难度 = 浅深度 + MultiPV 候选加权抽签。
 *
 * 校准基准（depth 3 初级，2026-10-03，30 局/档）：
 * depth 4 + 6 候选 + spread 60 ≈ 比初级低 325 Elo（胜率 13%）；spread 100 ≈ 0%。
 */
enum class AiTier(val label: String, val depth: Int, val maxPv: Int, val spreadCp: Int) {
    NEWBIE("新手", 3, 6, 120),
    EASY("入门", 4, 6, 60),
    NORMAL("初级", 6, 4, 30),
    MEDIUM("中级", 8, 1, 0),
    HARD("高级", 12, 1, 0),
    EXPERT("大师", 20, 1, 0);

    val useWeakPlay: Boolean get() = spreadCp > 0 && maxPv > 1

    companion object {
        /**
         * 学习等级(1-9) → AI 档位。对局胜率调档由 RecipeEngine/ProgressTracker 驱动。
         *
         * 刻意比旧映射再降一档：会做五步杀（测评 5-6 级）只说明计算力，不代表实战棋力，
         * 旧版直接上 depth 6 全强度（NORMAL），新手基本一盘都赢不了。
         * 现在 5 级仍是 EASY，7 级才到 NORMAL；EXPERT 只能手动选，不随等级自动出现。
         */
        fun fromStudyLevel(level: Int): AiTier = when (level) {
            in 1..3 -> NEWBIE
            in 4..5 -> EASY
            in 6..7 -> NORMAL
            8 -> MEDIUM
            else -> HARD
        }

        fun fromName(name: String?): AiTier? = entries.firstOrNull { it.name == name }
    }
}

/**
 * 弱手抽签：候选着按"与最佳的距离"指数加权随机抽取。
 * 有杀必走（漏杀不像弱，像坏了）；送杀的着法只要还有别的选择就不走。
 */
object WeakPlay {

    /** mate 折算到厘兵刻度：越近的杀分越高，任何杀都压过子力优势。 */
    private fun comparable(pv: PvInfo): Int {
        if (pv.isMate) return if (pv.score > 0) 30000 - 100 * abs(pv.score) else -30000 + 100 * abs(pv.score)
        return pv.score
    }

    /**
     * @param candidates MultiPV 候选（每项取 PV 首着）
     * @param spreadCp 控制随机性：差 spreadCp 的着法概率约为最佳的 1/e
     * @return 抽中的首着 UCCI 字符串；候选为空返回 null（调用方回退引擎首选）
     */
    @JvmOverloads
    fun pickUcci(candidates: List<PvInfo>, spreadCp: Int, random: Random = Random.Default): String? {
        val valid = candidates.filter { it.pv.isNotEmpty() }
        if (valid.isEmpty()) return null
        val uccis = valid.map { it.pv[0].getUCCIString() }
        val values = valid.map { comparable(it) }
        val best = values.max()
        // 我方能将死：不抽签，直接走杀（漏杀观感极差）
        if (valid.any { it.isMate && it.score > 0 }) {
            return uccis[values.indexOf(best)]
        }
        // 不送杀：避开"走完被对方将死"的候选（除非全是）
        val safeIdx = valid.indices.filter { !(valid[it].isMate && valid[it].score < 0) }
        val pool = safeIdx.ifEmpty { valid.indices.toList() }
        val weights = pool.map { exp(-(best - values[it]).toDouble() / spreadCp.coerceAtLeast(1)) }
        var r = random.nextDouble() * weights.sum()
        for ((k, i) in pool.withIndex()) {
            r -= weights[k]
            if (r <= 0) return uccis[i]
        }
        return uccis[pool.last()]
    }
}
