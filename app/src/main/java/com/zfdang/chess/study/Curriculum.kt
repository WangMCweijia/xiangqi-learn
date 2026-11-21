package com.zfdang.chess.study

/**
 * 课程阶段。等级仍是内部 1–9 级，阶段只负责把"学什么"说清楚：
 * 棋理贯穿全程，杀法/残局打底，中局战术交叉，开局先原则后定式，打谱最后。
 */
enum class CurriculumStage(val label: String, val levels: IntRange, val method: String) {
    ENLIGHTEN("启蒙", 1..2, "认棋子、会应将，先把一步杀练成条件反射。"),
    BEGINNER("入门", 3..4, "杀法与实用残局打底，开始接触中局战术，开局先记原则。"),
    ELEMENTARY("初级", 5..6, "中局组合与开局定式并进，进入完整对局并学复盘。"),
    INTERMEDIATE("中级", 7..8, "以中局计划与打谱为主，杀法保持手感。"),
    ADVANCED("高级", 9..9, "全局战略与经典名局，实战复盘为主。");

    companion object {
        fun of(level: Int): CurriculumStage {
            val l = level.coerceIn(LevelModel.MIN_LEVEL, LevelModel.MAX_LEVEL)
            return values().first { l in it.levels }
        }
    }
}

/** 技能领域。 */
enum class SkillDomain(val label: String) {
    THEORY("棋理"),
    MATE("杀法"),
    ENDGAME("实用残局"),
    TACTICS("中局战术"),
    OPENING("开局"),
    REPLAY("打谱"),
}

/** 题库标签：技能对应的可练范围（按连杀步数 + 题材 + 战术主题筛选）。 */
data class BankTag(
    val minSteps: Int = 1,
    val maxSteps: Int = PuzzleBank.MAX_STEPS,
    val category: PuzzleCategory? = null,
    /** 中局战术主题（Puzzle.motifs 里的值），null = 不按主题筛。 */
    val motif: String? = null,
    /** 题目题材（Puzzle.theme），null = 不按题材筛。名局片段用这个筛。 */
    val theme: String? = null,
    /**
     * 攻方（红方）必须具备的子力字母，如 "马炮收宫" = N + C。
     * 只看 FEN 里的大写字母，避免把黑方的马炮算进来；空集合 = 不按子力筛。
     */
    val pieces: Set<Char> = emptySet(),
) {
    fun matches(puzzle: Puzzle): Boolean = SkillTags.byRule(this, puzzle)
}

/**
 * 一项课程技能。
 *
 * @param bank 题库可练范围；null 表示题库暂未覆盖（棋理 / 打谱 / 部分中局内容），
 *             UI 会显示"内容建设中"，不假装有题。
 */
data class CourseSkill(
    val id: String,
    val name: String,
    val domain: SkillDomain,
    val goal: String,
    val bank: BankTag? = null,
)

/** 单个等级的完整课程表。 */
data class CourseLevel(
    val level: Int,
    val stage: CurriculumStage,
    /** 本阶段一句话重点。 */
    val focus: String,
    val skills: List<CourseSkill>,
) {
    fun skillsOf(domain: SkillDomain): List<CourseSkill> = skills.filter { it.domain == domain }
}

/** 技能题量盘点：可练题数 + 目标题量（默认每项 8 题）+ 缺口。 */
data class SkillInventory(
    val skill: CourseSkill,
    val available: Int,
    val target: Int = Curriculum.TARGET_PER_SKILL,
) {
    val gap: Int get() = (target - available).coerceAtLeast(0)
    val ready: Boolean get() = available > 0
}

data class LevelInventory(val level: Int, val skills: List<SkillInventory>) {
    /** 至少有一道可练题的技能数。 */
    val readySkills: Int get() = skills.count { it.available > 0 }

    val totalSkills: Int get() = skills.size

    /** 题库缺口合计（目标题量 - 实际可练，按技能累加）。 */
    val totalGap: Int get() = skills.sumOf { it.gap }
}

/**
 * 题目标签的实际匹配规则：
 * 1. 人工校正（overrides）优先级最高：puzzleId → 只认这个技能列表；
 * 2. 题库流水线写入的显式 skills 标签；
 * 3. 都没有时，才回落到按步数 / 子力数自动归类。
 *
 * 自动归类只能"猜"，高频题归错时靠人工校正兜底，不必重新跑题库流水线。
 */
object SkillTags {
    fun matches(
        skill: CourseSkill,
        puzzle: Puzzle,
        overrides: Map<String, List<String>> = emptyMap(),
    ): Boolean {
        overrides[puzzle.id]?.let { return skill.id in it }
        if (puzzle.skills.isNotEmpty()) return skill.id in puzzle.skills
        return byRule(skill.bank, puzzle)
    }

    fun byRule(tag: BankTag?, puzzle: Puzzle): Boolean {
        if (tag == null) return false
        val red = puzzle.fen.substringBefore(' ')
        return puzzle.steps in tag.minSteps..tag.maxSteps &&
            (tag.category == null || PuzzleBank.filterCategory(listOf(puzzle), tag.category).isNotEmpty()) &&
            (tag.motif == null || tag.motif in puzzle.motifs) &&
            (tag.theme == null || puzzle.theme == tag.theme) &&
            (tag.pieces.isEmpty() || tag.pieces.all { it in red })
    }
}

/** 中局战术主题（P4 内容补齐）：与 tools/pipe/tag_motifs.py 的标签一一对应。 */
data class TacticMotif(val id: String, val label: String, val goal: String)

object TacticMotifs {
    const val PIN = "pin"
    const val DISCOVERY = "discovery"
    const val EXCHANGE = "exchange"
    const val SACRIFICE = "sacrifice"
    const val TEMPO = "tempo"
    const val MANEUVER = "maneuver"

    /** 教学顺序：先学"挡住/牵住"，再学"让线/弃子"，最后学"等一手/挪位置"。 */
    val ALL: List<TacticMotif> = listOf(
        TacticMotif(PIN, "牵制", "首着先牵住对方的防守子，让它动不了、救不了。"),
        TacticMotif(DISCOVERY, "闪击", "把挡线的子一让，车炮的杀线立刻亮出来。"),
        TacticMotif(EXCHANGE, "兑子", "先兑掉最碍事的防守子，再按原计划入局。"),
        TacticMotif(SACRIFICE, "先弃后取", "敢送一个大子把防守引开，再用连杀收回来。"),
        TacticMotif(TEMPO, "顿挫", "该快的时候先等一手，逼对方自己把路堵死。"),
        TacticMotif(MANEUVER, "腾挪", "先把子挪到关键点，为下一手的杀线让位或占位。"),
    )

    fun of(id: String): TacticMotif? = ALL.firstOrNull { it.id == id }
}

/**
 * 九级课程表（P2：课程盘点是晋级门槛的数据来源）。
 *
 * 课程不是另起一套内容：能落到题库的技能都用 [BankTag] 指向现有题目，
 * 题量随题库流水线更新自动变化；题库没有的领域明确标注，后续版本再补。
 */
object Curriculum {

    /**
     * 课程表版本。课程结构 / 技能 ID 变动时 +1，
     * [CurriculumMigration] 据此做一次增量迁移（只补"已通过等级"，不动错题与棋力记录）。
     */
    const val VERSION = 2

    /** 每个技能的目标题量：低于这个数就是题库缺口。 */
    const val TARGET_PER_SKILL = 8

    private fun skill(
        id: String,
        domain: SkillDomain,
        name: String,
        goal: String,
        minSteps: Int? = null,
        maxSteps: Int? = null,
        category: PuzzleCategory? = null,
        motif: String? = null,
        theme: String? = null,
        pieces: Set<Char> = emptySet(),
    ): CourseSkill {
        val tagged = listOf(minSteps, maxSteps, category, motif, theme).any { it != null } || pieces.isNotEmpty()
        val tag = if (!tagged) {
            null
        } else {
            BankTag(
                minSteps = minSteps ?: 1,
                maxSteps = maxSteps ?: PuzzleBank.MAX_STEPS,
                category = category,
                motif = motif,
                theme = theme,
                pieces = pieces,
            )
        }
        return CourseSkill("$id", name, domain, goal, tag)
    }

    private fun opening(id: String, name: String, goal: String): CourseSkill =
        CourseSkill(id, name, SkillDomain.OPENING, goal, bank = null)

    private fun theory(id: String, name: String, goal: String): CourseSkill =
        CourseSkill(id, name, SkillDomain.THEORY, goal, bank = null)

    private fun replay(id: String, name: String, goal: String, minSteps: Int, maxSteps: Int): CourseSkill =
        skill(
            id,
            SkillDomain.REPLAY,
            name,
            goal,
            minSteps,
            maxSteps,
            theme = PuzzleBank.GAME_FRAGMENT_THEME,
        )

    /** index = level - 1。 */
    private val TABLE: List<CourseLevel> = listOf(
        CourseLevel(
            1, CurriculumStage.ENLIGHTEN, "先认棋、会应将，再练一步杀。",
            listOf(
                theory("theory-moves", "走子与将军", "认全七种棋子的走法，会看将军、应将、将死。"),
                skill("mate-1", SkillDomain.MATE, "一步杀", "一步直接成杀，先建立\"找杀\"的眼睛。", 1, 1),
                skill("endgame-1", SkillDomain.ENDGAME, "少子力收宫", "子力少时如何把优势走成杀。", 3, 4, PuzzleCategory.ENDGAME),
                opening("opening-rules", "开局三原则", "快出大子、车路要通、守好中卒。"),
            ),
        ),
        CourseLevel(
            2, CurriculumStage.ENLIGHTEN, "学会算子力价值，二步杀入门。",
            listOf(
                theory("theory-value", "子力价值与交换", "知道车马炮兵的轻重，交换前先算清得失。"),
                skill("mate-2", SkillDomain.MATE, "二步杀", "连算两步：自己的杀着，对方的应手。", 2, 2),
                skill("endgame-2", SkillDomain.ENDGAME, "车兵收宫", "少子力局面下用车兵把王逼到角落。", 3, 4, PuzzleCategory.ENDGAME, pieces = setOf('R', 'P')),
                opening("opening-taboo", "开局禁忌", "贪小兵、重复走子、出子迟缓，三样都吃亏。"),
            ),
        ),
        CourseLevel(
            3, CurriculumStage.BEGINNER, "杀法巩固，开始接触中局战术。",
            listOf(
                theory("theory-initiative", "先手与主动权", "先手不是走得快，是逼对方应。"),
                skill("mate-3", SkillDomain.MATE, "二步杀巩固", "稳定在两步内找到正解，减少漏算。", 2, 3),
                skill("endgame-3", SkillDomain.ENDGAME, "车炮收宫", "车炮配合封锁、逼王入角。", 4, 5, PuzzleCategory.ENDGAME, pieces = setOf('R', 'C')),
                skill("tactics-1", SkillDomain.TACTICS, "牵制", "首着先牵住防守子：它动一步就露王，只能看着杀势落下来。", 2, 4, motif = TacticMotifs.PIN),
                opening("opening-first", "主流第一手", "中炮、飞相、仙人指路各自的想法。"),
            ),
        ),
        CourseLevel(
            4, CurriculumStage.BEGINNER, "三步杀成型，中局学闪击与引离。",
            listOf(
                skill("mate-4", SkillDomain.MATE, "三步杀", "完整算清三步连杀，注意对方的顽强应手。", 3, 3),
                skill("endgame-4", SkillDomain.ENDGAME, "马炮收宫", "马炮配合比车更讲究次序。", 5, 6, PuzzleCategory.ENDGAME, pieces = setOf('N', 'C')),
                skill("tactics-2", SkillDomain.TACTICS, "闪击", "把挡住线的子一让，车炮的杀线立刻亮出来。", 3, 4, motif = TacticMotifs.DISCOVERY),
                opening("opening-screen", "中炮对屏风马", "认识最主流布局的基本阵型。"),
            ),
        ),
        CourseLevel(
            5, CurriculumStage.ELEMENTARY, "四步杀入门，布局开始有定式。",
            listOf(
                skill("mate-5", SkillDomain.MATE, "三步杀巩固 + 四步杀入门", "三步步熟，四步题先求看清主线。", 3, 4),
                skill("endgame-5", SkillDomain.ENDGAME, "车兵收宫", "少子力下用车兵把王逼到角落。", 5, 6, PuzzleCategory.ENDGAME, pieces = setOf('R', 'P')),
                skill("tactics-3", SkillDomain.TACTICS, "兑子", "先兑掉最碍事的防守子，再按原计划入局。", 4, 5, motif = TacticMotifs.EXCHANGE),
                opening("opening-system", "常见布局定式", "中炮、仙人指路各记一套完整阵型。"),
                replay("replay-1", "名局片段·短杀", "看真实对局里的入局手段，一题一问。", 1, 2),
            ),
        ),
        CourseLevel(
            6, CurriculumStage.ELEMENTARY, "四步杀稳定，中局练攻王。",
            listOf(
                skill("mate-6", SkillDomain.MATE, "四步杀", "四步连杀稳定解出，计算链条不断。", 4, 4),
                skill("endgame-6", SkillDomain.ENDGAME, "马炮残局收束", "子力更少，靠位置和次序取胜。", 6, 8, PuzzleCategory.ENDGAME, pieces = setOf('N', 'C')),
                skill("tactics-4", SkillDomain.TACTICS, "先弃后取", "敢送一个大子把防守引开，再用连杀收回来。", 4, 7, motif = TacticMotifs.SACRIFICE),
                opening("opening-plan", "布局选择与计划", "不只记着法，还要知道布局后的计划。"),
                replay("replay-2", "名局片段·两三步", "从实战终局往前两三步，找到收杀的那一手。", 2, 3),
            ),
        ),
        CourseLevel(
            7, CurriculumStage.INTERMEDIATE, "五步杀入门，重心转向中局与打谱。",
            listOf(
                skill("mate-7", SkillDomain.MATE, "四步杀巩固 + 五步杀入门", "四步保持准确，五步题练深度计算。", 4, 5),
                skill("endgame-7", SkillDomain.ENDGAME, "车马冷着收束", "车马配合的隐蔽杀法。", 7, 9, PuzzleCategory.ENDGAME, pieces = setOf('R', 'N')),
                skill("tactics-5", SkillDomain.TACTICS, "顿挫", "该快的时候先等一手，逼对方自己把路堵死。", 5, 7, motif = TacticMotifs.TEMPO),
                opening("opening-deepen", "布局体系深化", "把一套布局的变化记到能自主应对。"),
                replay("replay-3", "名局片段·三步杀", "真实对局的三步收杀，一题一问。", 3, 3),
            ),
        ),
        CourseLevel(
            8, CurriculumStage.INTERMEDIATE, "五步杀稳定，中局学会评估局面。",
            listOf(
                skill("mate-8", SkillDomain.MATE, "五步杀", "五步连杀稳定，计算力支撑复杂局面。", 5, 5),
                skill("endgame-8", SkillDomain.ENDGAME, "复杂残局收束", "优势如何简化成必胜残局。", 8, 10, PuzzleCategory.ENDGAME),
                skill("tactics-6", SkillDomain.TACTICS, "腾挪", "先把子挪到关键点，为下一手的杀线让位或占位。", 6, 10, motif = TacticMotifs.MANEUVER),
                opening("opening-trap", "布局飞刀与陷阱", "知道常见陷阱，也知道怎么避免中招。"),
                replay("replay-4", "名局片段·四步杀", "真实对局的四步收杀，一题一问。", 4, 4),
            ),
        ),
        CourseLevel(
            9, CurriculumStage.ADVANCED, "全局战略与经典名局，实战复盘为主。",
            listOf(
                skill("mate-9", SkillDomain.MATE, "多子力长杀", "子力多、步数长的连杀，考的是耐心与准确。", 6, 10, PuzzleCategory.MIDDLEGAME),
                skill("endgame-9", SkillDomain.ENDGAME, "高难度实用残局", "边界残局，一步走错就赢变和。", 8, 10, PuzzleCategory.ENDGAME),
                skill("tactics-7", SkillDomain.TACTICS, "战术综合", "六类战术混在一起，第一步先判断该用哪一种。", 7, 10),
                opening("opening-theory", "开局理论", "理解布局背后的原理，而非死记着法。"),
                replay("replay-5", "名局片段·五步杀", "真实对局的五步收杀，一题一问。", 5, 5),
            ),
        ),
    )

    /** 取某级课程（越界自动收敛到 1–9）。 */
    fun of(level: Int): CourseLevel {
        val l = level.coerceIn(LevelModel.MIN_LEVEL, LevelModel.MAX_LEVEL)
        return TABLE[l - 1]
    }

    fun allLevels(): List<CourseLevel> = TABLE

    /** 按战术主题取对应的课程技能（UI 的中局战术知识点列表用）。 */
    fun tacticSkill(motif: String): CourseSkill? =
        TABLE.flatMap { it.skills }.firstOrNull { it.bank?.motif == motif }

    /**
     * 题库盘点：逐技能统计现有可练题量、目标题量与缺口。
     *
     * 棋理 / 打谱无题库；开局技能的题量取自 [OpeningQuestions]（可用 [openingCount] 覆盖，便于单测）。
     *
     * @param overrides 人工校正：puzzleId → 只归入这些技能（优先于自动归类）
     */
    fun inventory(
        all: List<Puzzle>,
        course: CourseLevel = of(LevelModel.MIN_LEVEL),
        openingCount: Int = OpeningQuestions.count(),
        overrides: Map<String, List<String>> = emptyMap(),
    ): LevelInventory {
        val items = course.skills.map { s ->
            val n = when {
                s.domain == SkillDomain.OPENING -> openingCount
                else -> all.count { SkillTags.matches(s, it, overrides) }
            }
            SkillInventory(s, n)
        }
        return LevelInventory(course.level, items)
    }

    /** 本级课程真正能练到的不同题目数（同一题计入多个技能时只算一次）。 */
    fun coveredCount(
        all: List<Puzzle>,
        course: CourseLevel,
        overrides: Map<String, List<String>> = emptyMap(),
    ): Int = all.count { p -> course.skills.any { SkillTags.matches(it, p, overrides) } }

    /**
     * 模块解锁：课程按阶段推进，还没到对应阶段的模块先锁上，并说明解锁条件。
     * 只锁中局战术这类需要前置基础的模块；杀法 / 残局 / 开局 / 实战从 1 级起可用。
     */
    fun unlock(module: StudyModule, level: Int): ModuleUnlock {
        val minLevel = when (module) {
            StudyModule.MIDDLEGAME -> 3
            else -> LevelModel.MIN_LEVEL
        }
        val l = level.coerceIn(LevelModel.MIN_LEVEL, LevelModel.MAX_LEVEL)
        return if (l >= minLevel) {
            ModuleUnlock(true, minLevel, "已解锁")
        } else {
            ModuleUnlock(false, minLevel, "第 $minLevel 级解锁：先把本级杀法与残局练熟")
        }
    }

    /** 题库中该等级的题量分布，用于 Hub 一句话概览。 */
    fun bankSummary(
        all: List<Puzzle>,
        level: Int,
        overrides: Map<String, List<String>> = emptyMap(),
    ): String {
        val course = of(level)
        val covered = coveredCount(all, course, overrides)
        val total = all.count { it.steps <= PuzzleBank.MAX_STEPS }
        return if (course.skills.any { it.bank != null }) {
            "题库共 $total 题，本级课程可练 $covered 题"
        } else {
            "题库共 $total 题"
        }
    }
}

/** 模块解锁状态。 */
data class ModuleUnlock(val unlocked: Boolean, val minLevel: Int, val reason: String)
