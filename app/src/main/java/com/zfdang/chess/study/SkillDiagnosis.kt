package com.zfdang.chess.study

import java.time.LocalDate

/** 技能诊断分层。排序：瓶颈 > 待巩固 > 未开始 > 样本不足 > 达标；内容建设中不参与。 */
enum class SkillState(val label: String) {
    CONTENT_WIP("内容建设中"),
    BOTTLENECK("瓶颈"),
    CONSOLIDATE("待巩固"),
    NOT_STARTED("未开始"),
    INSUFFICIENT("样本不足"),
    MASTERED("达标"),
}

/** 一项技能的诊断结果（练习侧）。 */
data class SkillDiagnosis(
    val skill: CourseSkill,
    val module: StudyModule,
    val state: SkillState,
    /** 近 10 题窗口内的答题数。 */
    val answered: Int,
    val accuracy: Double?,
    /** 练习日数（技能达标要求 ≥2 天）。 */
    val days: Int,
    val lastDay: Long,
    val wrongCount: Int,
    val today: DayCount,
    val week: DayCount,
    /** 题库可练题数。 */
    val available: Int,
) {
    val name: String get() = skill.name
}

/**
 * 当天锁定的队列构成：只记技能 id 与主攻完成线，完成度仍按当天实时数据计算。
 *
 * 为什么要锁：诊断是按当前正确率排名的，练完一项后状态就会变化。
 * 不锁的话，同一天里每做一项队列就换一批技能，用户根本不知道自己今天在做什么。
 */
data class PlanLock(
    val focusId: String?,
    val secondaryIds: List<String>,
    /** 当天主攻完成线（已按题库可练量收敛），锁定后不再随配方重算。 */
    val focusTarget: Int = 0,
)

/**
 * 下一步学习方案：精确到知识点，而不是只给「今天偏哪个模块」。
 *
 * 练习侧与实战侧各出一份证据，再由 [SkillDiagnosisEngine] 合成行动步骤。
 */
data class StudyPlan(
    val diagnoses: List<SkillDiagnosis>,
    val focus: SkillDiagnosis?,
    val secondary: List<SkillDiagnosis>,
    /** 今日主攻题量（6 / 8 / 12）。 */
    val budget: Int,
    val minutes: Int,
    /** 先做几道到期错题。 */
    val reviewCount: Int,
    /** 再补几道新题。 */
    val newCount: Int,
    val playGames: Int,
    val todayPlanned: Int,
    val todayDone: Int,
    /** 今日通过所需的完成题量（取配方题量与预算中的较小值）。 */
    val target: Int,
    val todayAnswered: Int,
    val todayCorrect: Int,
    /** 今日是否通过：完成量达标且当日该模块正确率 ≥75%；null = 还没开始。 */
    val todayPassed: Boolean?,
    val headline: String,
    val focusLine: String,
    /** 今日执行顺序（主攻 → 巩固 → 实战），方案卡与每日训练共用同一句。 */
    val flow: String,
    val steps: List<String>,
    val dualTrack: String,
    val gameNote: String,
) {
    val todayAccuracy: Double?
        get() = if (todayAnswered == 0) null else todayCorrect.toDouble() / todayAnswered

    /** 结算时显示的一句话。 */
    fun sessionPassText(correct: Int, total: Int): String {
        if (total == 0) return ""
        val rate = correct * 100 / total
        val passed = rate >= PASS_RATE * 100
        return "本组正确率 $rate%（${if (passed) "通过" else "未通过"}；通过线 ${(PASS_RATE * 100).toInt()}%）"
    }

    companion object {
        /** 单次训练 / 当日模块的通过线。 */
        const val PASS_RATE = 0.75
    }
}

/** 方案里的一个可执行步骤；[diagnosis] 为 null 表示收尾实战。 */
data class PlanAction(
    val diagnosis: SkillDiagnosis?,
    val count: Int,
    val kind: Kind,
    /** 今日完成量记账键：focus / secondary:&lt;skillId&gt; / play。 */
    val key: String = "",
    /** 这一步一共要完成多少（题或盘）。 */
    val required: Int = count,
) {
    enum class Kind { FOCUS, CONSOLIDATE, PLAY }

    val skill: CourseSkill? get() = diagnosis?.skill

    val label: String
        get() = when (kind) {
            Kind.FOCUS -> "主攻「${diagnosis?.name}」"
            Kind.CONSOLIDATE -> "巩固「${diagnosis?.name}」"
            Kind.PLAY -> "实战"
        }

    val unit: String get() = if (kind == Kind.PLAY) "盘" else "题"
}

/**
 * 练习 + 实战双轨诊断。
 *
 * 练习侧按 [SkillMastery] 与近 10 题窗口分层；实战侧读取 [GameRecord] 的阶段损失。
 * 两边都弱 = 知识点缺口（刷题）；练习强实战弱 = 转化缺陷（复盘 + 限制条件对局）。
 */
object SkillDiagnosisEngine {

    /** 瓶颈线：近 10 题正确率 <60%。 */
    const val BOTTLENECK_RATE = 0.60

    /** 达标线（与 SkillMastery 一致）。 */
    const val MASTERED_RATE = 0.80

    /** 待巩固的下限题量。 */
    const val CONSOLIDATE_MIN = 5

    /** 主攻题量预算：<20 分钟 6 题，<35 分钟 8 题，否则 12 题。 */
    fun budgetFor(minutes: Int): Int = when {
        minutes < 20 -> 6
        minutes < 35 -> 8
        else -> 12
    }

    private fun planMinutesFor(budget: Int): Int = when (budget) {
        6 -> 15
        8 -> 25
        else -> 40
    }

    fun moduleOf(domain: SkillDomain): StudyModule = when (domain) {
        SkillDomain.MATE -> StudyModule.MATE
        SkillDomain.ENDGAME -> StudyModule.ENDGAME
        SkillDomain.TACTICS -> StudyModule.MIDDLEGAME
        SkillDomain.OPENING -> StudyModule.OPENING
        SkillDomain.REPLAY -> StudyModule.MIDDLEGAME
        SkillDomain.THEORY -> StudyModule.MATE
    }

    /**
     * 生成诊断列表。
     *
     * @param all           题库（用于统计可练题量与错题归因）
     * @param plannedItems  今日配方各模块题量（用于判断"完成量达标"）
     * @param planDone      今日队列各步骤已完成量（只统计从队列开练的答题，自由加练不计入）
     */
    fun diagnose(
        state: ProgressState,
        level: Int,
        today: Long,
        all: List<Puzzle>,
        overrides: Map<String, List<String>> = emptyMap(),
        openingCount: Int = OpeningQuestions.count(),
        plannedItems: Map<StudyModule, Int> = emptyMap(),
        planDone: Map<String, Int> = emptyMap(),
        /** 队列内答对数：通过率只看队列里的答题，自由加练不参与。 */
        planCorrect: Map<String, Int> = emptyMap(),
        budgetMinutes: Int = 30,
        dueReviewCount: Int = 0,
        /** 当天已锁定的队列：锁定后只更新完成度，不再因为练完一项就换技能。 */
        lock: PlanLock? = null,
        /** 连续两天主攻同一技能时传入该技能，今天优先换一项（题库小的时候尤其需要）。 */
        avoidFocusId: String? = null,
    ): StudyPlan {
        val lv = level.coerceIn(LevelModel.MIN_LEVEL, LevelModel.MAX_LEVEL)
        val course = Curriculum.of(lv)
        val puzzlesById = all.associateBy { it.id }
        val diagnoses = course.skills.map { skill ->
            val domain = skill.domain
            val available = when (domain) {
                SkillDomain.OPENING -> openingCount
                else -> all.count { SkillTags.matches(skill, it, overrides) }
            }
            val log = state.skills[skill.id]
            val answered = log?.answered ?: 0
            val accuracy = log?.accuracy
            val days = log?.days?.size ?: 0
            val lastDay = log?.days?.maxOrNull() ?: -1
            val wrongCount = state.wrongBook.count { item ->
                when (domain) {
                    SkillDomain.OPENING -> item.module == StudyModule.OPENING
                    else -> puzzlesById[item.puzzleId]?.let { SkillTags.matches(skill, it, overrides) } == true
                }
            }
            val todayCount = state.dailyLog.lastOrNull { it.day == today }?.skill(skill.id) ?: DayCount()
            val week = state.dailyLog.filter { it.day > today - 7 && it.day <= today }
                .mapNotNull { it.skill(skill.id) }
                .fold(DayCount()) { acc, d -> DayCount(acc.answered + d.answered, acc.correct + d.correct) }
            val stateName = classify(skill, answered, accuracy, days)
            SkillDiagnosis(
                skill = skill,
                module = moduleOf(domain),
                state = stateName,
                answered = answered,
                accuracy = accuracy,
                days = days,
                lastDay = lastDay,
                wrongCount = wrongCount,
                today = todayCount,
                week = week,
                available = available,
            )
        }

        val ranked = diagnoses
            .filter { it.state != SkillState.CONTENT_WIP }
            .sortedWith(comparator())

        // 学习中心/今日训练在同一天必须看到同一条队列：
        // 有当天锁就完全按锁走（包括"当天没有主攻"的空锁），只有当天第一次打开时才按排名生成。
        val hasBank = all.isNotEmpty()
        val focus: SkillDiagnosis?
        val secondary: List<SkillDiagnosis>
        if (lock != null) {
            focus = lock.focusId?.let { id -> diagnoses.firstOrNull { it.skill.id == id } }
            secondary = lock.secondaryIds.mapNotNull { id -> diagnoses.firstOrNull { it.skill.id == id } }
        } else {
            val eligible = ranked.filter {
                it.state != SkillState.MASTERED && (!hasBank || it.available > 0)
            }
            focus = (eligible.firstOrNull { it.skill.id != avoidFocusId } ?: eligible.firstOrNull())
            secondary = ranked.filter {
                it !== focus && it.state != SkillState.MASTERED && (!hasBank || it.available > 0)
            }
                .filter { it.state == SkillState.BOTTLENECK || it.state == SkillState.CONSOLIDATE || it.state == SkillState.NOT_STARTED }
                .take(2)
        }

        val budget = budgetFor(budgetMinutes)
        // 以今日配方里该模块的题量为准：方案、队列、实际开练必须用同一个数字。
        // 题库不够时再按可练量收敛，避免文案写 8 道、实际只有 5 道。
        val planned = focus?.let { plannedItems[it.module] ?: 0 } ?: 0
        val plannedTarget = if (planned > 0) minOf(planned, budget) else budget
        // 已锁定就沿用当天第一次算出的完成线，配方重算不会改变今天的题量。
        val target = if (lock != null && lock.focusTarget > 0) {
            lock.focusTarget
        } else {
            focus?.takeIf { it.available > 0 }
                ?.let { minOf(plannedTarget, it.available) } ?: plannedTarget
        }
        val minutes = planMinutesFor(target)
        val review = if (focus == null) 0 else minOf(3, dueReviewCount, target)
        val newCount = if (focus == null) 0 else (target - review).coerceAtLeast(0)
        val playGames = if (lv >= 5) 2 else 1

        // 今日正确率统计队列里的全部答题（主攻 + 巩固），不只主攻一步。
        val done = planDone[FOCUS_KEY] ?: 0
        val queueKeys = buildList {
            if (focus != null) add(FOCUS_KEY)
            secondary.forEach { add(secondaryKey(it.skill.id)) }
        }
        val queueDone = queueKeys.sumOf { planDone[it] ?: 0 }
        val queueCorrect = queueKeys.sumOf { planCorrect[it] ?: 0 }
        // 练过的步骤都必须有答对数记录；缺记录才算真的"未记录"（升级当天老数据）。
        val hasAccuracy = queueDone == 0 ||
            queueKeys.all { k -> (planDone[k] ?: 0) == 0 || planCorrect.containsKey(k) }
        // 通过率只统计从今日队列开练的题：自由加练既不改变完成量，也不该把方案"补"成通过。
        val passed: Boolean? = when {
            focus == null -> null
            !hasAccuracy -> null
            queueDone == 0 -> null
            else -> queueDone >= target && queueCorrect.toDouble() / queueDone >= StudyPlan.PASS_RATE
        }

        val summary = GameDiagnosis.summarize(state.gameRecords)
        val dual = dualTrackText(state)
        val gameNote = buildString {
            if (summary.difficultyMismatch) {
                append("对手约比你高 2 级以上（${summary.games} 盘），先调低一档再看诊断。")
            }
            if (summary.text.isNotEmpty()) {
                if (isNotEmpty()) append("\n")
                append(summary.text)
            }
            // 实战最弱的阶段和今天的主攻模块不一致时，说清楚为什么先练别的，别让两条建议打架。
            val worst = summary.worstPhase
            if (worst != null && focus != null && worst != focus.module) {
                if (isNotEmpty()) append("\n")
                append("实战失分偏${worst.label()}，今天先补${focus.module.label()}样本；实战收尾时加 1 盘${worst.label()}专项。")
            }
            if (isNotEmpty()) append("\n")
            append(dual)
        }

        // 技能样本为 0 但今天已按模块练过时，不能再说"还没有记录"——那会和完成量自相矛盾。
        val focusStateText = when {
            focus == null -> ""
            focus.state == SkillState.NOT_STARTED && done > 0 -> "样本不足"
            else -> focus.state.label
        }

        val headline = when {
            focus == null -> "本级技能已全部达标：去参加晋级测试，或预习下一级内容。"
            focus.state == SkillState.BOTTLENECK ->
                "主攻「${focus.name}」：近 ${focus.answered} 题正确率 ${pct(focus.accuracy)}，先补这个瓶颈。"
            focus.state == SkillState.CONSOLIDATE ->
                "主攻「${focus.name}」：正确率 ${pct(focus.accuracy)}，练习日 ${
                    focus.days
                }/${SkillMastery.MIN_DAYS}，再练一组就能达标。"
            focus.state == SkillState.NOT_STARTED && done > 0 ->
                "主攻「${focus.name}」：这个技能还没有样本，今天先把这一组练完。"
            focus.state == SkillState.NOT_STARTED ->
                "本级先学「${focus.name}」：这项还没有记录，今天开个头。"
            else ->
                "主攻「${focus.name}」：先攒够样本，再按结果决定加练还是换难度。"
        }

        // 一行说清"练哪个技能、现在什么状态"；题量和通过线只在步骤里出现一次。
        val focusLine = if (focus == null) {
            "今日无主攻技能，保持实战与复盘。"
        } else {
            "主攻 · ${focus.name}（${focus.module.label()}）· $focusStateText"
        }

        val steps = buildList {
            if (focus != null) {
                add("1. 主攻 ${focus.name}：到期错题 $review 道 + 新题 $newCount 道，共 $target 道（约 $minutes 分钟）。")
                secondary.forEachIndexed { index, item ->
                    add("${index + 2}. 巩固 ${item.name}：3 题（${item.state.label}）。")
                }
                add("${secondary.size + 2}. 收尾：实战 $playGames 盘，重点检查大漏（单步掉 ≥3 兵）。")
                add("通过线：完成 $target 道，且当日该模块正确率 ≥${(StudyPlan.PASS_RATE * 100).toInt()}%。")
            } else {
                add("1. 本级技能已达标：参加晋级测试（10 题，答对 7 题升级）。")
                add("2. 或者预习下一级技能，保持每天 1 盘实战与复盘。")
            }
        }

        // 一句话说清今天的顺序和题量，供每日训练页直接展示，避免和配方各说一套。
        val flow = if (focus == null) {
            "本级技能已达标：参加晋级测试，或预习下一级技能。"
        } else {
            buildString {
                append("主攻「${focus.name}」")
                val parts = buildList {
                    if (review > 0) add("到期错题 $review 道")
                    if (newCount > 0) add("新题 $newCount 道")
                }
                if (parts.isNotEmpty()) append("：${parts.joinToString(" + ")}，共 $target 道")
                secondary.forEach { append(" → 巩固「${it.name}」3 题") }
                append(" → 实战 $playGames 盘")
            }
        }

        return StudyPlan(
            diagnoses = diagnoses,
            focus = focus,
            secondary = secondary,
            budget = budget,
            minutes = minutes,
            reviewCount = review,
            newCount = newCount,
            playGames = playGames,
            todayPlanned = planned,
            todayDone = done,
            target = target,
            todayAnswered = if (hasAccuracy) queueDone else 0,
            todayCorrect = if (hasAccuracy) queueCorrect else 0,
            todayPassed = passed,
            headline = headline,
            focusLine = focusLine,
            flow = flow,
            steps = steps,
            dualTrack = dual,
            gameNote = gameNote,
        )
    }

    private fun StudyModule.label(): String = RecipeEngine.label(this)

    private fun pct(rate: Double?): String = rate?.let { "${(it * 100).toInt()}%" } ?: "样本不足"

    private fun classify(
        skill: CourseSkill,
        answered: Int,
        accuracy: Double?,
        days: Int,
    ): SkillState {
        val hasContent = skill.bank != null || skill.domain == SkillDomain.OPENING
        if (!hasContent) return SkillState.CONTENT_WIP
        if (answered == 0) return SkillState.NOT_STARTED
        val rate = accuracy ?: 0.0
        if (answered >= SkillMastery.WINDOW && rate >= MASTERED_RATE && days >= SkillMastery.MIN_DAYS) {
            return SkillState.MASTERED
        }
        if (answered >= SkillMastery.WINDOW && rate < BOTTLENECK_RATE) return SkillState.BOTTLENECK
        if (answered >= CONSOLIDATE_MIN && (rate < MASTERED_RATE || days < SkillMastery.MIN_DAYS)) {
            return SkillState.CONSOLIDATE
        }
        return SkillState.INSUFFICIENT
    }

    private val STATE_ORDER = mapOf(
        SkillState.BOTTLENECK to 0,
        SkillState.CONSOLIDATE to 1,
        SkillState.NOT_STARTED to 2,
        SkillState.INSUFFICIENT to 3,
        SkillState.MASTERED to 4,
    )

    private fun comparator(): Comparator<SkillDiagnosis> = Comparator { a, b ->
        val stateCompare = STATE_ORDER.getValue(a.state).compareTo(STATE_ORDER.getValue(b.state))
        if (stateCompare != 0) {
            stateCompare
        } else {
            when (a.state) {
                SkillState.BOTTLENECK, SkillState.CONSOLIDATE -> {
                    // 正确率升序 → 错题多优先 → 久未练优先
                    val rate = (a.accuracy ?: 0.0).compareTo(b.accuracy ?: 0.0)
                    if (rate != 0) rate else {
                        val wrong = b.wrongCount.compareTo(a.wrongCount)
                        if (wrong != 0) wrong else a.lastDay.compareTo(b.lastDay)
                    }
                }
                else -> a.skill.id.compareTo(b.skill.id)
            }
        }
    }

    /** 练习 vs 实战的决策矩阵。 */
    private fun dualTrackText(state: ProgressState): String {
        val practiceSamples = state.recentAnswers.filterKeys { it != StudyModule.PLAY }
            .values.flatten()
        val practiceRate = if (practiceSamples.isEmpty()) null
        else practiceSamples.count { it }.toDouble() / practiceSamples.size
        val playSamples = state.recentGames.takeLast(5)
        val playRate = if (playSamples.isEmpty()) null else playSamples.average()

        val practiceStrong = practiceRate != null && practiceSamples.size >= 10 && practiceRate >= 0.75
        val practiceWeak = practiceRate != null && practiceSamples.size >= 10 && practiceRate < 0.60
        val playStrong = playRate != null && playSamples.size >= 3 && playRate >= 0.60
        val playWeak = playRate != null && playSamples.size >= 3 && playRate <= 0.40
        // 样本是否真的够：不够才说"样本不足"，够但落在中间带要另给结论，
        // 否则练习 60–75%、实战 40–60% 这些组合会全部掉进兜底句，越练越说"样本不够"。
        val practiceEnough = practiceSamples.size >= 10
        val playEnough = playSamples.size >= 3

        val practiceText = practiceRate?.let { "练习正确率 ${(it * 100).toInt()}%（最近 ${practiceSamples.size} 题）" }
            ?: "练习样本不足"
        val playText = playRate?.let { "实战得分率 ${(it * 100).toInt()}%（最近 ${playSamples.size} 盘）" }
            ?: "实战样本不足"

        val verdict = when {
            practiceStrong && playWeak ->
                "转化缺陷：练习能做对的，在实战里用不出来。先复盘 2 盘，再做 3 道实战同型题，最后下 1 盘限制条件对局（不悔棋 / 每步 ≥5 秒 / 大漏 ≤1）。"
            practiceWeak && playWeak ->
                "知识点缺口：先把主攻技能练到一组题正确率 ≥" +
                    "${(StudyPlan.PASS_RATE * 100).toInt()}%，再回实战检验。"
            practiceWeak && playStrong ->
                "题型不匹配：练习数据偏弱但实战能赢，先复测该技能，再换同知识点、不同步数的题。"
            practiceStrong && playStrong ->
                "双轨都稳：可以准备晋级测试，或把时间挪到下一级预习。"
            !practiceEnough || !playEnough -> {
                val needQ = (10 - practiceSamples.size).coerceAtLeast(0)
                val needG = (3 - playSamples.size).coerceAtLeast(0)
                "样本还不够分层：练习还差 $needQ 题、实战还差 $needG 盘，补齐后再看这条结论。"
            }
            else ->
                "累计样本落在中间带：练习 ${pct(practiceRate)}、实战 ${pct(playRate)}，还没形成明确结论。" +
                    "今天先把主攻一组做到 ≥${(StudyPlan.PASS_RATE * 100).toInt()}%，再下 1–2 盘看能不能转化。"
        }
        return "双轨诊断（累计样本，不是当天）：$practiceText，$playText。\n$verdict"
    }

    /** 巩固步骤的题量（与方案文案里的 "3 题" 保持一致）。 */
    const val SECONDARY_COUNT = 3

    /** 主攻步骤的记账键。 */
    const val FOCUS_KEY = "focus"

    /** 实战步骤的记账键。 */
    const val PLAY_KEY = "play"

    fun secondaryKey(skillId: String): String = "secondary:$skillId"

    /** 把当前方案固化成当天锁：当天第一次打开时保存，之后所有入口都读同一份。 */
    fun lockOf(plan: StudyPlan): PlanLock = PlanLock(
        focusId = plan.focus?.skill?.id,
        secondaryIds = plan.secondary.map { it.skill.id },
        focusTarget = plan.target,
    )

    /** 今日队列：主攻 → 巩固（各 3 题）→ 实战收尾。 */
    fun queue(plan: StudyPlan): List<PlanAction> {
        val focus = plan.focus ?: return emptyList()
        val target = focusTarget(plan)
        return buildList {
            add(PlanAction(focus, target, PlanAction.Kind.FOCUS, FOCUS_KEY, target))
            plan.secondary.forEach { item ->
                add(
                    PlanAction(
                        item, SECONDARY_COUNT, PlanAction.Kind.CONSOLIDATE,
                        secondaryKey(item.skill.id), SECONDARY_COUNT,
                    )
                )
            }
            add(PlanAction(null, plan.playGames, PlanAction.Kind.PLAY, PLAY_KEY, plan.playGames))
        }
    }

    /**
     * 队列里的下一步：只按队列记账推进，自由加练不影响进度。
     * 返回的 [PlanAction.count] 是"还剩多少"，所以练了一半再点不会从头重练。
     */
    fun nextAction(plan: StudyPlan, planDone: Map<String, Int>): PlanAction? {
        val step = queue(plan).firstOrNull { (planDone[it.key] ?: 0) < it.required } ?: return null
        val remaining = (step.required - (planDone[step.key] ?: 0)).coerceAtLeast(1)
        return step.copy(count = remaining)
    }

    /** 与 [nextAction] 同一套判定，用来给队列步骤打勾。 */
    fun stepDone(plan: StudyPlan, planDone: Map<String, Int>): List<Boolean> =
        queue(plan).map { (planDone[it.key] ?: 0) >= it.required }

    /** 主攻完成线：题库不够预算题量时，把这批题全练完就算完成这一步。 */
    private fun focusTarget(plan: StudyPlan): Int {
        val available = plan.focus?.available ?: return plan.target
        return if (available > 0) minOf(plan.target, available) else plan.target
    }

    /** 今日是否通过（给结算与卡片用）。只报结果，题量交给任务列表，避免两处各报一个数。 */
    fun todayPassText(plan: StudyPlan): String {
        if (plan.focus == null) return ""
        val line = "通过线 ≥${(StudyPlan.PASS_RATE * 100).toInt()}%"
        if (plan.todayPassed == null) {
            // 已经练过、但答对数没记上（升级当天）：不能说"还没开始"，那和 8/8 直接打架。
            return if (plan.todayDone > 0) "今日正确率未记录（$line）" else "今日还没开始（$line）"
        }
        val acc = plan.todayAccuracy?.let { "${(it * 100).toInt()}%" } ?: "—"
        val passed = if (plan.todayPassed == true) "已通过" else "未通过"
        // 明确标注口径：这个数字只算队列里的刷题，实战不算在内。
        return "今日正确率 $acc（只看队列刷题，不含实战）· $passed（$line）"
    }

    /** 供 UI 显示日期（最近练习日）。 */
    fun lastPracticeText(day: Long): String =
        if (day <= 0) "未练" else LocalDate.ofEpochDay(day).toString()
}
