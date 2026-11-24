package com.zfdang.chess.study

import kotlin.math.abs
import kotlin.math.max

/**
 * 一盘实战的诊断摘要（只存摘要，不存完整着法树）。
 *
 * 评估来自对局过程中引擎写入每个局面 [com.zfdang.chess.gamelogic.Board.score]，
 * 终局时一次性算出各阶段"用户视角的评估损失"，避免在走子热路径里做额外计算。
 */
data class GameRecord(
    val day: Long,
    val result: Double,
    val opponentTier: String,
    /** 对手约等于几级（由 AI 档位换算）。 */
    val opponentLevel: Int,
    /** 用户当时的等级。 */
    val userLevel: Int,
    val moves: Int,
    val finalFen: String,
    /** 开局（≤12 回合）用户视角累计损失（单位：兵）。 */
    val openingLoss: Double = 0.0,
    /** 中局（13–40 回合）累计损失。 */
    val middlegameLoss: Double = 0.0,
    /** 残局（41 回合后，或子力 ≤10）累计损失。 */
    val endgameLoss: Double = 0.0,
    /** 单步掉 1.5–3.0 兵记为失误。 */
    val mistakes: Int = 0,
    /** 单步掉 ≥3.0 兵记为大漏。 */
    val blunders: Int = 0,
    /** 曾有明显杀分（≥+8）却丢回 3 兵以内。 */
    val missedMate: Boolean = false,
    /** 进入残局时优势 ≥+1.5，最终却和棋或输棋。 */
    val conversionFailure: Boolean = false,
)

/** 实战诊断的聚合结论。 */
data class GameDiagnosisSummary(
    val games: Int,
    val openingLoss: Double,
    val middlegameLoss: Double,
    val endgameLoss: Double,
    val blunders: Int,
    val mistakes: Int,
    val missedMates: Int,
    val conversionFailures: Int,
    /** 难度不匹配：近 5 盘对手比自己高 ≥2 级。 */
    val difficultyMismatch: Boolean,
    /** 损失最大的阶段（null = 样本不足或没有明显阶段）。 */
    val worstPhase: StudyModule?,
    val text: String,
)

object GameDiagnosis {

    /** 开局：前 12 回合（24 个半回合）。 */
    const val OPENING_PLIES = 24

    /** 中局结束：第 40 回合（80 个半回合）。 */
    const val MIDDLEGAME_PLIES = 80

    /** 残局子力阈值（双方棋子总数）。 */
    const val ENDGAME_PIECES = 10

    /** 单步损失 ≥1.5 兵 = 失误，≥3.0 兵 = 大漏。 */
    const val MISTAKE_LOSS = 1.5
    const val BLUNDER_LOSS = 3.0

    /** 进入残局时的优势阈值：优势 ≥1.5 兵却没赢下来，记为优势转化失败。 */
    const val CONVERSION_EDGE = 1.5

    /** 从整局评估序列生成一条记录。 */
    fun analyze(
        humanRed: Boolean,
        result: Double,
        day: Long,
        opponentTier: String,
        opponentLevel: Int,
        userLevel: Int,
        /** 每个局面（含起始局面）红方视角评估；长度 = 着法数 + 1。 */
        scores: List<Float>,
        /** 每个局面的双方棋子总数；长度与 [scores] 一致。 */
        pieces: List<Int>,
        finalFen: String,
    ): GameRecord {
        var openingLoss = 0.0
        var middlegameLoss = 0.0
        var endgameLoss = 0.0
        var mistakes = 0
        var blunders = 0
        var missedMate = false
        var conversionFailure = false
        var endgameEdge: Double? = null

        val moves = (scores.size - 1).coerceAtLeast(0)
        for (k in 1..moves) {
            val before = humanScore(scores[k - 1], humanRed)
            val after = humanScore(scores[k], humanRed)
            if (before == null || after == null) continue
            val isEndgame = k > MIDDLEGAME_PLIES || pieces.getOrNull(k)?.let { it <= ENDGAME_PIECES } == true
            if (isEndgame && endgameEdge == null) endgameEdge = before
            // 只有用户走的半回合计入损失：第 1 手红方走，奇数手 = 红方。
            val humanMoved = (k % 2 == 1) == humanRed
            if (!humanMoved) continue
            val loss = max(0.0, before - after)
            when {
                isEndgame -> endgameLoss += loss
                k <= OPENING_PLIES -> openingLoss += loss
                else -> middlegameLoss += loss
            }
            if (loss >= BLUNDER_LOSS) blunders++
            else if (loss >= MISTAKE_LOSS) mistakes++
            // 漏杀：明显杀分（+8 以上）一步丢回 3 兵以内。
            if (before >= 8.0 && after < 3.0) missedMate = true
        }
        if (endgameEdge != null && endgameEdge >= CONVERSION_EDGE && result <= 0.5) {
            conversionFailure = true
        }

        return GameRecord(
            day = day,
            result = result,
            opponentTier = opponentTier,
            opponentLevel = opponentLevel,
            userLevel = userLevel,
            moves = moves,
            finalFen = finalFen,
            openingLoss = round1(openingLoss),
            middlegameLoss = round1(middlegameLoss),
            endgameLoss = round1(endgameLoss),
            mistakes = mistakes,
            blunders = blunders,
            missedMate = missedMate,
            conversionFailure = conversionFailure,
        )
    }

    /** 红方视角评估 → 用户视角；非有限值返回 null（引擎还没算出来）。 */
    private fun humanScore(score: Float, humanRed: Boolean): Double? {
        if (!score.isFinite()) return null
        return if (humanRed) score.toDouble() else -score.toDouble()
    }

    private fun round1(value: Double): Double = (value * 10).toInt() / 10.0

    /** 最近几盘的聚合诊断；没有记录时 text 为空。 */
    fun summarize(records: List<GameRecord>, window: Int = 5): GameDiagnosisSummary {
        val recent = records.takeLast(window)
        if (recent.isEmpty()) {
            return GameDiagnosisSummary(0, 0.0, 0.0, 0.0, 0, 0, 0, 0, false, null, "")
        }
        val opening = recent.sumOf { it.openingLoss }
        val middlegame = recent.sumOf { it.middlegameLoss }
        val endgame = recent.sumOf { it.endgameLoss }
        val blunders = recent.sumOf { it.blunders }
        val mistakes = recent.sumOf { it.mistakes }
        val missedMates = recent.count { it.missedMate }
        val conversions = recent.count { it.conversionFailure }
        val mismatch = recent.size >= 3 && recent.all { it.opponentLevel - it.userLevel >= 2 }
        val worst = listOf(
            StudyModule.OPENING to opening,
            StudyModule.MIDDLEGAME to middlegame,
            StudyModule.ENDGAME to endgame,
        ).filter { it.second > 0.0 }.maxByOrNull { it.second }?.first
        val text = buildString {
            append("近 ${recent.size} 盘：开局失分 ${fmt(opening)}、中局失分 ${fmt(middlegame)}、")
            append(if (endgame < 0.05) "残局未失分" else "残局失分 ${fmt(endgame)}")
            if (blunders + mistakes > 0) {
                append("；大漏 $blunders 次、失误 $mistakes 次")
            }
            if (missedMates > 0) append("；漏杀 $missedMates 盘")
            if (conversions > 0) append("；优势没转化 $conversions 盘")
            worst?.let { append("。最该补：${RecipeEngine.label(it)}") }
        }
        return GameDiagnosisSummary(
            games = recent.size,
            openingLoss = round1(opening),
            middlegameLoss = round1(middlegame),
            endgameLoss = round1(endgame),
            blunders = blunders,
            mistakes = mistakes,
            missedMates = missedMates,
            conversionFailures = conversions,
            difficultyMismatch = mismatch,
            worstPhase = worst,
            text = text,
        )
    }

    private fun fmt(value: Double): String =
        if (abs(value - value.toInt()) < 0.05) value.toInt().toString() else "%.1f".format(value)

    /** AI 档位 → 约等于几级（与每日训练页的对手说明保持一致）。 */
    fun opponentLevelOf(tier: AiTier?): Int = when (tier) {
        AiTier.NEWBIE -> 2
        AiTier.EASY -> 4
        AiTier.NORMAL -> 6
        AiTier.MEDIUM -> 8
        AiTier.HARD, AiTier.EXPERT -> 9
        null -> 0
    }
}
