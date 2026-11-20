package com.zfdang.chess.study

/**
 * 知识点归因：把一次答题映射到课程技能。
 *
 * 优先级：
 * 1. 练习会话显式指定了 skillId（课程页 / 知识点入口）——直接用它；
 * 2. 否则按当前等级课程里同领域的技能 + 题库标签反查：
 *    - 杀法：连杀步数命中技能区间；
 *    - 实用残局：子力数 + 步数；
 *    - 中局战术：题目 motifs 命中技能主题；
 *    - 打谱：题材命中名局片段。
 * 3. 步数/主题都不命中时，退到同领域"步数最接近"的技能，保证每次答题都有归因。
 * 4. 开局常识题归到本级唯一的开局技能；PLAY 不归技能。
 */
object SkillAttribution {

    /** 开局常识题（无棋盘）没有 Puzzle，直接按等级归到本级开局技能。 */
    fun openingSkillId(level: Int): String? =
        Curriculum.of(level.coerceAtLeast(LevelModel.MIN_LEVEL))
            .skillsOf(SkillDomain.OPENING)
            .firstOrNull()?.id

    /** 按题目 + 模块 + 等级反查技能；返回空列表表示不归因（PLAY / 题库未覆盖）。 */
    fun skillsFor(
        puzzle: Puzzle,
        level: Int,
        module: StudyModule,
        overrides: Map<String, List<String>> = emptyMap(),
    ): List<String> {
        if (module == StudyModule.PLAY) return emptyList()
        val course = Curriculum.of(level.coerceIn(LevelModel.MIN_LEVEL, LevelModel.MAX_LEVEL))
        // 中局模块同时承载"中局战术"与"打谱片段"两类课程技能，按主题/题材区分。
        val domains = when (module) {
            StudyModule.MATE -> listOf(SkillDomain.MATE)
            StudyModule.ENDGAME -> listOf(SkillDomain.ENDGAME)
            StudyModule.MIDDLEGAME -> listOf(SkillDomain.TACTICS, SkillDomain.REPLAY)
            StudyModule.OPENING -> listOf(SkillDomain.OPENING)
            StudyModule.PLAY -> return emptyList()
        }
        val candidates = domains.flatMap { course.skillsOf(it) }.filter { it.bank != null }
        if (candidates.isEmpty()) {
            // 本级没有该领域的技能：到全课程表里找最接近的一项（例如低等级的中局题）。
            val global = Curriculum.allLevels().flatMap { lv ->
                domains.flatMap { lv.skillsOf(it) }
            }.filter { it.bank != null }
            return global.filter { SkillTags.matches(it, puzzle, overrides) }
                .map { it.id }
                .ifEmpty { listOfNotNull(nearest(global, puzzle)?.id) }
        }
        val exact = candidates.filter { SkillTags.matches(it, puzzle, overrides) }
        if (exact.isNotEmpty()) return exact.map { it.id }
        return listOfNotNull(nearest(candidates, puzzle)?.id)
    }

    /** 命中不到时的兜底：同领域里技能步数区间离题目最近的一项。 */
    private fun nearest(skills: List<CourseSkill>, puzzle: Puzzle): CourseSkill? {
        if (skills.isEmpty()) return null
        return skills.minByOrNull { skill ->
            val tag = skill.bank ?: return@minByOrNull Int.MAX_VALUE
            when {
                puzzle.steps < tag.minSteps -> tag.minSteps - puzzle.steps
                puzzle.steps > tag.maxSteps -> puzzle.steps - tag.maxSteps
                else -> 0
            }
        }
    }
}
