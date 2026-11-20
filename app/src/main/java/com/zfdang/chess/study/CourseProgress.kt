package com.zfdang.chess.study

/**
 * 课程进度与晋级门槛（P2）。
 *
 * 晋级规则（用户确认）：
 * - 硬门槛：本级技能全部达标（或老用户定位验证通过）才能参加晋级测试；
 * - 晋级测试 10 题，答对 7 题升一级；
 * - 不自动降级；每日评估只影响训练量与复习，不改等级；
 * - 老用户：低于当前等级的各等级默认"已通过"，当前等级做一次 10 题定位验证。
 */
object CourseProgress {

    /** 晋级测试 / 定位验证题数。 */
    const val GATE_QUESTIONS = 10

    /** 晋级测试通过线（答对题数）。 */
    const val PROMOTION_PASS = 7

    /** 定位验证通过线：只确认"这个等级不虚高"，比晋级测试宽松。 */
    const val PLACEMENT_PASS = 6

    enum class LevelState {
        /** 低于当前等级：已通过。 */
        PASSED,
        /** 当前等级，技能已达标或定位验证通过，可参加晋级测试。 */
        CURRENT_READY,
        /** 当前等级，还在积累技能达标。 */
        CURRENT_LEARNING,
        /** 高于当前等级：未解锁。 */
        LOCKED,
        /** 已是最高等级。 */
        MAX_LEVEL,
    }

    data class SkillStatus(
        val skill: CourseSkill,
        val log: SkillLog?,
        val mastered: Boolean,
        /** 题库可练题数（开局为常识题数）。 */
        val available: Int,
    ) {
        val answered: Int get() = log?.answered ?: 0
        val accuracy: Double? get() = log?.accuracy
    }

    data class LevelGate(
        val level: Int,
        val state: LevelState,
        /** 已达标技能数 / 本级技能总数（分母按实际技能数，不硬凑 5）。 */
        val mastered: Int,
        val total: Int,
        /** 距离升级还差什么；空 = 无阻塞。 */
        val blockers: List<String>,
        /** 是否可以立刻参加晋级测试。 */
        val canPromote: Boolean,
        /** 老用户当前等级是否已通过定位验证。 */
        val verified: Boolean,
    )

    fun statuses(
        state: ProgressState,
        course: CourseLevel,
        all: List<Puzzle>,
        openingCount: Int = OpeningQuestions.count(),
        overrides: Map<String, List<String>> = emptyMap(),
    ): List<SkillStatus> = course.skills.map { skill ->
        val available = when {
            skill.domain == SkillDomain.OPENING -> openingCount
            else -> all.count { SkillTags.matches(skill, it, overrides) }
        }
        SkillStatus(
            skill = skill,
            log = state.skills[skill.id],
            mastered = SkillMastery.isMastered(state.skills[skill.id]),
            available = available,
        )
    }

    /**
     * 等级门槛。 [currentLevel] 是用户当前等级，[verifiedLevel] 是老用户定位验证通过的等级。
     */
    fun levelGate(
        state: ProgressState,
        level: Int,
        currentLevel: Int,
        verifiedLevel: Int,
    ): LevelGate {
        val l = level.coerceIn(LevelModel.MIN_LEVEL, LevelModel.MAX_LEVEL)
        val course = Curriculum.of(l)
        val total = course.skills.size
        val masteredSkills = course.skills.filter { SkillMastery.isMastered(state.skills[it.id]) }
        val verified = verifiedLevel >= l

        if (currentLevel <= 0 || l > currentLevel) {
            return LevelGate(l, LevelState.LOCKED, masteredSkills.size, total, listOf("先完成当前等级课程"), false, false)
        }
        if (l < currentLevel) {
            return LevelGate(l, LevelState.PASSED, total, total, emptyList(), false, true)
        }
        if (l == LevelModel.MAX_LEVEL) {
            return LevelGate(l, LevelState.MAX_LEVEL, masteredSkills.size, total, emptyList(), false, verified)
        }

        val cleared = verified || masteredSkills.size == total
        val blockers = buildList {
            if (!verified) {
                val missing = course.skills.filterNot { SkillMastery.isMastered(state.skills[it.id]) }
                if (missing.isNotEmpty()) {
                    add("技能未达标：" + missing.joinToString("、") { it.name })
                }
                if (masteredSkills.size < total) {
                    add("或完成 10 题定位验证")
                }
            }
        }
        val gateState = if (cleared) LevelState.CURRENT_READY else LevelState.CURRENT_LEARNING
        return LevelGate(l, gateState, masteredSkills.size, total, blockers, cleared, verified)
    }

    /** 距离升级还差什么（给 Hub / 课程页的一句话）。 */
    fun gapText(gate: LevelGate): String = when (gate.state) {
        LevelState.CURRENT_READY -> "本级技能 ${gate.mastered}/${gate.total} 达标，可参加晋级测试"
        LevelState.CURRENT_LEARNING ->
            "本级技能 ${gate.mastered}/${gate.total} 达标" +
                if (gate.blockers.isEmpty()) "" else "；还差：" + gate.blockers.joinToString("；")
        LevelState.PASSED -> "已通过"
        LevelState.LOCKED -> "未解锁：先完成当前等级"
        LevelState.MAX_LEVEL -> "已是最高等级"
    }

    /** 技能状态一句话（课程页每行）：卡片上直接写完成度，不用回顶部看汇总。 */
    fun skillStatusText(status: SkillStatus): String {
        val pct = status.accuracy?.let { " · 正确率 ${(it * 100).toInt()}%" } ?: ""
        val base = if (status.mastered) {
            "已完成 · 可加练"
        } else {
            val days = (status.log?.days?.size ?: 0).coerceAtMost(SkillMastery.MIN_DAYS)
            "未完成 · 已完成 ${status.answered}/${SkillMastery.WINDOW} 题" +
                if (status.answered > 0) "$pct · 练习日 $days/${SkillMastery.MIN_DAYS}" else ""
        }
        val bank = when {
            status.skill.domain == SkillDomain.OPENING -> " · 开局常识 ${status.available} 道"
            status.available > 0 -> {
                val gap = (Curriculum.TARGET_PER_SKILL - status.available).coerceAtLeast(0)
                " · 可练 ${status.available} 题（目标 ${Curriculum.TARGET_PER_SKILL}" +
                    if (gap > 0) "，缺 $gap 题）" else "）"
            }
            else -> " · 内容建设中"
        }
        return base + bank
    }
}

/**
 * 课程版本迁移：只补"已通过等级"，不重置错题本、棋力记录与练习统计。
 */
object CurriculumMigration {

    /** 迁移后应承认的"已通过等级"：当前等级以下的都算通过，当前等级留给定位验证。 */
    fun verifiedAfterUpgrade(level: Int, currentVerified: Int): Int =
        if (level <= 0) currentVerified else maxOf(currentVerified, level - 1)

    fun needsMigration(savedVersion: Int): Boolean = savedVersion < Curriculum.VERSION

    /** 幂等：版本已是最新时什么都不做。 */
    fun ensure(store: StudyStore) {
        if (!needsMigration(store.loadCurriculumVersion())) return
        val level = store.loadLevel()
        store.saveVerifiedLevel(verifiedAfterUpgrade(level, store.loadVerifiedLevel()))
        store.saveCurriculumVersion(Curriculum.VERSION)
    }
}
