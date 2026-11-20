package com.zfdang.chess.views

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import androidx.appcompat.content.res.AppCompatResources
import com.zfdang.chess.GameActivity
import com.zfdang.chess.R
import com.zfdang.chess.Settings
import com.zfdang.chess.study.Curriculum
import com.zfdang.chess.study.DailyEvaluator
import com.zfdang.chess.study.DailyRecipe
import com.zfdang.chess.study.LevelCalibrator
import com.zfdang.chess.study.LevelModel
import com.zfdang.chess.study.OpeningQuestion
import com.zfdang.chess.study.OpeningQuestions
import com.zfdang.chess.study.PuzzleBank
import com.zfdang.chess.study.PuzzleCategory
import com.zfdang.chess.study.ProgressTracker
import com.zfdang.chess.study.RecipeEngine
import com.zfdang.chess.study.SkillDomain
import com.zfdang.chess.study.StudyModule
import com.zfdang.chess.study.StudySession
import com.zfdang.chess.study.StudyStore
import com.zfdang.chess.study.WrongItem
import java.time.LocalDate

/**
 * 学习中心：能力测评、每日配方、各模块训练入口。
 */
class StudyHubActivity : AppCompatActivity() {

    private lateinit var store: StudyStore
    private var pendingOpeningQuestion: Boolean = false
    /** 最近一次进入页面时是否发生了等级自动校准（用于训练小结与界面说明）。 */
    private var lastCalibrationNote: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_study_hub)
        store = StudyStore(this)
        findViewById<Button>(R.id.hub_back).setOnClickListener { finish() }
        findViewById<Button>(R.id.hub_assess).setOnClickListener { startAssessment() }
        findViewById<Button>(R.id.hub_self_claim).setOnClickListener { showSelfClaimDialog() }
        findViewById<Button>(R.id.hub_course).setOnClickListener { showCourse() }
        findViewById<Button>(R.id.hub_mate).setOnClickListener { startMatePractice() }
        findViewById<Button>(R.id.hub_review).setOnClickListener { showErrorBook() }
        findViewById<Button>(R.id.hub_midgame).setOnClickListener {
            startCategoryPractice(StudyModule.MIDDLEGAME, PuzzleCategory.MIDDLEGAME, 8)
        }
        findViewById<Button>(R.id.hub_endgame).setOnClickListener {
            startCategoryPractice(StudyModule.ENDGAME, PuzzleCategory.ENDGAME, 6)
        }
        findViewById<Button>(R.id.hub_opening).setOnClickListener { startOpeningQuiz() }
        findViewById<Button>(R.id.hub_play).setOnClickListener {
            startActivity(Intent(this, GameActivity::class.java))
        }
        findViewById<Button>(R.id.hub_budget).setOnClickListener { showBudgetDialog() }
        findViewById<Button>(R.id.hub_level_history).setOnClickListener { showLevelHistory() }
        // 定级不是一次性的：棋力会变，配方也要跟着变，所以随时允许重新测评。
        findViewById<Button>(R.id.hub_reassess).setOnClickListener { confirmReassess() }
    }

    private fun confirmReassess() {
        MaterialAlertDialogBuilder(this)
            .setBackground(AppCompatResources.getDrawable(this, R.drawable.ui_dialog_background))
            .setTitle("重新测评")
            .setMessage("9 道杀法题（一至五步杀）+ 1 道开局常识，约 15 分钟。完成后会用新成绩覆盖当前等级。")
            .setPositiveButton("开始") { _, _ -> startAssessment() }
            .setNegativeButton("取消", null)
            .show()
    }

    override fun onResume() {
        super.onResume()
        // 回到本页时：若测评杀法部分刚完成，先补开局常识题再定级。
        if (pendingOpeningQuestion && StudySession.mode == StudySession.Mode.ASSESSMENT && !StudySession.hasNext()) {
            pendingOpeningQuestion = false
            settleAssessment()
        } else {
            pendingOpeningQuestion = false
        }
        render()
        showPracticeSummaryIfAny()
    }

    /** 一次训练结束后给个收尾：做了多少题、对多少，以及是否触发了自动调档。 */
    private fun showPracticeSummaryIfAny() {
        val results = StudySession.consumePracticeResults()
        if (results.isEmpty()) return
        val correct = results.count { it }
        val total = results.size
        val rate = (correct * 100) / total
        val moduleLabel = RecipeEngine.label(StudySession.module)
        val tail = if (lastCalibrationNote.isNotEmpty()) "\n\n$lastCalibrationNote" else ""
        // 结算回写：把本次实际完成题量记进当日配方，Hub 才能显示 8/8。
        store.addRecipeDone(LocalDate.now().toEpochDay(), StudySession.module, total)
        render()
        MaterialAlertDialogBuilder(this)
            .setBackground(AppCompatResources.getDrawable(this, R.drawable.ui_dialog_background))
            .setTitle("$moduleLabel 本次小结")
            .setMessage("完成 $total 题，答对 $correct 题（正确率 $rate%）。$tail")
            .setPositiveButton("好") { _, _ -> }
            .setCancelable(true)
            .show()
    }

    private fun render() {
        var level = store.loadLevel()
        val levelText = findViewById<TextView>(R.id.hub_level)
        val assessCard = findViewById<LinearLayout>(R.id.hub_assess_card)
        val planCard = findViewById<LinearLayout>(R.id.hub_plan_card)
        val reassess = findViewById<Button>(R.id.hub_reassess)

        if (level == 0) {
            levelText.text = "尚未测评：先花约 15 分钟完成能力测评，或自报等级开始。"
            assessCard.visibility = LinearLayout.VISIBLE
            planCard.visibility = LinearLayout.GONE
            reassess.visibility = LinearLayout.GONE
            findViewById<TextView>(R.id.hub_evaluation).visibility = View.GONE
            return
        }

        // 等级自动校准：只有测评/自报能改等级的话，定完就永远不动，配方也就不会跟着水平走。
        val today = LocalDate.now().toEpochDay()
        var calibrationNote = ""
        lastCalibrationNote = ""
        run {
            var state = store.loadProgress()
            val result = LevelCalibrator.calibrate(state, level, today)
            if (result != null) {
                level = result.newLevel
                state = ProgressTracker.noteLevelChange(state, today, result.delta)
                store.saveProgress(state)
                // 走 recordLevel 才会把这次变化写进「棋力变化记录」时间线
                store.recordLevel(level, today, "自动校准（每日评估）", result.reason)
                calibrationNote = "（${result.reason}）"
                lastCalibrationNote = result.reason
            }
        }

        // 每日棋力评估：用最近一个练习日的正确率对比前几天基准，不用每次重新测评。
        // 评估结论同时决定今天配方的侧重（退步→巩固，进步→加难度）。
        val evaluation = DailyEvaluator.evaluate(store.loadProgress(), today)
        val trend = evaluation.trend
        findViewById<TextView>(R.id.hub_evaluation).apply {
            visibility = View.VISIBLE
            text = "每日棋力评估\n${evaluation.message}"
        }

        reassess.visibility = LinearLayout.VISIBLE

        assessCard.visibility = LinearLayout.GONE
        planCard.visibility = LinearLayout.VISIBLE
        levelText.text = "当前等级：${LevelModel.title(level)}（$level 级）$calibrationNote"

        // 每日配方：当日已生成且输入未变则复用，否则重新计算。
        // 等级刚自动校准过、预算被改过、或每日评估结论变了，都必须重算 ——
        // 否则"棋力变化后训练内容跟着调整"就只是写在界面上的话。
        val budgetMinutes = store.loadBudget()
        val cached = store.loadRecipe(today)?.takeIf {
            store.loadRecipeBudget() == budgetMinutes && calibrationNote.isEmpty() && it.trend == trend
        }
        val todayRecipe = cached ?: run {
            val progress = store.loadProgress()
            RecipeEngine.generate(
                level = level,
                budgetMinutes = budgetMinutes,
                moduleTiers = store.loadTiers(),
                errorRates = StudyModule.values().mapNotNull { m -> progress.errorRate(m)?.let { m to it } }.toMap(),
                dueReviewCount = ProgressTracker.dueReviews(progress, today),
                trend = trend,
            ).also { store.saveRecipe(today, it, budgetMinutes) }
        }
        // 配方不只是文字：各模块题量取自同一份结构化任务表，训练入口与完成度共用。
        findViewById<TextView>(R.id.hub_recipe).text = recipeText(todayRecipe, today)
        orderModuleCards(todayRecipe)

        // 训练数据小结：各模块近期正确率 / 实战胜率 / 当前生效的 AI 难度。
        // 这几项原本都是死代码里算出来没人用的数字，现在摆到界面上，用户才看得出"配方在跟着水平变"。
        val state = store.loadProgress()
        val moduleLines = listOf(StudyModule.MATE, StudyModule.MIDDLEGAME, StudyModule.ENDGAME, StudyModule.OPENING)
            .mapNotNull { m -> state.errorRate(m)?.let { m to (1.0 - it) } }
            .joinToString("　") { (m, acc) -> "${RecipeEngine.label(m)} ${(acc * 100).toInt()}%" }
        val winRate = state.winRateLast10()
        val winLine = if (winRate == null) {
            "实战：暂无记录"
        } else {
            "实战胜率 ${(winRate * 100).toInt()}%（近 ${state.recentGames.size} 盘）"
        }
        val tierLine = try {
            Settings(this).resolveAiTier()?.let { "AI 难度：${it.label}（深度 ${it.depth}）" } ?: "AI 难度：按手动设置"
        } catch (e: Exception) {
            "AI 难度：按手动设置"
        }
        findViewById<TextView>(R.id.hub_stats).text = listOfNotNull(
            moduleLines.takeIf { it.isNotEmpty() }?.let { "近期正确率：$it" },
            winLine,
            tierLine,
        ).joinToString("\n")

        // 错题本：常驻入口。原来只有"今天到期"才显示按钮，当天刚做错的题要等明天，
        // 结果用户找不到任何错题入口。现在只要有错题就能看到，点进去按模块立即重做。
        val reviewItems = ProgressTracker.allReviewItems(state)
        val dueCount = ProgressTracker.dueReviews(state, today)
        findViewById<Button>(R.id.hub_review).apply {
            visibility = View.VISIBLE
            text = if (reviewItems.isEmpty()) {
                "错题本　 →\n暂无错题，做错的题会自动收进来"
            } else {
                val breakdown = reviewItems.groupBy { it.module }
                    .map { (m, list) -> "${RecipeEngine.label(m)} ${list.size}" }
                    .joinToString("　")
                "错题本　 →\n共 ${reviewItems.size} 道（今日到期 $dueCount）：$breakdown"
            }
        }

        // 本级课程入口：直接显示"这一级学什么、题库能练多少"，点击看完整技能表。
        val course = Curriculum.of(level)
        val bank = PuzzleBank.load(this)
        val covered = Curriculum.coveredCount(bank, course)
        findViewById<Button>(R.id.hub_course).text =
            "本级课程　 →\n${course.stage.label}阶段：${course.skills.size} 项技能，题库可练 $covered 题"

        // 题库可用性提示。
        findViewById<TextView>(R.id.hub_bank_hint).text =
            if (PuzzleBank.isAvailable(this)) {
                Curriculum.bankSummary(bank, level)
            } else {
                "题库尚未生成（流水线构建中）"
            }
    }

    /** 下方入口顺序跟随今日配方的模块顺序。 */
    private fun orderModuleCards(recipe: DailyRecipe) {
        val plan = findViewById<LinearLayout>(R.id.hub_plan_card)
        val cards = mapOf(
            StudyModule.MATE to findViewById<View>(R.id.hub_mate),
            StudyModule.ENDGAME to findViewById<View>(R.id.hub_endgame),
            StudyModule.MIDDLEGAME to findViewById<View>(R.id.hub_midgame),
            StudyModule.OPENING to findViewById<View>(R.id.hub_opening),
            StudyModule.PLAY to findViewById<View>(R.id.hub_play),
        )
        val ordered = recipe.tasks.map { it.module }.distinct()
            .plus(enumValues<StudyModule>().toList())
            .distinct()
            .mapNotNull { cards[it] }
        if (ordered.isEmpty()) return
        val review = findViewById<View>(R.id.hub_review)
        val budget = findViewById<View>(R.id.hub_budget)
        (ordered + review + budget).forEach { plan.removeView(it) }
        ordered.forEach { plan.addView(it) }
        // “错题重做”紧跟在杀法之后，其余入口按配方顺序排列，预算按钮固定在最后。
        plan.addView(review, plan.indexOfChild(ordered.first()) + 1)
        plan.addView(budget)
    }

    /** 配方文本：一句话摘要 + 各模块完成度（完成数由训练结束结算回写）。 */
    private fun recipeText(recipe: DailyRecipe, today: Long): String {
        val done = store.loadRecipeDone(today)
        val lines = recipe.tasks.filter { it.items > 0 && it.tier > 0 }.map { task ->
            val finished = (done[task.module] ?: 0).coerceAtMost(task.items)
            val unit = if (task.module == StudyModule.PLAY) "盘" else "题"
            val mark = if (finished >= task.items) "✓" else "·"
            "$mark ${RecipeEngine.label(task.module)} $finished/${task.items}$unit"
        }
        return recipe.summary + if (lines.isEmpty()) "" else "\n" + lines.joinToString("　")
    }

    /** 当日配方里该模块的题量；没有可用配方时退回默认值。 */
    private fun recipeItems(module: StudyModule, fallback: Int): Int {
        val recipe = store.loadRecipe(LocalDate.now().toEpochDay()) ?: return fallback
        return recipe.tasks
            .filter { it.module == module && it.tier > 0 && it.items > 0 }
            .maxOfOrNull { it.items } ?: fallback
    }

    // ---------- 测评 ----------

    private fun startAssessment() {
        if (!PuzzleBank.isAvailable(this)) {
            toast("题库尚未生成，请稍后再试，或先自报等级。")
            return
        }
        // 测评组成：一步杀×1、二步杀×2、三步杀×2、四步杀×2、五步杀×2（开局常识在杀法后补一题）。
        // 必须覆盖到四、五步杀：只考一至三步杀时几乎人人全对，定级普遍虚高。
        val puzzles = PuzzleBank.pick(this, 1, 1) +
            PuzzleBank.pick(this, 2, 2) +
            PuzzleBank.pick(this, 3, 2) +
            PuzzleBank.pick(this, 4, 2) +
            PuzzleBank.pick(this, 5, 2)
        if (puzzles.size < 9) {
            toast("题库题量不足（现有 ${puzzles.size} 题），请稍后再试。")
            return
        }
        StudySession.start(puzzles, StudySession.Mode.ASSESSMENT, StudyModule.MATE)
        pendingOpeningQuestion = true
        startActivity(Intent(this, PuzzleActivity::class.java))
    }

    /**
     * 错题本：列出所有做错过的题（含还没到复习日的），按模块分组，可立即重做。
     * 内容全部来自 ProgressState.reviewQueue 里记的题号，不是估算出来的数字。
     */
    private fun showErrorBook() {
        val state = store.loadProgress()
        val today = LocalDate.now().toEpochDay()
        val items = ProgressTracker.allReviewItems(state)
        val ranking = ProgressTracker.wrongRanking(state)

        val dialog = MaterialAlertDialogBuilder(this)
            .setBackground(AppCompatResources.getDrawable(this, R.drawable.ui_dialog_background))
            .setTitle("错题本")
            .setNegativeButton("关闭", null)
            .create()

        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(4), dp(24), dp(8))
        }
        fun sectionTitle(text: String) {
            content.addView(TextView(this).apply {
                this.text = text
                textSize = 13f
                setTextColor(ContextCompat.getColor(context, R.color.ui_ink))
                setPadding(0, dp(12), 0, dp(2))
            })
        }

        // 一、今日复习队列：什么时候该再练。与下面的长期排行互不影响。
        if (items.isEmpty()) {
            content.addView(TextView(this).apply {
                text = "还没有待复习的错题。做错的题会自动收进来，第二天进入复习。"
                textSize = 15f
                setTextColor(ContextCompat.getColor(context, R.color.ui_muted))
                setPadding(0, dp(8), 0, dp(8))
            })
        } else {
            val dueCount = items.count { it.dueDay <= today }
            content.addView(TextView(this).apply {
                text = "待复习 ${items.size} 道，今日到期 $dueCount 道。\n" +
                    "做错即收录（测评、训练都算）。点下面的模块就能马上重做，不必等到期。"
                textSize = 15f
                setTextColor(ContextCompat.getColor(context, R.color.ui_muted))
                setPadding(0, dp(4), 0, dp(4))
            })
            items.groupBy { it.module }.forEach { (module, list) ->
                val due = list.count { it.dueDay <= today }
                content.addView(Button(this).apply {
                    isAllCaps = false
                    text = "${RecipeEngine.label(module)}　${list.size} 道（今日到期 $due）"
                    setOnClickListener {
                        dialog.dismiss()
                        startModuleRedo(module)
                    }
                })
            }
        }

        // 二、长期易错排行：按累计做错次数排，做对也不删除，专门用来"哪道最该多练"。
        if (ranking.isNotEmpty()) {
            sectionTitle("易错排行（按累计做错次数，长期保存）")
            val puzzleLabels = try {
                PuzzleBank.load(this).associateBy { it.id }
            } catch (e: Exception) {
                emptyMap()
            }
            ranking.take(8).forEachIndexed { index, item ->
                val label = when (item.module) {
                    StudyModule.OPENING ->
                        OpeningQuestions.byId(item.puzzleId)?.question?.take(20) ?: item.puzzleId
                    else -> puzzleLabels[item.puzzleId]?.let { p ->
                        if (p.theme.isNotEmpty()) "${p.theme}（${p.id}）" else p.id
                    } ?: item.puzzleId
                }
                content.addView(TextView(this).apply {
                    text = "${index + 1}. ${RecipeEngine.label(item.module)} · $label · 错 ${item.wrongCount} 次"
                    textSize = 14f
                    setTextColor(ContextCompat.getColor(context, R.color.ui_ink))
                    setPadding(0, dp(3), 0, dp(3))
                })
            }
            ranking.groupBy { it.module }.forEach { (module, list) ->
                val take = list.size.coerceAtMost(10)
                content.addView(Button(this).apply {
                    isAllCaps = false
                    text = "重练${RecipeEngine.label(module)}最易错的 $take 道"
                    setOnClickListener {
                        dialog.dismiss()
                        startWrongRankRedo(module, list)
                    }
                })
            }
        }

        // 排行 + 各模块按钮可能超出屏幕，包一层滚动容器
        val scroll = android.widget.ScrollView(this).apply { addView(content) }
        dialog.setView(scroll)
        dialog.show()
    }

    /** 按"错得最多"重练：只取长期账本，不碰今日复习队列的到期时间。 */
    private fun startWrongRankRedo(module: StudyModule, items: List<WrongItem>) {
        if (module == StudyModule.OPENING) {
            val questions = items.mapNotNull { OpeningQuestions.byIdShuffled(it.puzzleId) }
            if (questions.isEmpty()) {
                toast("这些错题已不在题库中，已跳过。")
                return
            }
            runOpeningQuiz(questions, redo = true)
            return
        }
        if (!PuzzleBank.isAvailable(this)) {
            toast("题库尚未生成，请稍后再试。")
            return
        }
        val byId = PuzzleBank.load(this).associateBy { it.id }
        val puzzles = items.take(20).mapNotNull { byId[it.puzzleId] }
        if (puzzles.isEmpty()) {
            toast("这些错题已不在题库中，已跳过。")
            return
        }
        StudySession.start(puzzles, StudySession.Mode.PRACTICE, module, fromReview = true)
        startActivity(Intent(this, PuzzleActivity::class.java))
    }

    /** 错题本里按模块重做：棋盘题进解题界面，开局常识回到选择题。 */
    private fun startModuleRedo(module: StudyModule) {
        val items = ProgressTracker.allReviewItems(store.loadProgress()).filter { it.module == module }
        if (items.isEmpty()) return

        if (module == StudyModule.OPENING) {
            val questions = items.mapNotNull { OpeningQuestions.byIdShuffled(it.puzzleId) }
            if (questions.isEmpty()) {
                toast("这些错题已不在题库中，已跳过。")
                return
            }
            runOpeningQuiz(questions, redo = true)
            return
        }

        if (!PuzzleBank.isAvailable(this)) {
            toast("题库尚未生成，请稍后再试。")
            return
        }
        val byId = PuzzleBank.load(this).associateBy { it.id }
        val puzzles = items.take(20).mapNotNull { byId[it.puzzleId] }
        if (puzzles.isEmpty()) {
            toast("到期错题已不在题库中，已跳过。")
            return
        }
        StudySession.start(puzzles, StudySession.Mode.PRACTICE, module, fromReview = true)
        startActivity(Intent(this, PuzzleActivity::class.java))
    }

    /** 杀法部分完成后：弹出开局常识题，然后定级。 */
    private fun settleAssessment() {
        val q = OpeningQuestions.pickOne()
        askChoice("最后一题 · 开局常识", q.question, q.options) { index ->
            finishAssessment(q, index)
        }
    }

    /**
     * 题干 + 单选选项的弹窗。
     * AlertController 里 message 与列表互斥：有 mMessage 时不会装载列表视图，
     * setMessage + setItems 的结果就是只剩题干、没有选项，所以这里自己拼视图。
     */
    private fun askChoice(title: String, question: String, options: List<String>, onPick: (Int) -> Unit) {
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(4), dp(24), dp(8))
        }
        content.addView(TextView(this).apply {
            text = question
            textSize = 17f
            setTextColor(ContextCompat.getColor(context, R.color.ui_ink))
        })
        val group = RadioGroup(this).apply {
            orientation = RadioGroup.VERTICAL
            setPadding(0, dp(12), 0, 0)
        }
        content.addView(group)

        val dialog = MaterialAlertDialogBuilder(this)
            .setBackground(AppCompatResources.getDrawable(this, R.drawable.ui_dialog_background))
            .setTitle(title)
            .setView(content)
            .setCancelable(false)
            .create()

        options.forEachIndexed { index, option ->
            val radio = RadioButton(this).apply {
                id = View.generateViewId()
                text = option
                textSize = 16f
                setTextColor(ContextCompat.getColor(context, R.color.ui_ink))
                setPadding(0, dp(10), 0, dp(10))
            }
            radio.setOnClickListener {
                dialog.dismiss()
                onPick(index)
            }
            group.addView(radio)
        }
        dialog.show()
    }

    private fun finishAssessment(q: OpeningQuestion, selectedIndex: Int) {
        val openingCorrect = if (selectedIndex == q.answerIndex) 1 else 0
        val level = StudySession.assessmentLevel(openingCorrect, 1)
        val today = LocalDate.now().toEpochDay()
        // 定级写入棋力时间线（首次测评 previous=0），用户可以在「棋力变化记录」里看到起点。
        var state = store.recordLevel(level, today, "测评", "测评成绩定级")
        // 首测成绩直接作为初始滚动窗口，供配方引擎参考。
        // 带上题号：测评里做错的杀法题也要进错题本，否则这些题永远不再出现。
        StudySession.puzzles.take(StudySession.results.size)
            .zip(StudySession.results) { puzzle, ok -> puzzle.id to ok }
            .forEach { (id, ok) ->
                state = ProgressTracker.recordAnswer(state, StudyModule.MATE, ok, today, id)
            }
        state = ProgressTracker.recordAnswer(state, StudyModule.OPENING, openingCorrect == 1, today, q.id)
        store.saveProgress(state)
        MaterialAlertDialogBuilder(this)
            .setBackground(AppCompatResources.getDrawable(this, R.drawable.ui_dialog_background))
            .setTitle("测评完成")
            .setMessage("答对 ${StudySession.results.count { it } + openingCorrect}/${StudySession.results.size + 1}\n" +
                    "定级：${LevelModel.title(level)}（$level 级）")
            .setPositiveButton("开始学习") { _, _ -> render() }
            .setCancelable(false)
            .show()
    }

    private fun showSelfClaimDialog() {
        val titles = (1..9).map { "${LevelModel.title(it)}（$it 级）" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("自报当前水平")
            .setItems(titles) { _, which ->
                store.recordLevel(which + 1, LocalDate.now().toEpochDay(), "自报", "自报等级")
                toast("已按自报等级开始，做几天题后会自动校准。")
                render()
            }
            .show()
    }

    // ---------- 训练 ----------

    private fun startMatePractice() {
        if (!PuzzleBank.isAvailable(this)) {
            toast("题库尚未生成，请稍后再试。")
            return
        }
        val level = store.loadLevel()
        // 按等级定连杀难度区间：1-3 级练 1-3 步杀，4-6 级 2-4 步，7+ 级 3-6 步。
        // 用区间而非精确步数：题库里单档题量可能很薄（一步杀仅十余道），精确取会很快重复。
        val (minSteps, maxSteps) = when {
            level <= 3 -> 1 to 3
            level <= 6 -> 2 to 4
            else -> 3 to 6
        }
        // 题量取自今日配方（预算改了配方重算，这里自然同步变少）。
        val count = recipeItems(StudyModule.MATE, 10)
        val puzzles = PuzzleBank.pickRange(this, minSteps, maxSteps, count)
        if (puzzles.isEmpty()) {
            toast("题库暂无 $minSteps-$maxSteps 步杀题目。")
            return
        }
        StudySession.start(puzzles, StudySession.Mode.PRACTICE, StudyModule.MATE)
        startActivity(Intent(this, PuzzleActivity::class.java))
    }

    /**
     * 多子力 / 少子力杀法训练：题库仍是同一套引擎验证过的杀法题，
     * 只是按子力数筛选（见 PuzzleBank.pickCategory）—— 名称如实反映内容，不再叫"中局/残局"。
     */
    private fun startCategoryPractice(module: StudyModule, category: PuzzleCategory, fallbackCount: Int) {
        if (!PuzzleBank.isAvailable(this)) {
            toast("题库尚未生成，请稍后再试。")
            return
        }
        val level = store.loadLevel().let { if (it == 0) 5 else it }
        val count = recipeItems(module, fallbackCount)
        val puzzles = PuzzleBank.pickCategory(this, category, count, level)
        if (puzzles.isEmpty()) {
            toast("题库里${RecipeEngine.label(module)}题材的题目还不够，先做杀法训练。")
            return
        }
        StudySession.start(puzzles, StudySession.Mode.PRACTICE, module)
        startActivity(Intent(this, PuzzleActivity::class.java))
    }

    /**
     * 开局常识：选择题串答（无棋盘）。
     * 内容只放确定度高的布局原则与常见套路，错了不如不教，所以没上"谱招跟走"。
     */
    private fun startOpeningQuiz() {
        val count = recipeItems(StudyModule.OPENING, 5).coerceIn(1, 20)
        val questions = OpeningQuestions.pickMany(count)
        if (questions.isEmpty()) {
            toast("开局题库为空。")
            return
        }
        runOpeningQuiz(questions, redo = false)
    }

    /**
     * 逐题作答，每题单独记结果与题号 —— 只有这样才能知道"第几题错了"，
     * 错题本才能把这一道原题重新拿出来。原来整组只记一个布尔，错题直接丢失。
     *
     * @param redo true = 错题本重做，按 settleReview 消账（做对毕业，做错推到下一段间隔）
     */
    private fun runOpeningQuiz(questions: List<OpeningQuestion>, redo: Boolean) {
        val answers = mutableListOf<Pair<String, Boolean>>()
        var i = 0

        fun finish() {
            val today = LocalDate.now().toEpochDay()
            var state = store.loadProgress()
            if (redo) {
                state = ProgressTracker.settleReview(state, today, answers)
            } else {
                for ((id, ok) in answers) {
                    state = ProgressTracker.recordAnswer(state, StudyModule.OPENING, ok, today, id)
                }
                // 结算回写：本组开局题计入当日配方完成度。
                store.addRecipeDone(today, StudyModule.OPENING, questions.size)
            }
            store.saveProgress(state)

            val correct = answers.count { it.second }
            MaterialAlertDialogBuilder(this)
                .setBackground(AppCompatResources.getDrawable(this, R.drawable.ui_dialog_background))
                .setTitle(if (redo) "错题重做完成" else "开局常识完成")
                .setMessage(
                    "答对 $correct/${questions.size}\n" +
                        when {
                            correct == questions.size -> "全部答对。"
                            redo -> "做错的题留在错题本里，过 1/3/7 天再考。"
                            else -> "答错的题已收进错题本，可在学习中心「错题本」里重做。"
                        }
                )
                .setPositiveButton("好") { _, _ -> render() }
                .setCancelable(false)
                .show()
        }

        fun askNext() {
            if (i >= questions.size) {
                finish()
                return
            }
            val q = questions[i]
            askChoice(
                if (redo) "错题重做 ${i + 1}/${questions.size}" else "开局常识 ${i + 1}/${questions.size}",
                q.question,
                q.options,
            ) { which ->
                val ok = which == q.answerIndex
                answers.add(q.id to ok)
                MaterialAlertDialogBuilder(this)
                    .setBackground(AppCompatResources.getDrawable(this, R.drawable.ui_dialog_background))
                    .setTitle(if (ok) "答对了" else "答错了：正解是 ${q.options[q.answerIndex]}")
                    .setMessage(q.explain)
                    .setPositiveButton("继续") { _, _ ->
                        i++
                        askNext()
                    }
                    .setCancelable(false)
                    .show()
            }
        }
        askNext()
    }

    /**
     * 本级课程：只读展示"这一级该学什么"，并标出题库能练多少题。
     *
     * P1 不设晋级门槛：课程表先把方向说清楚，训练入口与配方暂不变；
     * 题库没有的领域明确写"内容建设中"，不拿杀法题硬凑。
     */
    private fun showCourse() {
        val level = store.loadLevel().coerceAtLeast(LevelModel.MIN_LEVEL)
        val course = Curriculum.of(level)
        val bank = PuzzleBank.load(this)
        val inventory = Curriculum.inventory(bank, course)

        val body = StringBuilder()
        body.append("【${course.level} 级 · ${course.stage.label}】${LevelModel.title(course.level)}\n")
        body.append(course.focus).append("\n\n")
        body.append("本阶段怎么学\n").append(course.stage.method).append("\n\n")
        body.append("本级技能\n")
        inventory.skills.forEach { item ->
            val skill = item.skill
            val status = when {
                skill.domain == SkillDomain.OPENING -> "开局常识 ${item.available} 道"
                skill.bank != null && item.available > 0 -> "题库可练 ${item.available} 题"
                skill.bank != null -> "题库暂无对应题目"
                else -> "内容建设中"
            }
            body.append("· ${skill.domain.label} · ${skill.name}　[$status]\n")
            body.append("　${skill.goal}\n")
        }
        body.append("\n题库题按连杀步数与子力数自动归类，同一题可能计入多个技能；\n")
        body.append("“内容建设中”的技能会在后续版本补充对应题库。")

        val density = resources.displayMetrics.density
        val padding = (20 * density).toInt()
        val text = TextView(this).apply {
            this.text = body.toString()
            textSize = 14f
            setTextColor(ContextCompat.getColor(context, R.color.ui_ink))
            setLineSpacing(0f, 1.25f)
            setPadding(padding, (8 * density).toInt(), padding, (8 * density).toInt())
            setTextIsSelectable(true)
        }
        MaterialAlertDialogBuilder(this)
            .setBackground(AppCompatResources.getDrawable(this, R.drawable.ui_dialog_background))
            .setTitle("本级课程")
            .setView(android.widget.ScrollView(this).apply { addView(text) })
            .setPositiveButton("知道了", null)
            .show()
    }

    /**
     * 棋力变化记录：按时间从近到远列出每次等级变化。
     * 回答"从什么时候开始棋力是多少，到什么时候变成了多少"。
     */
    private fun showLevelHistory() {
        val state = store.loadProgress()
        val history = state.levelHistory
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(4), dp(24), dp(8))
        }
        val current = store.loadLevel()
        content.addView(TextView(this).apply {
            text = if (current > 0) {
                "当前：${LevelModel.title(current)}（$current 级）"
            } else {
                "当前尚未定级"
            }
            textSize = 16f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.ui_ink))
        })
        if (history.isEmpty()) {
            content.addView(TextView(this).apply {
                text = "还没有等级变化记录。完成测评或训练几天后，棋力变化会自动记录在这里。"
                textSize = 14f
                setTextColor(ContextCompat.getColor(context, R.color.ui_muted))
                setPadding(0, dp(10), 0, 0)
            })
        } else {
            history.sortedByDescending { it.day }.forEach { change ->
                val from = if (change.previous > 0) {
                    "${LevelModel.title(change.previous)}（${change.previous} 级）"
                } else {
                    "未定级"
                }
                val to = "${LevelModel.title(change.level)}（${change.level} 级）"
                val date = LocalDate.ofEpochDay(change.day).toString()
                content.addView(TextView(this).apply {
                    text = "$date　$from → $to\n来源：${change.source.ifEmpty { "未知" }}" +
                        if (change.note.isEmpty()) "" else "（${change.note}）"
                    textSize = 14f
                    setTextColor(ContextCompat.getColor(context, R.color.ui_ink))
                    setPadding(0, dp(10), 0, 0)
                })
            }
        }
        MaterialAlertDialogBuilder(this)
            .setBackground(AppCompatResources.getDrawable(this, R.drawable.ui_dialog_background))
            .setTitle("棋力变化记录")
            .setView(android.widget.ScrollView(this).apply { addView(content) })
            .setPositiveButton("关闭", null)
            .show()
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
