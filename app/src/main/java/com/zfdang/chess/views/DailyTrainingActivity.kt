package com.zfdang.chess.views

import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.zfdang.chess.GameActivity
import com.zfdang.chess.R
import com.zfdang.chess.Settings
import com.zfdang.chess.study.AiTier
import com.zfdang.chess.study.CourseSkill
import com.zfdang.chess.study.Curriculum
import com.zfdang.chess.study.DailyEvaluator
import com.zfdang.chess.study.LevelModel
import com.zfdang.chess.study.OpeningQuestions
import com.zfdang.chess.study.PlanAction
import com.zfdang.chess.study.ProgressTracker
import com.zfdang.chess.study.Puzzle
import com.zfdang.chess.study.PuzzleBank
import com.zfdang.chess.study.PuzzleCategory
import com.zfdang.chess.study.PuzzlePicker
import com.zfdang.chess.study.RecipeEngine
import com.zfdang.chess.study.SkillDiagnosis
import com.zfdang.chess.study.SkillDiagnosisEngine
import com.zfdang.chess.study.SkillDomain
import com.zfdang.chess.study.SkillTags
import com.zfdang.chess.study.StudyModule
import com.zfdang.chess.study.StudyPlan
import com.zfdang.chess.study.StudySession
import com.zfdang.chess.study.StudyStore
import com.zfdang.chess.study.TacticMotifs
import java.time.LocalDate

/**
 * 每日训练：今日配方 + 五个训练入口（杀法 / 中局战术 / 实用残局 / 开局 / 实战）。
 *
 * 中局战术进入后再选六个知识点（牵制 / 闪击 / 兑子 / 先弃后取 / 顿挫 / 腾挪），
 * 每个知识点都指向题库里按正解打标、CI 复算校验过的题。
 * 从学习中心进入后才展开具体入口，学习中心本身只保留三个卡：
 * 本级课程（长期）、每日训练、错题本（复练）。
 */
class DailyTrainingActivity : AppCompatActivity() {

    private lateinit var store: StudyStore
    private val quizRunner by lazy { OpeningQuizRunner(this, store) { render() } }

    /** 当前诊断出的学习方案：今日队列与自由加练都从这里取数。 */
    private var plan: StudyPlan? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_daily_training)
        store = StudyStore(this)

        findViewById<Button>(R.id.daily_back).setOnClickListener { finish() }
        findViewById<Button>(R.id.daily_continue).setOnClickListener { continuePlan() }
        findViewById<Button>(R.id.daily_mate).setOnClickListener { startMatePractice() }
        findViewById<Button>(R.id.daily_endgame).setOnClickListener {
            startCategoryPractice(StudyModule.ENDGAME, PuzzleCategory.ENDGAME, 6)
        }
        findViewById<Button>(R.id.daily_midgame).setOnClickListener { showTacticPicker() }
        findViewById<Button>(R.id.daily_opening).setOnClickListener { startOpeningQuiz() }
        findViewById<Button>(R.id.daily_play).setOnClickListener { startPlay() }
        findViewById<Button>(R.id.daily_budget).setOnClickListener { showBudgetDialog() }
    }

    override fun onResume() {
        super.onResume()
        render()
        showPracticeSummaryIfAny()
    }

    private fun render() {
        val level = store.loadLevel()
        val levelText = findViewById<TextView>(R.id.daily_level)
        if (level == 0) {
            levelText.text = "尚未定级"
            findViewById<TextView>(R.id.daily_recipe).text =
                "请先在学习中心完成能力测评或自报等级，再开始每日训练。"
            findViewById<Button>(R.id.daily_continue).isEnabled = false
            listOf(R.id.daily_mate, R.id.daily_endgame, R.id.daily_midgame, R.id.daily_opening, R.id.daily_play)
                .forEach { findViewById<Button>(it).isEnabled = false }
            return
        }
        levelText.text = "当前等级：${LevelModel.title(level)}（$level 级）"

        val today = LocalDate.now().toEpochDay()
        val progress = store.loadProgress()
        val evaluation = DailyEvaluator.evaluate(progress, today)
        val budgetMinutes = store.loadBudget()
        val bank = PuzzleBank.load(this)
        val overrides = store.loadSkillOverrides()
        val dueCount = ProgressTracker.dueReviews(progress, today)
        val planDone = store.loadPlanDone(today)
        val planCorrect = store.loadPlanCorrect(today)
        // 与学习中心共用当天锁定：先打开哪个页面都一样，不会生成第二套队列。
        val todayLock = store.loadPlanLock(today, level)
        val prePlan = SkillDiagnosisEngine.diagnose(
            state = progress,
            level = level,
            today = today,
            all = bank,
            overrides = overrides,
            openingCount = OpeningQuestions.count(),
            plannedItems = emptyMap(),
            planDone = planDone,
            planCorrect = planCorrect,
            budgetMinutes = budgetMinutes,
            dueReviewCount = dueCount,
            lock = todayLock,
            avoidFocusId = if (todayLock == null) store.focusToRotate(today) else null,
        )
        val lock = todayLock ?: SkillDiagnosisEngine.lockOf(prePlan)
            .also {
                store.savePlanLock(today, level, it)
                store.noteFocusDay(today, it.focusId)
            }
        val focus = prePlan.focus
        // 与学习中心同一规则：主攻题量取预算与题库可练量的较小值，并写进今日配方。
        val focusBudget = focus?.let { f ->
            if (f.available > 0) minOf(prePlan.budget, f.available) else prePlan.budget
        } ?: 0
        val cached = store.loadRecipe(today)?.takeIf {
            store.loadRecipeBudget() == budgetMinutes &&
                it.trend == evaluation.trend &&
                it.focusSkillId == focus?.skill?.id
        }
        val todayRecipe = cached ?: run {
            RecipeEngine.generate(
                level = level,
                budgetMinutes = budgetMinutes,
                moduleTiers = store.loadTiers(),
                errorRates = StudyModule.values().mapNotNull { m -> progress.errorRate(m)?.let { m to it } }.toMap(),
                dueReviewCount = dueCount,
                trend = evaluation.trend,
                focusSkillId = focus?.skill?.id,
                focusModule = focus?.module,
                focusLabel = focus?.skill?.name ?: "",
                focusBudget = focusBudget,
            ).also { store.saveRecipe(today, it, budgetMinutes) }
        }
        val fullPlan = SkillDiagnosisEngine.diagnose(
            state = progress,
            level = level,
            today = today,
            all = bank,
            overrides = overrides,
            openingCount = OpeningQuestions.count(),
            // 同一模块可能有多条任务（主练 + 错题复习），题量要相加；associate 会被后一条覆盖。
            plannedItems = todayRecipe.tasks.groupBy { it.module }
                .mapValues { (_, tasks) -> tasks.sumOf { it.items } },
            planDone = planDone,
            planCorrect = planCorrect,
            budgetMinutes = budgetMinutes,
            dueReviewCount = dueCount,
            lock = lock,
        )
        plan = fullPlan

        // 顶部只放一条今日队列：主攻 → 巩固 → 实战。做完这条就是今天完成。
        findViewById<TextView>(R.id.daily_recipe).text = queueText(fullPlan, planDone)
        renderContinueButton(fullPlan, planDone)
        applyModuleLocks(level)

        // 四维之外再给一行实战对手说明：难度只来自 AI 强度，不让子、不让先。
        val winRate = progress.winRateLast10()
        val winLine = if (winRate == null) "实战：暂无记录" else "实战胜率 ${(winRate * 100).toInt()}%（近 ${progress.recentGames.size} 盘）"
        findViewById<TextView>(R.id.daily_stats).text = winLine
        findViewById<TextView>(R.id.daily_ai).text = aiOpponentText()
        renderFreeDone(today)
    }

    /** 唯一的主按钮：永远从队列里下一个没完成的步骤开始。 */
    private fun continuePlan() {
        val current = plan ?: return
        val today = LocalDate.now().toEpochDay()
        val action = SkillDiagnosisEngine.nextAction(current, store.loadPlanDone(today))
        when {
            action != null -> startPlanAction(action)
            current.focus == null -> toast("本级技能已达标，可参加晋级测试。")
            else -> toast("今日方案已完成，可以自由加练。")
        }
    }

    private fun renderContinueButton(plan: StudyPlan, done: Map<String, Int>) {
        val steps = SkillDiagnosisEngine.queue(plan)
        val marks = SkillDiagnosisEngine.stepDone(plan, done)
        val index = marks.indexOfFirst { !it }
        findViewById<Button>(R.id.daily_continue).apply {
            isEnabled = steps.isNotEmpty()
            text = when {
                steps.isEmpty() -> "本级技能已达标 · 参加晋级测试"
                index < 0 -> "今日方案已完成 · 可自由加练"
                else -> {
                    val step = steps[index]
                    val finished = (done[step.key] ?: 0).coerceAtMost(step.required)
                    "继续第 ${index + 1} 步 · ${step.label}（$finished/${step.required}${step.unit}）"
                }
            }
        }
    }

    /** 队列文本：这是全页唯一一处"今天做什么、做到哪"。 */
    private fun queueText(plan: StudyPlan, done: Map<String, Int>): String {
        val steps = SkillDiagnosisEngine.queue(plan)
        val marks = SkillDiagnosisEngine.stepDone(plan, done)
        val current = marks.indexOfFirst { !it }
        return buildString {
            if (steps.isEmpty()) {
                append("本级技能已达标：去参加晋级测试，或预习下一级技能。")
            } else {
                append("今天按顺序做：")
                steps.forEachIndexed { index, step ->
                    val finished = (done[step.key] ?: 0).coerceAtMost(step.required)
                    val mark = when {
                        marks[index] -> "✓"
                        index == current -> "▶"
                        else -> "·"
                    }
                    append("\n$mark ${index + 1}. ${step.label}　$finished/${step.required}${step.unit}")
                }
            }
            val passText = SkillDiagnosisEngine.todayPassText(plan)
            if (passText.isNotEmpty()) append("\n").append(passText)
            // 题库扩充后仍可能有小池子技能：明确告诉用户这是"轮换复练"，不是出 bug。
            plan.focus?.let { focus ->
                if (focus.available in 1..15) {
                    append("\n提示：该技能题库共 ${focus.available} 题，练完会轮换复练。")
                }
            }
            if (plan.gameNote.isNotEmpty()) append("\n").append(plan.gameNote)
        }
    }

    /** 今日自由加练：只展示，不参与方案完成度。 */
    private fun renderFreeDone(today: Long) {
        val free = store.loadFreeDone(today)
        val text = free.entries
            .filter { it.value > 0 }
            .sortedBy { it.key.ordinal }
            .joinToString("　") { (module, count) ->
                "${RecipeEngine.label(module)} $count${if (module == StudyModule.PLAY) "盘" else "题"}"
            }
        findViewById<TextView>(R.id.daily_stats).text = buildString {
            append(findViewById<TextView>(R.id.daily_stats).text)
            if (text.isNotEmpty()) append("\n今日加练：$text")
        }
    }

    /** 执行方案的下一步：主攻 / 巩固按技能练，收尾进实战。 */
    private fun startPlanAction(action: PlanAction) {
        val diagnosis = action.diagnosis
        if (diagnosis == null) {
            startPlay(action.count, action.key)
            return
        }
        if (diagnosis.skill.domain == SkillDomain.OPENING) {
            startOpeningQuiz(action.count, action.key)
            return
        }
        startSkillPractice(diagnosis, action.count, action.key)
    }

    /** 按知识点练一组：主攻沿用"先到期错题再补新题"，巩固直接按技能抽题。 */
    private fun startSkillPractice(diagnosis: SkillDiagnosis, count: Int, planStepKey: String) {
        if (!PuzzleBank.isAvailable(this)) {
            toast("题库尚未生成，请稍后再试。")
            return
        }
        val skill = diagnosis.skill
        val today = LocalDate.now().toEpochDay()
        val recent = store.loadRecentPuzzles()
        val isFocus = plan?.focus?.skill?.id == skill.id
        val dueIds = if (isFocus) {
            ProgressTracker.dueReviewItems(store.loadProgress(), today)
                .filter { it.module == diagnosis.module }
                .map { it.puzzleId }
                .toSet()
        } else {
            emptySet()
        }
        val puzzles = if (isFocus) {
            focusPuzzles(diagnosis.module, skill, count, recent, today)
        } else {
            PuzzleBank.pickForSkill(
                PuzzleBank.load(this),
                skill,
                count,
                store.loadSkillOverrides(),
                recent = recent,
                today = today,
            ).puzzles
        }
        if (puzzles.isEmpty()) {
            // 技能题库缺口时退回到同模块的常规训练，并继续按这一步记账。
            toast("「${skill.name}」题库不足，先按模块练。")
            when (diagnosis.module) {
                StudyModule.MATE -> startFallbackMate(count, planStepKey)
                StudyModule.ENDGAME ->
                    startFallbackCategory(StudyModule.ENDGAME, PuzzleCategory.ENDGAME, count, planStepKey)
                StudyModule.MIDDLEGAME -> startFallbackTactic(count, planStepKey)
                StudyModule.OPENING -> startOpeningQuiz(count, planStepKey)
                StudyModule.PLAY -> startPlay(count, planStepKey)
            }
            return
        }
        store.notePuzzlesShown(puzzles.map { it.id }, today)
        StudySession.start(
            puzzles,
            StudySession.Mode.PRACTICE,
            diagnosis.module,
            skillId = skill.id,
            planStepKey = planStepKey,
            reviewPuzzleIds = dueIds,
        )
        startActivity(Intent(this, PuzzleActivity::class.java))
    }

    /** 实战对手：只按 AI 强度标注约等于几级，不让子、不让先。 */
    private fun aiOpponentText(): String {
        val tier = try {
            Settings(this).resolveAiTier()
        } catch (e: Exception) {
            null
        } ?: return "实战对手：按手动深度设置"
        val approx = when (tier) {
            AiTier.NEWBIE -> 2
            AiTier.EASY -> 4
            AiTier.NORMAL -> 6
            AiTier.MEDIUM -> 8
            AiTier.HARD, AiTier.EXPERT -> 9
        }
        return "实战对手：${tier.label}（深度 ${tier.depth}），约等于 $approx 级　不含让子/让先"
    }

    /**
     * 模块解锁：卡片只负责"想练什么练什么"，不再显示今日完成度，
     * 也不再因为方案主攻项而改变出题范围——那会让加练和方案混成一套。
     */
    private fun applyModuleLocks(level: Int) {
        val buttons = mapOf(
            StudyModule.MATE to R.id.daily_mate,
            StudyModule.ENDGAME to R.id.daily_endgame,
            StudyModule.MIDDLEGAME to R.id.daily_midgame,
            StudyModule.OPENING to R.id.daily_opening,
            StudyModule.PLAY to R.id.daily_play,
        )
        val labels = mapOf(
            StudyModule.MATE to "自由加练 · 杀法　 →\n摆棋盘，找正解着法完成连杀",
            StudyModule.MIDDLEGAME to "自由加练 · 中局战术　 →\n牵制 / 闪击 / 兑子 / 先弃后取 / 顿挫 / 腾挪",
            StudyModule.ENDGAME to "自由加练 · 实用残局　 →\n子力精简，练收宫与精确计算（和杀法分开入口）",
            StudyModule.OPENING to "自由加练 · 开局常识　 →\n布局原则与常见套路，避免开局吃亏",
            StudyModule.PLAY to "自由加练 · 实战对弈　 →\n人机对局，按水平适配难度",
        )
        for ((module, id) in buttons) {
            val unlock = Curriculum.unlock(module, level)
            findViewById<Button>(id).apply {
                isEnabled = unlock.unlocked
                alpha = if (unlock.unlocked) 1f else 0.5f
                text = labels.getValue(module) +
                    if (unlock.unlocked) "\n不计入今日方案" else "\n未解锁：${unlock.reason}"
            }
        }
    }

    /** 一次训练结束后给个收尾（完成量已在做题时逐题写回）。 */
    private fun showPracticeSummaryIfAny() {
        val results = StudySession.consumePracticeResults()
        if (results.isEmpty()) return
        val correct = results.count { it }
        val total = results.size
        val rate = (correct * 100) / total
        val moduleLabel = RecipeEngine.label(StudySession.module)
        val kind = if (StudySession.planStepKey != null) "方案步骤" else "自由加练"
        render()
        MaterialAlertDialogBuilder(this)
            .setBackground(AppCompatResources.getDrawable(this, R.drawable.ui_dialog_background))
            .setTitle("$moduleLabel · $kind 小结")
            .setMessage(
                "完成 $total 题，答对 $correct 题（正确率 $rate%）。\n" +
                    "通过线 75%：${if (rate >= 75) "通过" else "未通过，建议再练 3 题"}"
            )
            .setPositiveButton("好") { _, _ -> }
            .setCancelable(true)
            .show()
    }

    // ---------- 训练 ----------

    /**
     * 主攻训练的选题：与方案一致 —— 先做到期错题（最多 3 道），再补新题到预算题量。
     * 同一个练习会话里完成，答错的题会按普通练习重新进复习队列。
     */
    private fun focusPuzzles(
        module: StudyModule,
        skill: CourseSkill,
        count: Int,
        recent: Map<String, Long> = emptyMap(),
        today: Long = LocalDate.now().toEpochDay(),
    ): List<Puzzle> {
        val bank = PuzzleBank.load(this)
        val dueLimit = plan?.reviewCount ?: 3
        val due = ProgressTracker.dueReviewItems(store.loadProgress(), today)
            .filter { it.module == module }
            .mapNotNull { item -> bank.firstOrNull { it.id == item.puzzleId } }
            .distinctBy { it.id }
            .take(dueLimit)
        val needed = (count - due.size).coerceAtLeast(0)
        val picks = if (needed > 0) {
            PuzzleBank.pickForSkill(
                bank, skill, needed, store.loadSkillOverrides(),
                recent = recent, today = today,
            ).puzzles
        } else {
            emptyList()
        }
        return (due + picks.filter { p -> due.none { it.id == p.id } }).take(count)
    }

    /** 自由加练 · 杀法：按等级定连杀难度区间。 */
    private fun startMatePractice() {
        startFallbackMate(10, null)
    }

    private fun startFallbackMate(count: Int, planStepKey: String?) {
        if (!PuzzleBank.isAvailable(this)) {
            toast("题库尚未生成，请稍后再试。")
            return
        }
        val level = store.loadLevel()
        // 按等级定连杀难度区间：1-3 级练 1-3 步杀，4-6 级 2-4 步，7+ 级 3-6 步。
        val (minSteps, maxSteps) = when {
            level <= 3 -> 1 to 3
            level <= 6 -> 2 to 4
            else -> 3 to 6
        }
        val puzzles = PuzzleBank.pickRange(
            this, minSteps, maxSteps, count,
            recent = store.loadRecentPuzzles(),
            today = LocalDate.now().toEpochDay(),
        )
        if (puzzles.isEmpty()) {
            toast("题库暂无 $minSteps-$maxSteps 步杀题目。")
            return
        }
        store.notePuzzlesShown(puzzles.map { it.id }, LocalDate.now().toEpochDay())
        StudySession.start(
            puzzles, StudySession.Mode.PRACTICE, StudyModule.MATE,
            planStepKey = planStepKey,
        )
        startActivity(Intent(this, PuzzleActivity::class.java))
    }

    /** 自由加练 · 残局：按分类抽题，不被方案主攻项接管。 */
    private fun startCategoryPractice(module: StudyModule, category: PuzzleCategory, count: Int) {
        startFallbackCategory(module, category, count, null)
    }

    private fun startFallbackCategory(
        module: StudyModule,
        category: PuzzleCategory,
        count: Int,
        planStepKey: String?,
    ) {
        if (!PuzzleBank.isAvailable(this)) {
            toast("题库尚未生成，请稍后再试。")
            return
        }
        val level = store.loadLevel().let { if (it == 0) 5 else it }
        val puzzles = PuzzleBank.pickCategory(
            this, category, count, level,
            recent = store.loadRecentPuzzles(),
            today = LocalDate.now().toEpochDay(),
        )
        if (puzzles.isEmpty()) {
            toast("题库里${RecipeEngine.label(module)}题材的题目还不够，先做杀法训练。")
            return
        }
        store.notePuzzlesShown(puzzles.map { it.id }, LocalDate.now().toEpochDay())
        StudySession.start(
            puzzles, StudySession.Mode.PRACTICE, module,
            planStepKey = planStepKey,
        )
        startActivity(Intent(this, PuzzleActivity::class.java))
    }

    /** 中局战术：知识点之间用分隔线隔开，另给一个「随机出题」入口。 */
    private fun showTacticPicker() {
        if (!PuzzleBank.isAvailable(this)) {
            toast("题库尚未生成，请稍后再试。")
            return
        }
        val overrides = store.loadSkillOverrides()
        val all = PuzzleBank.load(this)
        val entries = TacticMotifs.ALL.mapNotNull { motif ->
            Curriculum.tacticSkill(motif.id)?.let { skill -> motif to skill }
        }
        if (entries.isEmpty()) {
            toast("中局战术题库还没准备好。")
            return
        }
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        fun label(value: String, sizeSp: Float, color: Int, bold: Boolean = false) =
            TextView(this).apply {
                text = value
                textSize = sizeSp
                setTextColor(ContextCompat.getColor(this@DailyTrainingActivity, color))
                if (bold) typeface = Typeface.DEFAULT_BOLD
            }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6), dp(2), dp(6), dp(6))
        }
        fun divider() {
            content.addView(View(this).apply {
                setBackgroundColor(ContextCompat.getColor(this@DailyTrainingActivity, R.color.ui_line))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(1),
                )
            })
        }
        fun addRow(title: String, subtitle: String, onClick: () -> Unit) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), dp(12), dp(10), dp(12))
                isClickable = true
                isFocusable = true
                val attr = TypedValue()
                if (theme.resolveAttribute(android.R.attr.selectableItemBackground, attr, true)) {
                    foreground = ContextCompat.getDrawable(this@DailyTrainingActivity, attr.resourceId)
                }
            }
            row.addView(label(title, 15f, R.color.ui_ink, bold = true))
            row.addView(label(subtitle, 12f, R.color.ui_muted).apply {
                setPadding(0, dp(3), 0, 0)
            })
            row.setOnClickListener { onClick() }
            content.addView(row)
        }

        val dialog = MaterialAlertDialogBuilder(this)
            .setBackground(AppCompatResources.getDrawable(this, R.drawable.ui_dialog_background))
            .setTitle("中局战术 · 选知识点")
            .setView(ScrollView(this).apply { addView(content) })
            .setNegativeButton("取消", null)
            .create()

        addRow("随机出题（六个知识点混合）", "每次按知识点轮转抽题，练综合判断") {
            dialog.dismiss()
            startRandomTacticPractice()
        }
        entries.forEach { (motif, skill) ->
            divider()
            val count = all.count { SkillTags.matches(skill, it, overrides) }
            val note = if (count < Curriculum.TARGET_PER_SKILL) "题库只有 $count 题" else "$count 题"
            addRow("${motif.label} · $note", motif.goal) {
                dialog.dismiss()
                startTacticPractice(skill)
            }
        }
        dialog.show()
    }

    /** 随机出题：六个知识点轮流抽，避免题量大的主题把随机结果全占了。 */
    private fun startRandomTacticPractice(
        count: Int = Curriculum.TARGET_PER_SKILL,
        planStepKey: String? = null,
    ) {
        val overrides = store.loadSkillOverrides()
        val all = PuzzleBank.load(this)
        val today = LocalDate.now().toEpochDay()
        val recent = store.loadRecentPuzzles()
        val pools = TacticMotifs.ALL.mapNotNull { motif -> Curriculum.tacticSkill(motif.id) }
            .map { skill ->
                all.filter { SkillTags.matches(skill, it, overrides) }.let { pool ->
                    PuzzlePicker.choose(pool, pool.size, recent, today)
                }
            }
            .filter { it.isNotEmpty() }
        val picks = ArrayList<Puzzle>()
        var round = 0
        while (picks.size < count) {
            var added = false
            for (pool in pools) {
                val puzzle = pool.getOrNull(round) ?: continue
                if (picks.none { it.id == puzzle.id }) {
                    picks.add(puzzle)
                    added = true
                    if (picks.size >= count) break
                }
            }
            if (!added) break
            round++
        }
        if (picks.isEmpty()) {
            toast("中局战术题库还没准备好。")
            return
        }
        store.notePuzzlesShown(picks.map { it.id }, today)
        StudySession.start(
            picks, StudySession.Mode.PRACTICE, StudyModule.MIDDLEGAME,
            planStepKey = planStepKey,
        )
        startActivity(Intent(this, PuzzleActivity::class.java))
    }

    /** 技能题库缺口时，主攻/巩固退回同模块随机出题，但仍记在这一步上。 */
    private fun startFallbackTactic(count: Int, planStepKey: String?) {
        startRandomTacticPractice(count, planStepKey)
    }

    /** 自由加练 · 单个战术知识点。 */
    private fun startTacticPractice(
        skill: CourseSkill,
        count: Int = Curriculum.TARGET_PER_SKILL,
    ) {
        val today = LocalDate.now().toEpochDay()
        val puzzles = PuzzleBank.pickForSkill(
            PuzzleBank.load(this),
            skill,
            count,
            store.loadSkillOverrides(),
            recent = store.loadRecentPuzzles(),
            today = today,
        ).puzzles
        if (puzzles.isEmpty()) {
            toast("题库暂无「${skill.name}」的题目，先练杀法打底。")
            return
        }
        store.notePuzzlesShown(puzzles.map { it.id }, today)
        StudySession.start(
            puzzles,
            StudySession.Mode.PRACTICE,
            StudyModule.MIDDLEGAME,
            skillId = skill.id,
        )
        startActivity(Intent(this, PuzzleActivity::class.java))
    }

    /** 实战：方案里是收尾步骤（按剩余盘数记账），自由加练默认 1 盘。 */
    private fun startPlay(taskCount: Int = 1, planStepKey: String? = null) {
        MaterialAlertDialogBuilder(this)
            .setBackground(AppCompatResources.getDrawable(this, R.drawable.ui_dialog_background))
            .setTitle("实战任务")
            .setMessage(
                "本次任务：完成 $taskCount 盘。\n对手只按 AI 强度适配，不让子、不让先。"
            )
            .setPositiveButton("开始对弈") { _, _ -> openGame(planStepKey) }
            .setNegativeButton("跳过任务，直接进入") { _, _ -> openGame(planStepKey) }
            .show()
    }

    private fun openGame(planStepKey: String?) {
        val intent = Intent(this, GameActivity::class.java)
        if (planStepKey != null) intent.putExtra(GameActivity.EXTRA_PLAN_STEP, planStepKey)
        // 实战任务每次重开：不恢复上一盘存档（否则会一直回到那局已结束的棋）。
        intent.putExtra(GameActivity.EXTRA_NEW_GAME, true)
        startActivity(intent)
    }

    private fun startOpeningQuiz(count: Int = 5, planStepKey: String? = null) {
        val questions = OpeningQuestions.pickMany(count.coerceIn(1, 20))
        if (questions.isEmpty()) {
            toast("开局题库为空。")
            return
        }
        quizRunner.run(questions, redo = false, planStepKey = planStepKey)
    }

    private fun showBudgetDialog() {
        val minutes = store.loadBudget()
        val input = android.widget.EditText(this).apply {
            setText(minutes.toString())
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        MaterialAlertDialogBuilder(this)
            .setBackground(AppCompatResources.getDrawable(this, R.drawable.ui_dialog_background))
            .setTitle("每日学习预算（分钟）")
            .setView(input)
            .setPositiveButton("保存") { _, _ ->
                input.text.toString().toIntOrNull()?.let { store.saveBudget(it) }
                render()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun toast(msg: String) {
        android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show()
    }
}
