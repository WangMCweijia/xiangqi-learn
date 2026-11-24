package com.zfdang.chess.study

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 练习 + 实战双轨诊断（纯逻辑，不依赖 Android）。 */
class SkillDiagnosisTest {

    private val lv = 5

    private fun log(correct: Int, total: Int, days: List<Long>): SkillLog =
        SkillLog(recent = List(total) { it < correct }, days = days)

    /** 5 级全部技能默认达标，只留下需要测试的那一项。 */
    private fun masteredState(except: String? = null): ProgressState {
        val skills = Curriculum.of(lv).skills.mapNotNull { skill ->
            if (skill.domain == SkillDomain.THEORY) return@mapNotNull null
            if (skill.id == except) return@mapNotNull null
            skill.id to log(correct = 10, total = 10, days = listOf(1L, 2L))
        }.toMap()
        return ProgressState(skills = skills)
    }

    private fun diagnose(
        state: ProgressState,
        today: Long = 10L,
        planDone: Map<String, Int> = emptyMap(),
        planCorrect: Map<String, Int> = emptyMap(),
        planned: Int = 8,
        lock: PlanLock? = null,
    ) = SkillDiagnosisEngine.diagnose(
        state = state,
        level = lv,
        today = today,
        all = emptyList(),
        openingCount = 20,
        plannedItems = mapOf(StudyModule.MIDDLEGAME to planned),
        planDone = planDone,
        planCorrect = planCorrect,
        budgetMinutes = 30,
        dueReviewCount = 4,
        lock = lock,
    )

    /** 只留 tactics-3 一项瓶颈，其余技能达标。 */
    private fun weakTactics(correct: Int, days: List<Long>) : ProgressState {
        val state = masteredState(except = "tactics-3")
        return state.copy(skills = state.skills + ("tactics-3" to log(correct, 10, days)))
    }

    @Test
    fun `bottleneck is ranked before consolidate and becomes focus`() {
        var state = masteredState(except = "tactics-3")
        state = state.copy(
            skills = state.skills +
                ("tactics-3" to log(correct = 4, total = 10, days = listOf(1L))),
        )
        val plan = diagnose(state)
        assertEquals("tactics-3", plan.focus?.skill?.id)
        assertEquals(SkillState.BOTTLENECK, plan.focus?.state)
        // 主攻题量按预算走：30 分钟 → 8 题，先做至多 3 道到期错题。
        assertEquals(8, plan.budget)
        assertEquals(3, plan.reviewCount)
        assertEquals(5, plan.newCount)
        assertEquals(25, plan.minutes)
    }

    @Test
    fun `plan advances to the next step after the focus is completed`() {
        var state = masteredState(except = "tactics-3")
        state = state.copy(
            skills = state.skills - "mate-5" + ("tactics-3" to log(4, 10, listOf(1L))),
        )
        val plan = diagnose(state)
        assertEquals("tactics-3", plan.focus?.skill?.id)

        // 主攻还没做完：下一步仍是主攻。
        val first = SkillDiagnosisEngine.nextAction(plan, emptyMap())
        assertEquals(PlanAction.Kind.FOCUS, first?.kind)
        assertEquals(plan.budget, first?.count)

        // 主攻做完后：下一步是巩固，不会重复主攻。
        val focusDone = mapOf(SkillDiagnosisEngine.FOCUS_KEY to plan.target)
        val second = SkillDiagnosisEngine.nextAction(plan, focusDone)
        assertEquals(PlanAction.Kind.CONSOLIDATE, second?.kind)
        assertEquals(SkillDiagnosisEngine.SECONDARY_COUNT, second?.count)
        assertTrue(second?.skill?.id != "tactics-3")

        // 所有巩固做完后：进入实战收尾。
        val secondaryDone = focusDone + plan.secondary.associate {
            SkillDiagnosisEngine.secondaryKey(it.skill.id) to SkillDiagnosisEngine.SECONDARY_COUNT
        }
        val third = SkillDiagnosisEngine.nextAction(plan, secondaryDone)
        assertEquals(PlanAction.Kind.PLAY, third?.kind)
        assertEquals(plan.playGames, third?.count)

        // 实战也完成：今日没有下一步。
        val allDone = secondaryDone + (SkillDiagnosisEngine.PLAY_KEY to plan.playGames)
        assertNull(SkillDiagnosisEngine.nextAction(plan, allDone))
    }

    @Test
    fun `step marks follow the same completion rules`() {
        var state = masteredState(except = "tactics-3")
        state = state.copy(
            skills = state.skills - "mate-5" + ("tactics-3" to log(4, 10, listOf(1L))),
        )
        val plan = diagnose(state)
        val marks = SkillDiagnosisEngine.stepDone(
            plan, mapOf(SkillDiagnosisEngine.FOCUS_KEY to plan.target),
        )
        assertTrue(marks[0])
        assertEquals(1 + plan.secondary.size + 1, marks.size)
        assertFalse(marks[1])
    }

    @Test
    fun `content in progress never becomes focus`() {
        // 理论上没有题库 / 没有开局内容，但本级没有 theory 技能，这里只验证排序里不出现内容建设中的技能。
        val plan = diagnose(masteredState())
        assertNull(plan.focus)
        assertTrue(plan.headline.contains("晋级"))
    }

    @Test
    fun `today passes only when target completed and module accuracy reaches 75 percent`() {
        var state = masteredState(except = "tactics-3")
        state = state.copy(
            skills = state.skills + ("tactics-3" to log(correct = 4, total = 10, days = listOf(1L))),
            dailyLog = listOf(
                DailyStat(
                    day = 10L,
                    answered = 8,
                    correct = 7,
                    modules = mapOf(StudyModule.MIDDLEGAME.name to DayCount(8, 7)),
                    skills = mapOf("tactics-3" to DayCount(8, 7)),
                ),
            ),
        )
        val passed = diagnose(
            state,
            planDone = mapOf(SkillDiagnosisEngine.FOCUS_KEY to 8),
            planCorrect = mapOf(SkillDiagnosisEngine.FOCUS_KEY to 7),
        )
        assertTrue(passed.todayPassed == true)
        assertEquals(8, passed.todayAnswered)
        assertEquals(8, passed.todayDone)

        // 通过率只认队列内答题：队列 5/8 对就不通过，哪怕当天模块整体正确率很高。
        val failed = diagnose(
            state,
            planDone = mapOf(SkillDiagnosisEngine.FOCUS_KEY to 8),
            planCorrect = mapOf(SkillDiagnosisEngine.FOCUS_KEY to 5),
        )
        assertFalse(failed.todayPassed == true)
    }

    @Test
    fun `insufficient samples do not claim a bottleneck`() {
        var state = masteredState(except = "tactics-3")
        state = state.copy(
            skills = state.skills + ("tactics-3" to log(correct = 2, total = 4, days = listOf(1L))),
        )
        assertEquals(SkillState.INSUFFICIENT, diagnose(state).focus?.state)
    }

    @Test
    fun `budget follows the daily time setting`() {
        assertEquals(6, SkillDiagnosisEngine.budgetFor(15))
        assertEquals(8, SkillDiagnosisEngine.budgetFor(30))
        assertEquals(12, SkillDiagnosisEngine.budgetFor(45))
    }

    @Test
    fun `target follows today recipe items instead of the raw budget`() {
        var state = masteredState(except = "tactics-3")
        state = state.copy(
            skills = state.skills + ("tactics-3" to log(correct = 4, total = 10, days = listOf(1L))),
        )
        // 30 分钟预算原本是 8 题，但今日配方这个模块只排了 6 题：方案必须按 6 题走。
        val plan = diagnose(state, planned = 6)
        assertEquals(6, plan.target)
        assertEquals(8, plan.budget)
        assertEquals(3, plan.reviewCount)
        assertEquals(3, plan.newCount)
        assertTrue(plan.steps.first().contains("共 6 道"))
        // 实际开练也必须只练 6 题，不能按预算 8 题。
        val action = SkillDiagnosisEngine.nextAction(plan, emptyMap())
        assertEquals(6, action!!.count)
    }

    @Test
    fun `pass text reports accuracy only so it never disagrees with task list counts`() {
        var state = masteredState(except = "tactics-3")
        state = state.copy(
            skills = state.skills + ("tactics-3" to log(correct = 4, total = 10, days = listOf(1L))),
            dailyLog = listOf(
                DailyStat(
                    day = 10L,
                    answered = 14,
                    correct = 6,
                    modules = mapOf(StudyModule.MIDDLEGAME.name to DayCount(14, 6)),
                ),
            ),
        )
        val plan = diagnose(
            state,
            planDone = mapOf(SkillDiagnosisEngine.FOCUS_KEY to 14),
            planCorrect = mapOf(SkillDiagnosisEngine.FOCUS_KEY to 6),
        )
        val text = SkillDiagnosisEngine.todayPassText(plan)
        assertTrue(text.contains("今日正确率 42%"))
        assertTrue(text.contains("未通过（通过线 ≥75%）"))
        // 口径写清楚：只统计队列刷题，实战成绩不算在内。
        assertTrue(text.contains("不含实战"))
        // 题量只由任务列表报，通过结果里不再出现第二个题量。
        assertFalse(text.contains("/"))
        assertFalse(text.contains("14"))
    }

    @Test
    fun `flow states the same order and counts as the steps`() {
        var state = masteredState(except = "tactics-3")
        state = state.copy(
            skills = state.skills + ("tactics-3" to log(correct = 4, total = 10, days = listOf(1L))),
        )
        val plan = diagnose(state, planned = 6)
        assertTrue(plan.flow.startsWith("主攻「"))
        assertTrue(plan.flow.contains("共 6 道"))
        assertTrue(plan.flow.contains("→ 实战 ${plan.playGames} 盘"))
        assertTrue(plan.steps.first().contains("共 6 道"))
    }

    @Test
    fun `free practice never completes a plan step`() {
        var state = masteredState(except = "tactics-3")
        state = state.copy(
            skills = state.skills - "mate-5" + ("tactics-3" to log(correct = 4, total = 10, days = listOf(1L))),
        )
        val plan = diagnose(state)
        // 自由加练练满了同模块同技能，但队列记账为空：方案仍停在第一步。
        val practicedFreely = state.copy(
            dailyLog = listOf(
                DailyStat(
                    day = 10L,
                    skills = mapOf("tactics-3" to DayCount(plan.target, plan.target)),
                ),
            ),
        )
        assertFalse(SkillDiagnosisEngine.stepDone(plan, emptyMap())[0])
        assertEquals(PlanAction.Kind.FOCUS, SkillDiagnosisEngine.nextAction(plan, emptyMap())?.kind)
        // 只有从队列开练（记账命中）才算完成。
        val planDone = mapOf(SkillDiagnosisEngine.FOCUS_KEY to plan.target)
        assertTrue(SkillDiagnosisEngine.stepDone(plan, planDone)[0])
        assertEquals(PlanAction.Kind.CONSOLIDATE, SkillDiagnosisEngine.nextAction(plan, planDone)?.kind)
        // practicedFreely 只用于说明"答题记录本身不再决定队列进度"。
        assertEquals(plan.target, practicedFreely.dailyLog.first().skill("tactics-3")?.answered)
    }

    @Test
    fun `partially finished focus continues with the remaining count`() {
        var state = masteredState(except = "tactics-3")
        state = state.copy(
            skills = state.skills - "mate-5" + ("tactics-3" to log(correct = 4, total = 10, days = listOf(1L))),
        )
        val plan = diagnose(state, planned = 6)
        val action = SkillDiagnosisEngine.nextAction(
            plan, mapOf(SkillDiagnosisEngine.FOCUS_KEY to 2),
        )
        assertEquals(4, action?.count)
        assertEquals(6, action?.required)
    }

    @Test
    fun `practice strong but play weak reports conversion defect`() {
        var state = masteredState(except = "tactics-3")
        state = state.copy(
            recentAnswers = mapOf(StudyModule.MATE to List(10) { true }),
            recentGames = listOf(0.0, 0.0, 0.0, 0.5),
            skills = state.skills + ("tactics-3" to log(4, 10, listOf(1L))),
        )
        val plan = diagnose(state)
        assertTrue(plan.dualTrack.contains("转化缺陷"))
    }

    @Test
    fun `game record attributes losses to the right phase`() {
        val record = GameDiagnosis.analyze(
            humanRed = true,
            result = 0.0,
            day = 10L,
            opponentTier = "初级",
            opponentLevel = 6,
            userLevel = 5,
            scores = listOf(0f, 2f, 2f, -1f),
            pieces = listOf(32, 32, 32, 32),
            finalFen = "",
        )
        assertEquals(1, record.blunders)
        assertEquals(3.0, record.openingLoss, 0.001)
        assertEquals(0.0, record.middlegameLoss, 0.001)
    }

    @Test
    fun `conversion failure is flagged when endgame edge is wasted`() {
        val record = GameDiagnosis.analyze(
            humanRed = true,
            result = 0.5,
            day = 1L,
            opponentTier = "初级",
            opponentLevel = 6,
            userLevel = 6,
            scores = listOf(0f, 2f, 0f),
            pieces = listOf(32, 32, 8),
            finalFen = "",
        )
        assertTrue(record.conversionFailure)
    }

    @Test
    fun `locked queue keeps the same skills after the focus is mastered`() {
        val before = weakTactics(correct = 4, days = listOf(1L))
        val first = diagnose(before)
        assertEquals("tactics-3", first.focus?.skill?.id)
        val lock = SkillDiagnosisEngine.lockOf(first)
        assertEquals("tactics-3", lock.focusId)
        assertEquals(first.secondary.map { it.skill.id }, lock.secondaryIds)

        // 主攻练完、达标后：不锁会换技能，锁了必须还是同一条队列。
        val after = weakTactics(correct = 10, days = listOf(1L, 2L))
        assertTrue(diagnose(after).focus?.skill?.id != "tactics-3")
        val locked = diagnose(after, lock = lock)
        assertEquals("tactics-3", locked.focus?.skill?.id)
        assertEquals(lock.secondaryIds, locked.secondary.map { it.skill.id })
        assertEquals(first.target, locked.target)
    }

    @Test
    fun `locked target ignores later recipe changes`() {
        val state = weakTactics(correct = 4, days = listOf(1L))
        val first = diagnose(state, planned = 6)
        assertEquals(6, first.target)
        val lock = SkillDiagnosisEngine.lockOf(first)
        // 配方后来变成 8 题，今天仍按首次锁定的 6 题结算。
        assertEquals(6, diagnose(state, planned = 8, lock = lock).target)
    }

    @Test
    fun `empty lock does not pick a new focus when practice changes`() {
        val state = weakTactics(correct = 3, days = listOf(1L))
        assertNotNull(diagnose(state).focus)
        assertNull(diagnose(state, lock = PlanLock(null, emptyList())).focus)
    }

    @Test
    fun `difficulty mismatch requires three recent games two levels up`() {
        val record = GameRecord(
            day = 1L,
            result = 0.0,
            opponentTier = "中级",
            opponentLevel = 8,
            userLevel = 5,
            moves = 40,
            finalFen = "",
            openingLoss = 2.0,
        )
        val summary = GameDiagnosis.summarize(listOf(record, record, record))
        assertTrue(summary.difficultyMismatch)
        assertTrue(summary.text.isNotEmpty())
        assertNotNull(summary.worstPhase)
    }

    @Test
    fun `mid band data is not reported as insufficient sample`() {
        // 练习 72.5%、实战 80%：样本足够，只是落在强弱判定线之间。
        val state = ProgressState(
            recentAnswers = mapOf(StudyModule.MIDDLEGAME to List(80) { it < 58 }),
            recentGames = listOf(1.0, 1.0, 1.0, 1.0, 0.0),
        )
        val note = diagnose(state).gameNote
        assertFalse("样本够了就不该再说样本不足", note.contains("样本还不够分层"))
        assertTrue(note.contains("中间带"))
    }

    @Test
    fun `insufficient sample says how many are still missing`() {
        val state = ProgressState(
            recentAnswers = mapOf(StudyModule.MIDDLEGAME to List(5) { true }),
            recentGames = listOf(1.0),
        )
        val note = diagnose(state).gameNote
        assertTrue(note.contains("样本还不够分层"))
        assertTrue(note.contains("还差 5 题"))
        assertTrue(note.contains("还差 2 盘"))
    }

    @Test
    fun `completed queue without recorded accuracy does not say not started`() {
        // 升级当天：完成量记着 8 题，答对数还没记上。不能报"今日还没开始"。
        val plan = diagnose(
            ProgressState(),
            planDone = mapOf(SkillDiagnosisEngine.FOCUS_KEY to 8),
        )
        val text = SkillDiagnosisEngine.todayPassText(plan)
        assertFalse(text.contains("还没开始"))
        assertTrue(text.contains("未记录"))
    }
}
