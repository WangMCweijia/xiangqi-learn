package com.zfdang.chess.study

import kotlin.random.Random

/** 开局常识选择题（测评各取 1 题；开局模块串 5 题）。 */
data class OpeningQuestion(
    val question: String,
    val options: List<String>,
    /** 正确选项下标。 */
    val answerIndex: Int,
    /** 答案解析。 */
    val explain: String,
    /** 稳定题号：错题本靠它把错过的原题找回来重做。 */
    val id: String = "",
)

/**
 * 开局常识题库。
 *
 * 只收布局原则与主流套路的常识性结论；棋理上有争议的"某路变化谁好"一律不写 ——
 * 教错比不教更糟。原始数据里正确项都在下标 0，出题时统一打乱。
 */
object OpeningQuestions {

    private val BANK_RAW = listOf(
        OpeningQuestion(
            "红方中炮开局的第一步，最常见走法是？",
            listOf("炮二平五", "相三进五", "车九进一", "马二进三"),
            0,
            "炮二平五即\"当头炮\"，直接瞄准对方中卒，是最主流的进攻性开局。",
        ),
        OpeningQuestion(
            "对付中炮，黑方最常用的防守布局是？",
            listOf("屏风马", "单提马", "反宫马", "龟背炮"),
            0,
            "屏风马（马二进三、马八进七）双马护中卒，阵形稳固，是对抗中炮的首选。",
        ),
        OpeningQuestion(
            "\"飞相局\"的第一步是？",
            listOf("相三进五", "炮二平五", "兵七进一", "仕四进五"),
            0,
            "相三进五稳扎稳打，属于柔稳型布局，把选择权留给后面。",
        ),
        OpeningQuestion(
            "开局阶段下列哪条做法是错的？",
            listOf("同一子力反复走动", "尽快出动大子", "车路要通", "注意保护中卒与士象"),
            0,
            "开局要尽快出动大子（车马炮），同一个子反复走动等于白送先手。",
        ),
        OpeningQuestion(
            "顺炮布局指的是？",
            listOf("双方同方向架中炮", "双方都飞相", "一方中炮一方屏风马", "双方都挺兵"),
            0,
            "顺炮即双方都把炮摆到中路且方向相同，如红炮二平五、黑炮8平5，形成对攻。",
        ),
        OpeningQuestion(
            "\"仙人指路\"指的是第一步走？",
            listOf("兵七进一（或兵三进一）", "马二进三", "炮二平五", "车一平二"),
            0,
            "仙人指路即先挺起三、七路兵，试探对方应手，再决定摆什么阵。",
        ),
        OpeningQuestion(
            "屏风马的两只马分别走到？",
            listOf("马二进三、马八进七", "马二进一、马八进九", "马二进四、马八进六", "马二进三、马八进九"),
            0,
            "两只马都往中间靠、护住中卒，形如屏风，所以叫屏风马；边马护不到中路。",
        ),
        OpeningQuestion(
            "\"过宫炮\"的第一步是？",
            listOf("炮二平六", "炮二平五", "炮八平五", "炮二进四"),
            0,
            "炮二平六让炮横过宫到六路，配合仕相形成稳守反击的阵形，即过宫炮。",
        ),
        OpeningQuestion(
            "开局阶段以下哪种做法最不好？",
            listOf("为吃一个小兵让大子出动落后", "尽快出车占通线", "活通马炮的路", "注意中路与士象的防守"),
            0,
            "开局阶段出子速度远比吃一两个兵重要，贪小利而大子落后往往直接吃亏。",
        ),
        OpeningQuestion(
            "反宫马布局的特征是？",
            listOf("双马护中卒、一门炮摆在士角", "双车抢先出动", "双方都架中炮", "只出动一马一炮"),
            0,
            "反宫马＝马8进7、炮8平6（士角炮）、马2进3，双马守中卒、士角炮控制要点。",
        ),
    )

    /** 带上稳定题号后的题库：题号只跟题目内容走，选项打乱不影响错题本找回原题。 */
    private val BANK: List<OpeningQuestion> =
        BANK_RAW.mapIndexed { index, q -> q.copy(id = "opening-%02d".format(index + 1)) }

    /** 题库题量（课程盘点用）。 */
    fun count(): Int = BANK.size

    /** 按题号取题（错题本重做用）。 */
    fun byId(id: String): OpeningQuestion? = BANK.firstOrNull { it.id == id }

    /** 按题号取题并打乱选项 —— 重做时正确答案不能永远停在第 1 项。 */
    fun byIdShuffled(id: String, rng: Random = Random): OpeningQuestion? =
        BANK.firstOrNull { it.id == id }?.let { shuffleOptions(it, rng) }

    /** 随机抽 1 题（测评用）。选项同样打乱，否则闭眼选第一项就必对。 */
    fun pickOne(rng: Random = Random): OpeningQuestion = shuffleOptions(BANK[rng.nextInt(BANK.size)], rng)

    /**
     * 抽 n 道不重复的题，并把选项顺序打乱。
     * 不打乱的话正确答案永远在第 1 个，闭眼点也能全对，起不到检验作用。
     */
    fun pickMany(n: Int, rng: Random = Random): List<OpeningQuestion> {
        val picked = BANK.shuffled(rng).take(n.coerceAtMost(BANK.size))
        return picked.map { shuffleOptions(it, rng) }
    }

    /** 打乱选项顺序并同步修正正确答案下标。 */
    private fun shuffleOptions(q: OpeningQuestion, rng: Random): OpeningQuestion {
        val correctText = q.options[q.answerIndex]
        val shuffled = q.options.shuffled(rng)
        return q.copy(options = shuffled, answerIndex = shuffled.indexOf(correctText))
    }
}
