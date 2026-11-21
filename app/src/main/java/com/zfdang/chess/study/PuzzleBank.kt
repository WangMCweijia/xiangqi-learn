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
    /**
     * 经 verify_alts.py 校验过的备选正解线（完整着法序列，含各自的防守应着）。
     * 360/744 道题有多解数据；判定时优先与这些线比对，失败才回落到运行时引擎核验。
     */
    val alternatives: List<List<String>> = emptyList(),
    /** 所有能成杀的首着（含正解首着），由题库流水线枚举。 */
    val firstMoves: List<String> = emptyList(),
    /**
     * 题库流水线写入的显式技能标签（如 ["mate-1"]）。
     * 为空时退回按步数 / 子力数自动归类；人工校正见 StudyStore.skillOverrides。
     */
    val skills: List<String> = emptyList(),
    /**
     * 中局战术主题（由 tools/pipe/tag_motifs.py 按正解第一着打标，CI 复算校验）：
     * discovery / sacrifice / exchange / tempo / pin / maneuver。
     * 只表示"这道题里确实出现了该战术动作"，一道题可带多个。
     */
    val motifs: List<String> = emptyList(),
) {
    /** 局面子力总数（从 FEN 数出），用于区分多子力/少子力杀法题材。 */
    val pieceCount: Int by lazy { countPieces(fen) }

    companion object {
        fun countPieces(fen: String): Int =
            fen.substringBefore(' ').count { it.isLetter() }
    }
}

/**
 * 训练题材。题库只有一套数据（都是引擎验证过的连杀题），
 * 按「子力数 + 连杀步数」切出不同训练侧重，避免为凑模块而编内容：
 * - MATE：不筛，全库随机（基础连杀）
 * - MIDDLEGAME：子力多（≥16）且需要多步入局 —— 多子力入局（中局战术模块的底料）
 * - ENDGAME：子力精简（≤10）—— 实用残局收宫
 */
enum class PuzzleCategory(val label: String) {
    MATE("杀法"),
    MIDDLEGAME("多子力入局"),
    ENDGAME("实用残局"),
}

/**
 * 题库加载：assets/study/puzzles_mate.json（构建流水线产物，随包发布）。
 * 文件缺失（题库尚未生成）时返回空库，UI 显示"题库准备中"。
 */
object PuzzleBank {

    /**
     * 抽取步数上限。题库里残有 15/16/17/18/25 步的"超长杀"：
     * 一是练起来要播 30~49 着，用户体验极差；二是引擎浅深度的 mate 判定在这种深度上本身不可靠
     * （防守方还有更顽强的应手时会被误判成杀）。10 步（19 着）已经是耐心的极限。
     */
    const val MAX_STEPS = 10

    /** 从真实对局截出来的杀法片段，按题材标记（7 级以上打谱模块）。 */
    const val GAME_FRAGMENT_THEME = "名局片段"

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
                        alternatives = p.optJSONArray("alternatives")?.let { alts ->
                            (0 until alts.length()).map { i ->
                                val line = alts.getJSONArray(i)
                                (0 until line.length()).map { line.getString(it) }
                            }
                        } ?: emptyList(),
                        firstMoves = p.optJSONArray("firstMoves")?.let { fm ->
                            (0 until fm.length()).map { fm.getString(it) }
                        } ?: emptyList(),
                        skills = p.optJSONArray("skills")?.let { sk ->
                            (0 until sk.length()).map { sk.getString(it) }
                        } ?: emptyList(),
                        motifs = p.optJSONArray("motifs")?.let { mo ->
                            (0 until mo.length()).map { mo.getString(it) }
                        } ?: emptyList(),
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
        val pool = load(context).filter { it.steps <= MAX_STEPS && (steps == 0 || it.steps == steps) }
        return pool.shuffled(rng).take(count)
    }

    /**
     * 按步数区间抽题：训练用。题库里某一档的题量可能很薄（如一步杀只有十几道），
     * 用区间取题既保证题量，也能让难度平滑过渡。
     */
    fun pickRange(context: Context, minSteps: Int, maxSteps: Int, count: Int, rng: Random = Random): List<Puzzle> {
        val top = maxSteps.coerceAtMost(MAX_STEPS)
        val pool = load(context).filter { it.steps in minSteps..top }
        return pool.shuffled(rng).take(count)
    }

    /**
     * 按题材抽题（中局/残局模块用）。
     * @param level 当前等级，用于在该题材内挑合适难度（1-3 级入门、7+ 级更难）
     */
    fun pickCategory(
        context: Context,
        category: PuzzleCategory,
        count: Int,
        level: Int = 5,
        rng: Random = Random,
    ): List<Puzzle> = pickCategory(load(context), category, count, level, rng)

    /** 同上，但吃现成的题列表（便于单测，不依赖 Context）。 */
    fun pickCategory(
        all: List<Puzzle>,
        category: PuzzleCategory,
        count: Int,
        level: Int = 5,
        rng: Random = Random,
    ): List<Puzzle> {
        val filtered = filterCategory(all, category)
        // 题材内再按等级收窄难度：低等级只取低步数，中等级取中段，高等级才放开高步数。
        // 之前 4–6 级直接取到 75% 分位，5 级会碰到 7 步残局，和测评等级明显对不上。
        val steps = filtered.map { it.steps }.sorted()
        if (steps.isEmpty()) return emptyList()
        val loFrac = when {
            level <= 3 -> 0.0
            level <= 6 -> 0.15
            else -> 0.45
        }
        val hiFrac = when {
            level <= 3 -> 0.30
            level <= 6 -> 0.50
            else -> 1.0
        }
        val lo = steps[(steps.size * loFrac).toInt().coerceIn(0, steps.size - 1)]
        val hi = steps[(steps.size * hiFrac).toInt().coerceIn(0, steps.size - 1)]
        val narrowed = filtered.filter { it.steps in lo..hi }
        val pool = if (narrowed.size >= count) narrowed else filtered
        return pool.shuffled(rng).take(count)
    }

    /** 某个技能抽题的结果：题量不足时会放宽条件，并把原因带回 UI 标注。 */
    data class SkillPicks(
        val puzzles: List<Puzzle>,
        val relaxed: Boolean = false,
        val note: String = "",
    )

    /**
     * 按课程技能抽题。
     *
     * 先按技能的题库标签精确取题；不足 [count] 时依次放宽：
     * 1. 步数区间上下各放宽 1 步（题材限制不变，避免拿残局题充杀法题）；
     * 2. 仍不足就如实返回现有题量，并在 [SkillPicks.note] 里说明缺口。
     *
     * 宁可少给题也不混入不相干内容 —— 训练模块叫什么，就得练什么。
     */
    fun pickForSkill(
        all: List<Puzzle>,
        skill: CourseSkill,
        count: Int,
        overrides: Map<String, List<String>> = emptyMap(),
        rng: Random = Random,
    ): SkillPicks {
        if (count <= 0 || skill.domain == SkillDomain.OPENING) return SkillPicks(emptyList())
        val exact = all.filter { it.steps <= MAX_STEPS && SkillTags.matches(skill, it, overrides) }
        if (exact.size >= count) return SkillPicks(exact.shuffled(rng).take(count))

        val tag = skill.bank
        val widened = if (tag == null) exact else {
            val lo = (tag.minSteps - 1).coerceAtLeast(1)
            val hi = (tag.maxSteps + 1).coerceAtMost(MAX_STEPS)
            val wider = BankTag(lo, hi, tag.category, tag.motif, tag.theme)
            all.filter { it.steps <= MAX_STEPS && SkillTags.matches(skill.copy(bank = wider), it, overrides) }
        }
        val pool = if (widened.size >= exact.size) widened else exact
        val note = when {
            pool.isEmpty() -> "题库暂无这项技能的题目"
            pool.size < count -> "题库只有 ${pool.size} 题，已全部拿来练"
            else -> "题量不足，已放宽步数范围（±1 步）"
        }
        return SkillPicks(pool.shuffled(rng).take(count), relaxed = true, note = note)
    }

    /** 按等级课程抽题（晋级 / 定位验证用）：本级所有技能覆盖到的题去重后随机。 */
    fun pickForLevel(
        all: List<Puzzle>,
        course: CourseLevel,
        count: Int,
        overrides: Map<String, List<String>> = emptyMap(),
        rng: Random = Random,
    ): List<Puzzle> {
        if (count <= 0) return emptyList()
        val coursePool = all.filter { p ->
            p.steps <= MAX_STEPS && course.skills.any { SkillTags.matches(it, p, overrides) }
        }.distinctBy { it.id }.shuffled(rng).toMutableList()
        if (coursePool.size < count) {
            // 本级题库不足时用同库其余题补足，保证验证卷固定 10 题，不因题库缺口缩短。
            val extra = all.filter { it.steps <= MAX_STEPS && coursePool.none { c -> c.id == it.id } }
                .shuffled(rng)
            coursePool.addAll(extra.take(count - coursePool.size))
        }
        return coursePool.take(count)
    }

    /** 题目所属训练模块（按子力数与步数推断），验证卷按它写回正确率。 */
    fun moduleFor(puzzle: Puzzle): StudyModule = when {
        filterCategory(listOf(puzzle), PuzzleCategory.MIDDLEGAME).isNotEmpty() -> StudyModule.MIDDLEGAME
        filterCategory(listOf(puzzle), PuzzleCategory.ENDGAME).isNotEmpty() -> StudyModule.ENDGAME
        else -> StudyModule.MATE
    }

    /** 题材筛选规则（纯函数，单测覆盖）。 */
    fun filterCategory(all: List<Puzzle>, category: PuzzleCategory): List<Puzzle> {
        val usable = all.filter { it.steps <= MAX_STEPS }
        return when (category) {
            PuzzleCategory.MATE -> usable
            // 多子力入局：子力多、且需要多步入局
            PuzzleCategory.MIDDLEGAME -> usable.filter { it.pieceCount >= 16 && it.steps >= 4 }
            // 实用残局收宫：子力精简，练精确收束
            PuzzleCategory.ENDGAME -> usable.filter { it.pieceCount <= 10 && it.steps >= 3 }
        }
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
