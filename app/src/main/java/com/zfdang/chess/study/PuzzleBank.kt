package com.zfdang.chess.study

import android.content.Context
import org.json.JSONObject
import kotlin.random.Random

/** 一道题（与 tools/pipe/build_mate_puzzles.py 输出格式对应）。 */
data class Puzzle(
    val id: String,
    val fen: String,
    /** 正解着法序列（UCCI/ICCS，如 ["h2e2", "h9g7"]），奇数位为攻方着法。 */
    val solution: List<String>,
    /** 引擎判定的 UCI mate 步数（1 = 一步杀）。 */
    val uciMate: Int,
    /** 攻方连杀步数。 */
    val steps: Int,
    /** 杀法主题（来自古谱目录名），可能为空。 */
    val theme: String,
    val source: String,
)

/**
 * 题库加载：assets/study/puzzles_mate.json（构建流水线产物，随包发布）。
 * 文件缺失（题库尚未生成）时返回空库，UI 显示"题库准备中"。
 */
object PuzzleBank {

    private var cached: List<Puzzle>? = null

    fun load(context: Context): List<Puzzle> {
        cached?.let { return it }
        val puzzles = try {
            context.assets.open("study/puzzles_mate.json").bufferedReader().use { reader ->
                val obj = JSONObject(reader.readText())
                val arr = obj.getJSONArray("puzzles")
                (0 until arr.length()).mapNotNull { i ->
                    val p = arr.getJSONObject(i)
                    Puzzle(
                        id = p.getString("id"),
                        fen = p.getString("fen"),
                        solution = (0 until p.getJSONArray("solution").length())
                            .map { p.getJSONArray("solution").getString(it) },
                        uciMate = p.optInt("uciMate", 0),
                        steps = p.optInt("steps", 0),
                        theme = p.optString("theme", ""),
                        source = p.optString("source", ""),
                    )
                }
            }
        } catch (e: Exception) {
            emptyList()
        }
        cached = puzzles
        return puzzles
    }

    fun isAvailable(context: Context): Boolean = load(context).isNotEmpty()

    fun puzzleCount(context: Context): Int = load(context).size

    /**
     * 按步数抽题（不重复）。
     * @param steps 连杀步数（1=一步杀）；0 = 不限步数
     * @param count 需要题数；题库不足时返回全部可用题
     */
    fun pick(context: Context, steps: Int, count: Int, rng: Random = Random): List<Puzzle> {
        val pool = load(context).filter { steps == 0 || it.steps == steps }
        return pool.shuffled(rng).take(count)
    }

    /**
     * 按步数区间抽题：训练用。题库里某一档的题量可能很薄（如一步杀只有十几道），
     * 用区间取题既保证题量，也能让难度平滑过渡。
     */
    fun pickRange(context: Context, minSteps: Int, maxSteps: Int, count: Int, rng: Random = Random): List<Puzzle> {
        val pool = load(context).filter { it.steps in minSteps..maxSteps }
        return pool.shuffled(rng).take(count)
    }

    /** UCCI/ICCS 着法字符串（如 "h2e2"）→ 起终点（x=列0-8, y=行0-9，y=0 黑方底线）。 */
    fun positionFromUcci(ucci: String): Pair<Int, Int> {
        require(ucci.length >= 4) { "bad ucci: $ucci" }
        val fromX = ucci[0] - 'a'
        val fromY = 9 - (ucci[1] - '0')
        return Pair(fromX, fromY)
    }

    fun targetFromUcci(ucci: String): Pair<Int, Int> {
        require(ucci.length >= 4) { "bad ucci: $ucci" }
        val toX = ucci[2] - 'a'
        val toY = 9 - (ucci[3] - '0')
        return Pair(toX, toY)
    }
}
