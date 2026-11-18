package com.zfdang.chess.study

import kotlin.random.Random

/** 开局常识选择题（测评用；后续 P3 开局模块会替换为布局树题库）。 */
data class OpeningQuestion(
    val question: String,
    val options: List<String>,
    /** 正确选项下标。 */
    val answerIndex: Int,
    /** 答案解析。 */
    val explain: String,
)

object OpeningQuestions {

    private val BANK = listOf(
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
            "相三进五稳扎稳打，属于柔稳型布局。",
        ),
        OpeningQuestion(
            "开局阶段下列哪条原则是错的？",
            listOf("同一子力反复走动", "尽快出大子", "车路要通", "注意保护中卒与士象"),
            0,
            "开局要尽快出动大子（车马炮），同一子反复走动会浪费先手。",
        ),
        OpeningQuestion(
            "顺炮布局指的是？",
            listOf("双方同方向架中炮", "双方飞相", "一方中炮一方屏风马", "双方进兵"),
            0,
            "顺炮即双方都把炮移到中路且方向相同，如红炮二平五、黑炮8平5。",
        ),
    )

    /** 随机抽 1 题。 */
    fun pickOne(rng: Random = Random): OpeningQuestion = BANK[rng.nextInt(BANK.size)]
}
