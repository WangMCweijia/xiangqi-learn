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
import com.zfdang.chess.study.DailyRecipe
import com.zfdang.chess.study.LevelModel
import com.zfdang.chess.study.OpeningQuestions
import com.zfdang.chess.study.PlanAction
import com.zfdang.chess.study.ProgressTracker
import com.zfdang.chess.study.Puzzle
import com.zfdang.chess.study.PuzzleBank
import com.zfdang.chess.study.PuzzleCategory
import com.zfdang.chess.study.RecipeEngine
import com.zfdang.chess.study.SkillDiagnosis
import com.zfdang.chess.study.SkillDiagnosisEngine
import com.zfdang.chess.study.SkillDomain
import com.zfdang.chess.study.SkillTags
import com.zfdang.chess.study.StrengthProfile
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

    companion object {
        /** 学习中心「按方案开练」：进页面后直接开始主攻模块，不用再手动找入口。 */
        const val EXTRA_START_FOCUS = "start_focus"
    }

    private lateinit var store: StudyStore
    private val quizRunner by lazy { OpeningQuizRunner(this, store) { render() } }

    /** 从方案卡直达时只自动开练一次，练完返回不再重复弹训练。 */
    private var autoStarted = false

    /** 当前诊断出的学习方案：各训练入口按它决定"先练哪个知识点、练几题"。 */
    private var plan: StudyPlan? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_daily_training)
        store = StudyStore(this)

        findViewById<Button>(R.id.daily_back).setOnClickListener { finish() }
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
            findViewById<TextView>(R.id.daily_evaluation).visibility = View.GONE
            listOf(R.id.daily_mate, R.id.daily_endgame, R.id.daily_midgame, R.id.daily_opening, R.id.daily_play)
                .forEach { findViewById<Button>(it).isEnabled = false }
            return
        }
        levelText.text = "当前等级：${LevelModel.title(level)}（$level 级）　预算 ${store.loadBudget()} 分钟"

        val today = LocalDate.now().toEpochDay()
        val progress = store.loadProgress()
        val evaluation = DailyEvaluator.evaluate(progress, today)
        val budgetMinutes = store.loadBudget()
        val bank = PuzzleBank.load(this)
        val overrides = store.loadSkillOverrides()
        val dueCount = ProgressTracker.dueReviews(progress, today)
        val prePlan = SkillDiagnosisEngine.diagnose(
            state = progress,
            level = level,
            today = today,
            all = bank,
            overrides = overrides,
            openingCount = OpeningQuestions.count(),
            plannedItems = emptyMap(),
            doneItems = store.loadRecipeDone(today),
            budgetMinutes = budgetMinutes,
            dueReviewCount = dueCount,
        )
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
            doneItems = store.loadRecipeDone(today),
            budgetMinutes = budgetMinutes,
            dueReviewCount = dueCount,
        )
        plan = fullPlan

        // 今日评估与下一步方案合并成一张卡：任务列表说"做什么、做到哪"，方案流程说"按什么顺序"，
        // 通过结果只报正确率，不再另报一套题量。
        findViewById<TextView>(R.id.daily_evaluation).visibility = View.GONE
        findViewById<TextView>(R.id.daily_recipe).text = todayText(todayRecipe, fullPlan, today)
        orderModuleCards(todayRecipe)
        applyModuleLocks(level, todayRecipe)

        // 四维之外再给一行实战对手说明：难度只来自 AI 强度，不让子、不让先。
        val winRate = progress.winRateLast10()
        val winLine = if (winRate == null) "实战：暂无记录" else "实战胜率 ${(winRate * 100).toInt()}%（近 ${progress.recentGames.size} 盘）"
        findViewById<TextView>(R.id.daily_stats).text = winLine
        findViewById<TextView>(R.id.daily_ai).text = aiOpponentText()

        // 从学习中心的方案卡进来：渲染完直接开练主攻模块，练的内容与方案一致。
        maybeAutoStartFocus()
    }

    /** 「按方案开练」：只触发一次，从方案里下一个没完成的步骤开始。 */
    private fun maybeAutoStartFocus() {
        if (autoStarted || !intent.getBooleanExtra(EXTRA_START_FOCUS, false)) return
        autoStarted = true
        intent.removeExtra(EXTRA_START_FOCUS)
        val current = plan ?: return
        val today = LocalDate.now().toEpochDay()
        val action = SkillDiagnosisEngine.nextAction(
            current,
            store.loadProgress(),
            today,
            store.loadRecipeDone(today),
        )
        window.decorView.post {
            when {
                action != null -> startPlanAction(action)
                current.focus == null -> toast("本级技能已达标，可参加晋级测试。")
                else -> toast("今日方案已完成，可以自由加练。")
            }
        }
    }

    /** 执行方案的下一步：主攻 / 巩固按技能练，收尾进实战。 */
    private fun startPlanAction(action: PlanAction) {
        val diagnosis = action.diagnosis
        if (diagnosis == null) {
            startPlay(action.count)
            return
        }
        if (diagnosis.skill.domain == SkillDomain.OPENING) {
            startOpeningQuiz(action.count)
            return
        }
        startSkillPractice(diagnosis, action.count)
    }

    /** 按知识点练一组：主攻沿用"先到期错题再补新题"，巩固直接按技能抽题。 */
    private fun startSkillPractice(diagnosis: SkillDiagnosis, count: Int) {
        if (!PuzzleBank.isAvailable(this)) {
            toast("题库尚未生成，请稍后再试。")
            return
        }
        val skill = diagnosis.skill
        val puzzles = if (plan?.focus?.skill?.id == skill.id) {
            focusPuzzles(diagnosis.module, skill, count)
        } else {
            PuzzleBank.pickForSkill(
                PuzzleBank.load(this),
                skill,
                count,
                store.loadSkillOverrides(),
            ).puzzles
        }
        if (puzzles.isEmpty()) {
            // 技能题库缺口时退回到同模块的常规训练，避免点了按钮却停在每日训练页。
            toast("「${skill.name}」题库不足，先按模块练。")
            when (diagnosis.module) {
                StudyModule.MATE -> startMatePractice()
                StudyModule.ENDGAME ->
                    startCategoryPractice(StudyModule.ENDGAME, PuzzleCategory.ENDGAME, count)
                StudyModule.MIDDLEGAME -> startRandomTacticPractice(count)
                StudyModule.OPENING -> startOpeningQuiz(count)
                StudyModule.PLAY -> startPlay()
            }
            return
        }
        StudySession.start(
            puzzles,
            StudySession.Mode.PRACTICE,
            diagnosis.module,
            skillId = skill.id,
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
     * 模块解锁与今日完成度：状态直接写在每张卡片上，
     * 不用回顶部配方里找勾——完成的写「已完成 · 可加练」，没完成的写「已完成 x/y 题」。
     */
    private fun applyModuleLocks(level: Int, recipe: DailyRecipe? = null) {
        val buttons = mapOf(
            StudyModule.MATE to R.id.daily_mate,
            StudyModule.ENDGAME to R.id.daily_endgame,
            StudyModule.MIDDLEGAME to R.id.daily_midgame,
            StudyModule.OPENING to R.id.daily_opening,
            StudyModule.PLAY to R.id.daily_play,
        )
        val labels = mapOf(
            StudyModule.MATE to "杀法训练　 →\n摆棋盘，找正解着法完成连杀",
            StudyModule.MIDDLEGAME to "中局战术　 →\n牵制 / 闪击 / 兑子 / 先弃后取 / 顿挫 / 腾挪",
            StudyModule.ENDGAME to "实用残局　 →\n子力精简，练收宫与精确计算（和杀法分开入口）",
            StudyModule.OPENING to "开局常识　 →\n布局原则与常见套路，避免开局吃亏",
            StudyModule.PLAY to "实战对弈　 →\n人机对局，按水平适配难度",
        )
        val done = store.loadRecipeDone(LocalDate.now().toEpochDay())
        for ((module, id) in buttons) {
            val unlock = Curriculum.unlock(module, level)
            val status = when {
                !unlock.unlocked -> "\n未解锁：${unlock.reason}"
                else -> {
                    val task = recipe?.tasks?.firstOrNull {
                        it.module == module && it.tier > 0 && it.items > 0
                    }
                    if (task == null) {
                        "\n今日未安排 · 可加练"
                    } else {
                        val finished = (done[module] ?: 0).coerceAtMost(task.items)
                        if (finished >= task.items) {
                            "\n已完成 · 可加练"
                        } else {
                            val unit = if (module == StudyModule.PLAY) "盘" else "题"
                            "\n已完成 $finished/${task.items}$unit"
                        }
                    }
                }
            }
            findViewById<Button>(id).apply {
                isEnabled = unlock.unlocked
                alpha = if (unlock.unlocked) 1f else 0.5f
                text = labels.getValue(module) + status
            }
        }
    }

    /** 入口顺序跟随今日配方的模块顺序。 */
    private fun orderModuleCards(recipe: DailyRecipe) {
        val plan = findViewById<View>(R.id.daily_back).parent as LinearLayout
        val cards = mapOf(
            StudyModule.MATE to findViewById<View>(R.id.daily_mate),
            StudyModule.ENDGAME to findViewById<View>(R.id.daily_endgame),
            StudyModule.MIDDLEGAME to findViewById<View>(R.id.daily_midgame),
            StudyModule.OPENING to findViewById<View>(R.id.daily_opening),
            StudyModule.PLAY to findViewById<View>(R.id.daily_play),
        )
        val ordered = recipe.tasks.map { it.module }.distinct()
            .plus(enumValues<StudyModule>().toList())
            .distinct()
            .mapNotNull { cards[it] }
        if (ordered.isEmpty()) return
        ordered.forEach { plan.removeView(it) }
        // 训练入口按配方顺序排在四维数据之前。
        val stats = findViewById<View>(R.id.daily_stats)
        var index = plan.indexOfChild(stats)
        if (index < 0) index = plan.childCount
        ordered.forEach { plan.addView(it, index++) }
    }

    /**
     * 今日训练卡：评估结论 + 各模块进度 + 方案流程 + 通过结果 + 诊断依据。
     * 这是全页唯一一处"今天做什么"的说明，模块卡片只负责进入训练。
     */
    private fun todayText(recipe: DailyRecipe, plan: StudyPlan, today: Long): String {
        val done = store.loadRecipeDone(today)
        val rows = recipe.tasks.filter { it.items > 0 && it.tier > 0 }.map { task ->
            val finished = (done[task.module] ?: 0).coerceAtMost(task.items)
            val unit = if (task.module == StudyModule.PLAY) "盘" else "题"
            val mark = if (finished >= task.items) "✓" else "·"
            // 主攻技能名由下面的方案行统一说，这里只留其它原因（难度/题量调整）。
            val note = if (task.reason.startsWith("主攻")) task.reason.substringAfter("；", "") else task.reason
            "$mark ${RecipeEngine.label(task.module)} $finished/${task.items}$unit" +
                if (note.isEmpty()) "" else "（$note）"
        }
        val passText = SkillDiagnosisEngine.todayPassText(plan)
        return buildString {
            append(recipe.summary)
            if (rows.isNotEmpty()) {
                append("\n")
                append(rows.joinToString("\n"))
            }
            append("\n方案：")
            append(plan.flow)
            if (passText.isNotEmpty()) {
                append("\n")
                append(passText)
            }
            if (plan.gameNote.isNotEmpty()) {
                append("\n")
                append(plan.gameNote)
            }
        }
    }

    /** 当日配方里该模块的题量；没有可用配方时退回默认值。 */
    private fun recipeItems(module: StudyModule, fallback: Int): Int {
        val recipe = store.loadRecipe(LocalDate.now().toEpochDay()) ?: return fallback
        return recipe.tasks
            .filter { it.module == module && it.tier > 0 && it.items > 0 }
            .maxOfOrNull { it.items } ?: fallback
    }

    /** 一次训练结束后给个收尾（完成量已在做题时逐题写回）。 */
    private fun showPracticeSummaryIfAny() {
        val results = StudySession.consumePracticeResults()
        if (results.isEmpty()) return
        val correct = results.count { it }
        val total = results.size
        val rate = (correct * 100) / total
        val moduleLabel = RecipeEngine.label(StudySession.module)
        render()
        MaterialAlertDialogBuilder(this)
            .setBackground(AppCompatResources.getDrawable(this, R.drawable.ui_dialog_background))
            .setTitle("$moduleLabel 本次小结")
            .setMessage(
                "完成 $total 题，答对 $correct 题（正确率 $rate%）。\n" +
                    "通过线 75%：${if (rate >= 75) "通过" else "未通过，建议再练 3 题"}"
            )
            .setPositiveButton("好") { _, _ -> }
            .setCancelable(true)
            .show()
    }

    // ---------- 训练 ----------

    /** 当前方案的主攻技能（只在该技能所属模块里生效）。 */
    private fun focusFor(module: StudyModule): CourseSkill? =
        plan?.focus?.takeIf { it.module == module }?.skill

    /** 主攻题量：与今日配方/方案卡同一个数（方案 target），没有方案时退回配方题量。 */
    private fun focusCount(module: StudyModule, fallback: Int): Int =
        if (focusFor(module) != null) plan?.target ?: fallback else recipeItems(module, fallback)

    /**
     * 主攻训练的选题：与方案一致 —— 先做到期错题（最多 3 道），再补新题到预算题量。
     * 同一个练习会话里完成，答错的题会按普通练习重新进复习队列。
     */
    private fun focusPuzzles(module: StudyModule, skill: CourseSkill, count: Int): List<Puzzle> {
        val bank = PuzzleBank.load(this)
        val today = LocalDate.now().toEpochDay()
        val dueLimit = plan?.reviewCount ?: 3
        val due = ProgressTracker.dueReviewItems(store.loadProgress(), today)
            .filter { it.module == module }
            .mapNotNull { item -> bank.firstOrNull { it.id == item.puzzleId } }
            .distinctBy { it.id }
            .take(dueLimit)
        val needed = (count - due.size).coerceAtLeast(0)
        val picks = if (needed > 0) {
            PuzzleBank.pickForSkill(bank, skill, needed, store.loadSkillOverrides()).puzzles
        } else {
            emptyList()
        }
        return (due + picks.filter { p -> due.none { it.id == p.id } }).take(count)
    }

    private fun startMatePractice() {
        if (!PuzzleBank.isAvailable(this)) {
            toast("题库尚未生成，请稍后再试。")
            return
        }
        val level = store.loadLevel()
        val focus = focusFor(StudyModule.MATE)
        val count = focusCount(StudyModule.MATE, 10)
        if (focus != null) {
            val puzzles = focusPuzzles(StudyModule.MATE, focus, count)
            if (puzzles.isNotEmpty()) {
                StudySession.start(
                    puzzles, StudySession.Mode.PRACTICE, StudyModule.MATE,
                    skillId = focus.id,
                )
                startActivity(Intent(this, PuzzleActivity::class.java))
                return
            }
        }
        // 按等级定连杀难度区间：1-3 级练 1-3 步杀，4-6 级 2-4 步，7+ 级 3-6 步。
        val (minSteps, maxSteps) = when {
            level <= 3 -> 1 to 3
            level <= 6 -> 2 to 4
            else -> 3 to 6
        }
        val puzzles = PuzzleBank.pickRange(this, minSteps, maxSteps, count)
        if (puzzles.isEmpty()) {
            toast("题库暂无 $minSteps-$maxSteps 步杀题目。")
            return
        }
        StudySession.start(puzzles, StudySession.Mode.PRACTICE, StudyModule.MATE)
        startActivity(Intent(this, PuzzleActivity::class.java))
    }

    private fun startCategoryPractice(module: StudyModule, category: PuzzleCategory, fallbackCount: Int) {
        if (!PuzzleBank.isAvailable(this)) {
            toast("题库尚未生成，请稍后再试。")
            return
        }
        val level = store.loadLevel().let { if (it == 0) 5 else it }
        val focus = focusFor(module)
        val count = focusCount(module, fallbackCount)
        if (focus != null) {
            val focusList = focusPuzzles(module, focus, count)
            if (focusList.isNotEmpty()) {
                StudySession.start(
                    focusList, StudySession.Mode.PRACTICE, module,
                    skillId = focus.id,
                )
                startActivity(Intent(this, PuzzleActivity::class.java))
                return
            }
        }
        val puzzles = PuzzleBank.pickCategory(this, category, count, level)
        if (puzzles.isEmpty()) {
            toast("题库里${RecipeEngine.label(module)}题材的题目还不够，先做杀法训练。")
            return
        }
        StudySession.start(puzzles, StudySession.Mode.PRACTICE, module)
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

        // 诊断主攻是战术知识点时，置顶一个"按方案练"入口。
        focusFor(StudyModule.MIDDLEGAME)?.let { skill ->
            val count = plan?.target ?: Curriculum.TARGET_PER_SKILL
            addRow(
                "主攻 · ${skill.name} · $count 题",
                "按下一步方案优先进这个知识点",
            ) {
                dialog.dismiss()
                startTacticPractice(skill, count)
            }
            divider()
        }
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
    private fun startRandomTacticPractice(countOverride: Int? = null) {
        val count = countOverride ?: recipeItems(StudyModule.MIDDLEGAME, Curriculum.TARGET_PER_SKILL)
        val overrides = store.loadSkillOverrides()
        val all = PuzzleBank.load(this)
        val pools = TacticMotifs.ALL.mapNotNull { motif -> Curriculum.tacticSkill(motif.id) }
            .map { skill -> all.filter { SkillTags.matches(skill, it, overrides) }.shuffled() }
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
        StudySession.start(picks, StudySession.Mode.PRACTICE, StudyModule.MIDDLEGAME)
        startActivity(Intent(this, PuzzleActivity::class.java))
    }

    private fun startTacticPractice(skill: CourseSkill, countOverride: Int? = null) {
        val count = countOverride ?: recipeItems(StudyModule.MIDDLEGAME, Curriculum.TARGET_PER_SKILL)
        val puzzles = if (focusFor(StudyModule.MIDDLEGAME)?.id == skill.id) {
            focusPuzzles(StudyModule.MIDDLEGAME, skill, count)
        } else {
            PuzzleBank.pickForSkill(
                PuzzleBank.load(this),
                skill,
                count,
                store.loadSkillOverrides(),
            ).puzzles
        }
        if (puzzles.isEmpty()) {
            toast("题库暂无「${skill.name}」的题目，先练杀法打底。")
            return
        }
        StudySession.start(
            puzzles,
            StudySession.Mode.PRACTICE,
            StudyModule.MIDDLEGAME,
            skillId = skill.id,
        )
        startActivity(Intent(this, PuzzleActivity::class.java))
    }

    /** 实战默认带任务：完成几盘、留意主攻知识点；不领任务也可以直接下。 */
    private fun startPlay(taskCount: Int? = null) {
        val target = taskCount ?: recipeItems(StudyModule.PLAY, 1)
        val focusName = plan?.focus?.skill?.name ?: StrengthProfile.weakest(store.loadProgress())
            ?.let { RecipeEngine.label(it) }
        val task = "本次任务：完成 $target 盘" +
            (focusName?.let { "，留意「$it」在实战里能不能用出来" } ?: "") +
            "。\n对手只按 AI 强度适配，不让子、不让先。"
        MaterialAlertDialogBuilder(this)
            .setBackground(AppCompatResources.getDrawable(this, R.drawable.ui_dialog_background))
            .setTitle("实战任务")
            .setMessage(task)
            .setPositiveButton("开始对弈") { _, _ -> openGame() }
            .setNegativeButton("跳过任务，直接进入") { _, _ -> openGame() }
            .show()
    }

    private fun openGame() {
        startActivity(Intent(this, GameActivity::class.java))
    }

    private fun startOpeningQuiz(countOverride: Int? = null) {
        val focusOpening = focusFor(StudyModule.OPENING) != null
        val count = countOverride
            ?: (if (focusOpening) plan?.target else null)
            ?: recipeItems(StudyModule.OPENING, 5)
        val questions = OpeningQuestions.pickMany(count.coerceIn(1, 20))
        if (questions.isEmpty()) {
            toast("开局题库为空。")
            return
        }
        quizRunner.run(questions, redo = false)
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
