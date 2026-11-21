package com.zfdang.chess.study

/**
 * 每日配方引擎（P2：按课程阶段定权重，再叠加错题与每日评估微调）。
 *
 * 阶段权重表（30 分钟预算，按实际预算等比缩放）：
 * | 阶段 | 杀法 | 残局 | 中局 | 开局 | 实战 |
 * | 启蒙 1–2 | 12min/9 题 | 8min/6 题 | — | 3min/3 题（只讲原则） | 1 盘 |
 * | 入门 3–4 | 10min/8 题 | 8min/6 题 | — | 4min/4 题 | 1 盘 |
 * | 初级 5–6 | 8min/8 题 | 8min/6 题 | 6min/5 题 | 3min/4 题 | 2 盘 |
 * | 中级 7–8 | 6min/8 题 | 6min/5 题 | 8min/6 题 | 5min/5 题 | 2 盘 |
 * | 高级 9 | 4min/6 题 | 5min/4 题 | 8min/6 题 | 5min/5 题 | 2 盘 + 复盘 |
 *
 * 动态覆盖规则：
 * 1. 模块错误率 > 40% → 题量 +50%
 * 2. 模块错误率 < 15% → 难度档 +1
 * 3. 错题 1/3/7 天复现（由 ProgressTracker 提供 dueReviews）
 * 4. 实战近 10 盘胜率 > 70% 升 AI 档、< 30% 降
 * 5. 每日评估只调题量 / 难度，不改等级（升级走课程门槛 + 晋级测试）
 */
object RecipeEngine {

    private data class BaseSlot(val minutes: Int, val items: Int?)

    /** 各阶段基础配比：杀法 / 残局 / 中局 / 开局 / 实战(盘)。 */
    private val STAGE_BASE: Map<CurriculumStage, List<BaseSlot>> = mapOf(
        CurriculumStage.ENLIGHTEN to listOf(
            BaseSlot(12, 9), BaseSlot(8, 6), BaseSlot(0, null), BaseSlot(3, 3), BaseSlot(6, 1),
        ),
        CurriculumStage.BEGINNER to listOf(
            BaseSlot(10, 8), BaseSlot(8, 6), BaseSlot(0, null), BaseSlot(4, 4), BaseSlot(8, 1),
        ),
        CurriculumStage.ELEMENTARY to listOf(
            BaseSlot(8, 8), BaseSlot(8, 6), BaseSlot(6, 5), BaseSlot(3, 4), BaseSlot(10, 2),
        ),
        CurriculumStage.INTERMEDIATE to listOf(
            BaseSlot(6, 8), BaseSlot(6, 5), BaseSlot(8, 6), BaseSlot(5, 5), BaseSlot(10, 2),
        ),
        CurriculumStage.ADVANCED to listOf(
            BaseSlot(4, 6), BaseSlot(5, 4), BaseSlot(8, 6), BaseSlot(5, 5), BaseSlot(13, 2),
        ),
    )

    private val MODULE_ORDER = listOf(
        StudyModule.MATE, StudyModule.ENDGAME, StudyModule.MIDDLEGAME, StudyModule.OPENING, StudyModule.PLAY,
    )

    /**
     * 生成今日配方。
     *
     * @param level          当前等级 1–9
     * @param budgetMinutes  每日时间预算（分钟，含实战）
     * @param moduleTiers    各模块当前难度档
     * @param errorRates     各模块滚动错误率（0.0–1.0，null = 无数据）
     * @param dueReviewCount 今日到期错题数
     * @param trend          每日评估结论：退步就加大巩固题量，进步就把难度再抬一档
     * @param focusSkillId   诊断出的主攻技能 ID（模块内选题优先练它）
     * @param focusModule    主攻技能所属模块（在其任务 reason 里标注）
     * @param focusLabel     主攻技能名（写进 reason，UI 直接展示）
     * @param focusBudget    今日主攻题量：覆盖该模块的配方题量，保证与方案/开练一致
     */
    fun generate(
        level: Int,
        budgetMinutes: Int,
        moduleTiers: Map<StudyModule, Int>,
        errorRates: Map<StudyModule, Double>,
        dueReviewCount: Int,
        trend: TrainingTrend = TrainingTrend.UNKNOWN,
        focusSkillId: String? = null,
        focusModule: StudyModule? = null,
        focusLabel: String = "",
        focusBudget: Int = 0,
    ): DailyRecipe {
        val stage = CurriculumStage.of(level)
        val slots = STAGE_BASE.getValue(stage)
        val scale = budgetMinutes.coerceAtLeast(10).toDouble() / 30.0
        val tasks = mutableListOf<StudyTask>()

        MODULE_ORDER.forEachIndexed { i, module ->
            val slot = slots[i]
            if (slot.minutes == 0) return@forEachIndexed
            val minutes = (slot.minutes * scale).toInt().coerceAtLeast(if (module == StudyModule.PLAY) 5 else 2)
            var tier = moduleTiers[module] ?: 1
            val rate = errorRates[module]
            var items = slot.items ?: 0
            var reason = ""

            when (module) {
                StudyModule.PLAY -> {
                    items = slot.items ?: 1
                    if (level >= 8) items += 1
                    reason = if (level >= 8) "高等级：实战+复盘为主" else ""
                }
                else -> {
                    if (items == 0) return@forEachIndexed
                    // 题量随预算等比缩放：基准表的 items 按 30 分钟给出，不缩放就只是"写在纸上的数字"。
                    items = (items * scale).toInt().coerceAtLeast(1)
                    if (stage == CurriculumStage.ENLIGHTEN && module == StudyModule.OPENING) {
                        // 1–2 级开局只讲原则，不出定式：内容仍是开局常识题，但先把定位说清楚。
                        reason = "启蒙阶段开局只讲原则，不出定式"
                    }
                    if (rate != null && rate > 0.40) {
                        items = (items * 1.5).toInt()
                        reason = "错误率${(rate * 100).toInt()}%，加大题量"
                    }
                    if (rate != null && rate < 0.15) {
                        tier += 1
                        reason = "错误率仅${(rate * 100).toInt()}%，难度上调"
                    }
                    // 每日评估联动：退步先练熟，进步再加难度。放在错误率规则之后，避免互相覆盖。
                    when (trend) {
                        TrainingTrend.DECLINING -> {
                            items = (items * 1.3).toInt().coerceAtLeast(items + 1)
                            if (reason.isEmpty()) reason = "每日评估：状态回落，巩固基础"
                        }
                        TrainingTrend.IMPROVING -> {
                            tier = (tier + 1).coerceAtMost(MateTiers.stepsFor(5))
                            if (reason.isEmpty()) reason = "每日评估：状态上升，提高难度"
                        }
                        else -> Unit
                    }
                }
            }
            tasks.add(StudyTask(module, minutes, items, tier, reason))
        }

        // 主攻模块必须出现在今日配方里：本阶段没排到该模块（例如 4 级的中局）时补一条，
        // 题量统一用诊断给的主攻预算，保证方案卡、配方、开练三处数字一致。
        if (focusModule != null && focusBudget > 0) {
            val idx = tasks.indexOfFirst { it.module == focusModule }
            if (idx >= 0) {
                tasks[idx] = tasks[idx].copy(items = focusBudget)
            } else {
                tasks.add(
                    StudyTask(
                        focusModule,
                        (focusBudget * 2).coerceAtLeast(10),
                        focusBudget,
                        moduleTiers[focusModule] ?: 1,
                        "主攻 · ${focusLabel.ifEmpty { label(focusModule) }}",
                    ),
                )
            }
        }

        // 诊断主攻技能：不额外堆题量（题量由诊断方案里的预算决定），
        // 只在该模块任务上标出"主攻"，并在开练时优先出该知识点的题。
        if (focusModule != null && focusLabel.isNotEmpty()) {
            val idx = tasks.indexOfFirst { it.module == focusModule && it.items > 0 }
            if (idx >= 0) {
                val task = tasks[idx]
                val note = "主攻 · $focusLabel"
                tasks[idx] = task.copy(
                    reason = if (task.reason.isEmpty()) note else "$note；${task.reason}",
                )
            }
        }

        if (dueReviewCount > 0) {
            tasks.add(StudyTask(StudyModule.MATE, 2, dueReviewCount, 0, "错题复习（1/3/7 天间隔）"))
        }

        val total = tasks.sumOf { it.minutes }
        val trendPrefix = when (trend) {
            TrainingTrend.IMPROVING -> "每日评估：棋力上升，配方已提高难度。"
            TrainingTrend.DECLINING -> "每日评估：状态回落，配方已加大巩固题量。"
            TrainingTrend.STEADY -> "每日评估：与近期持平，保持节奏。"
            TrainingTrend.UNKNOWN -> ""
        }
        return DailyRecipe(
            tasks = tasks,
            level = level,
            summary = (if (trendPrefix.isEmpty()) "" else "$trendPrefix\n") +
                "共约 ${total} 分钟：" + tasks.joinToString("；") {
                    "${label(it.module)} ${it.minutes}min" + if (it.items > 0) "/${it.items}${unit(it.module)}" else ""
                },
            trend = trend,
            focusSkillId = focusSkillId,
            focusLabel = focusLabel,
        )
    }

    /** 实战 AI 档调整：近 10 盘胜率驱动，返回档位增量（-1/0/+1）。 */
    fun aiTierDelta(winRateLast10: Double): Int = when {
        winRateLast10 > 0.70 -> 1
        winRateLast10 < 0.30 -> -1
        else -> 0
    }

    fun label(module: StudyModule): String = when (module) {
        StudyModule.MATE -> "杀法"
        StudyModule.ENDGAME -> "实用残局"
        StudyModule.MIDDLEGAME -> "中局战术"
        StudyModule.OPENING -> "开局"
        StudyModule.PLAY -> "实战"
    }

    private fun unit(module: StudyModule): String = when (module) {
        StudyModule.PLAY -> "盘"
        else -> "题"
    }
}
