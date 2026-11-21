package com.zfdang.chess.views

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import androidx.appcompat.content.res.AppCompatResources
import com.zfdang.chess.R
import com.zfdang.chess.study.Curriculum
import com.zfdang.chess.study.CourseProgress
import com.zfdang.chess.study.CurriculumMigration
import com.zfdang.chess.study.DailyEvaluator
import com.zfdang.chess.study.DailyRecipe
import com.zfdang.chess.study.LevelModel
import com.zfdang.chess.study.LevelReview
import com.zfdang.chess.study.LevelReviewEngine
import com.zfdang.chess.study.OpeningQuestion
import com.zfdang.chess.study.OpeningQuestions
import com.zfdang.chess.study.PuzzleBank
import com.zfdang.chess.study.ProgressTracker
import com.zfdang.chess.study.RecipeEngine
import com.zfdang.chess.study.SkillAttribution
import com.zfdang.chess.study.SkillDiagnosisEngine
import com.zfdang.chess.study.StrengthProfile
import com.zfdang.chess.study.StudyModule
import com.zfdang.chess.study.StudySession
import com.zfdang.chess.study.StudyStore
import com.zfdang.chess.study.WrongItem
import java.time.LocalDate

/**
 * 学习中心：只保留三个入口。
 * - 本级课程（长期任务）
 * - 每日训练（今日配方 + 杀法/中局战术/实用残局/开局/实战）
 * - 错题本（复练）
 */
class StudyHubActivity : AppCompatActivity() {

    private lateinit var store: StudyStore
    private var pendingOpeningQuestion: Boolean = false
    private val quizRunner by lazy { OpeningQuizRunner(this, store) { render() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_study_hub)
        store = StudyStore(this)
        findViewById<Button>(R.id.hub_back).setOnClickListener { finish() }
        findViewById<Button>(R.id.hub_assess).setOnClickListener { startAssessment() }
        findViewById<Button>(R.id.hub_self_claim).setOnClickListener { showSelfClaimDialog() }
        findViewById<Button>(R.id.hub_course).setOnClickListener {
            startActivity(Intent(this, CourseActivity::class.java))
        }
        findViewById<Button>(R.id.hub_daily).setOnClickListener {
            startActivity(Intent(this, DailyTrainingActivity::class.java))
        }
        findViewById<Button>(R.id.hub_review).setOnClickListener { showErrorBook() }
        findViewById<Button>(R.id.hub_level_history).setOnClickListener { showLevelHistory() }
        // 方案卡上的"按方案开练"不是只跳每日训练页，而是直接把主攻模块练起来。
        findViewById<Button>(R.id.hub_plan_start).setOnClickListener {
            startActivity(
                Intent(this, DailyTrainingActivity::class.java)
                    .putExtra(DailyTrainingActivity.EXTRA_START_FOCUS, true)
            )
        }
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
        // 每次回到学习中心都按最近表现复核一次等级（同一天只调一次）。
        val review = reviewLevelIfNeeded()
        render()
        val summaryShown = showPracticeSummaryIfAny()
        if (review != null) {
            if (summaryShown) {
                toast("等级已复核：${LevelModel.title(review.level)}（${review.level} 级）")
            } else {
                showLevelReview(review)
            }
        }
    }

    /**
     * 等级复核：测评只是起点。
     *
     * 最近三天练习量够、正确率明显偏低时自动降一档，并写进棋力变化记录；
     * 同一天只复核一次，刚定级当天不调，避免和测评结果自相矛盾。
     */
    private fun reviewLevelIfNeeded(): LevelReview? {
        val today = LocalDate.now().toEpochDay()
        if (store.loadLevelReviewDay() == today) return null
        val review = LevelReviewEngine.review(store.loadLevel(), store.loadProgress(), today) ?: return null
        store.saveLevelReviewDay(today)
        store.recordLevel(review.level, today, "练习复核", review.note)
        return review
    }

    private fun showLevelReview(review: LevelReview) {
        MaterialAlertDialogBuilder(this)
            .setBackground(AppCompatResources.getDrawable(this, R.drawable.ui_dialog_background))
            .setTitle("等级已复核")
            .setMessage(
                "等级：${LevelModel.title(review.previous)} → ${LevelModel.title(review.level)}\n" +
                    "${review.note}。\n\n" +
                    "等级只是出题难度的标尺：练不动就先把难度降下来，把基本功练稳，之后再考上去。"
            )
            .setPositiveButton("好") { _, _ -> }
            .setCancelable(true)
            .show()
    }

    /** 课程页的技能训练结束后回到这里也给个收尾（完成量已在做题时逐题写回）。 */
    private fun showPracticeSummaryIfAny(): Boolean {
        val results = StudySession.consumePracticeResults()
        if (results.isEmpty()) return false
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
        return true
    }

    private fun render() {
        // 老版本用户先做一次课程版本迁移：只补"已通过等级"，不动错题与棋力记录。
        CurriculumMigration.ensure(store)
        val level = store.loadLevel()
        val levelText = findViewById<TextView>(R.id.hub_level)
        val assessCard = findViewById<LinearLayout>(R.id.hub_assess_card)
        val dailyCard = findViewById<LinearLayout>(R.id.hub_daily_card)
        val reassess = findViewById<Button>(R.id.hub_reassess)

        if (level == 0) {
            levelText.text = "尚未测评：先花约 15 分钟完成能力测评，或自报等级开始。"
            assessCard.visibility = LinearLayout.VISIBLE
            dailyCard.visibility = LinearLayout.GONE
            findViewById<LinearLayout>(R.id.hub_course_card).visibility = LinearLayout.GONE
            findViewById<LinearLayout>(R.id.hub_review_card).visibility = LinearLayout.GONE
            findViewById<LinearLayout>(R.id.hub_plan_card).visibility = LinearLayout.GONE
            reassess.visibility = LinearLayout.GONE
            return
        }

        // 等级不再自动升降：晋级走课程门槛 + 晋级测试，每日评估只调整训练量与难度。
        val today = LocalDate.now().toEpochDay()
        val progress = store.loadProgress()
        val gate = CourseProgress.levelGate(progress, level, level, store.loadVerifiedLevel())

        reassess.visibility = LinearLayout.VISIBLE
        assessCard.visibility = LinearLayout.GONE
        dailyCard.visibility = LinearLayout.VISIBLE
        findViewById<LinearLayout>(R.id.hub_course_card).visibility = LinearLayout.VISIBLE
        findViewById<LinearLayout>(R.id.hub_review_card).visibility = LinearLayout.VISIBLE
        levelText.text = "当前等级：${LevelModel.title(level)}（$level 级）"

        // 每日训练入口摘要：配方在每日训练页里展开，这里只给总量与完成度。
        val evaluation = DailyEvaluator.evaluate(progress, today)
        val bank = PuzzleBank.load(this)
        val overrides = store.loadSkillOverrides()
        val budgetMinutes = store.loadBudget()
        val dueCount = ProgressTracker.dueReviews(progress, today)
        // 先做一次不带配方题量的诊断：只为了拿到主攻技能，生成带主攻标注的配方。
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
        val focusSkill = prePlan.focus?.skill
        val focusModule = prePlan.focus?.module
        // 主攻题量取"预算"和"题库实际可练量"的较小值，写进配方后与方案、开练保持同一个数字。
        val focusBudget = prePlan.focus?.let { f ->
            if (f.available > 0) minOf(prePlan.budget, f.available) else prePlan.budget
        } ?: 0
        val cached = store.loadRecipe(today)?.takeIf {
            store.loadRecipeBudget() == budgetMinutes &&
                it.trend == evaluation.trend &&
                it.focusSkillId == focusSkill?.id
        }
        val todayRecipe = cached ?: run {
            RecipeEngine.generate(
                level = level,
                budgetMinutes = budgetMinutes,
                moduleTiers = store.loadTiers(),
                errorRates = StudyModule.values().mapNotNull { m -> progress.errorRate(m)?.let { m to it } }.toMap(),
                dueReviewCount = dueCount,
                trend = evaluation.trend,
                focusSkillId = focusSkill?.id,
                focusModule = focusModule,
                focusLabel = focusSkill?.name ?: "",
                focusBudget = focusBudget,
            ).also { store.saveRecipe(today, it, budgetMinutes) }
        }
        findViewById<Button>(R.id.hub_daily).text = "每日训练　 →\n" + dailyHeadline(todayRecipe, today)

        // 方案卡：拿真实配方题量再诊断一次，才能算"今日是否通过"。
        val plan = SkillDiagnosisEngine.diagnose(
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
        findViewById<LinearLayout>(R.id.hub_plan_card).visibility = LinearLayout.VISIBLE
        findViewById<TextView>(R.id.hub_plan_headline).text = plan.headline
        // 方案卡只讲"为什么练这个"：诊断证据（近几盘各阶段失分 + 双轨结论）。
        // 步骤、题量、通过线都在每日训练页展开，避免两处重复。
        findViewById<TextView>(R.id.hub_plan_body).text = plan.gameNote
        findViewById<TextView>(R.id.hub_plan_pass).text = ""
        findViewById<TextView>(R.id.hub_plan_pass).visibility = View.GONE
        // 今日完成量跟随每日训练卡展示，与配方里的模块题量是同一份数据。
        val passText = SkillDiagnosisEngine.todayPassText(plan)
        findViewById<TextView>(R.id.hub_daily_summary).text =
            dailyDetail(todayRecipe) + if (passText.isEmpty()) "" else "\n$passText"

        // 错题本：常驻入口，只要有错题就能看到，点进去按模块立即重做。
        val reviewItems = ProgressTracker.allReviewItems(progress)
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

        // 本级课程入口：直接显示"这一级学什么、达标几项、题库能练多少"，点击进课程页。
        val course = Curriculum.of(level)
        val covered = Curriculum.coveredCount(bank, course, overrides)
        val gateText = when {
            gate.state == CourseProgress.LevelState.CURRENT_READY -> "可参加晋级测试"
            store.loadVerifiedLevel() >= level -> "已通过定位验证"
            else -> "本级技能 ${gate.mastered}/${gate.total} 达标"
        }
        findViewById<Button>(R.id.hub_course).text =
            "本级课程　 →\n${course.stage.label}阶段：${gateText}，题库可练 $covered 题"

        // 题库可用性提示。
        findViewById<TextView>(R.id.hub_bank_hint).text =
            if (PuzzleBank.isAvailable(this)) {
                Curriculum.bankSummary(bank, level, overrides)
            } else {
                "题库尚未生成（流水线构建中）"
            }
    }

    /** 每日训练入口第一行：总量 + 完成度。 */
    private fun dailyHeadline(recipe: DailyRecipe, today: Long): String {
        val done = store.loadRecipeDone(today)
        // 同模块有多条任务时先合并题量再和完成量比较，否则会重复计数（8 做完显示成 12）。
        val targets = recipe.tasks.filter { it.items > 0 }
            .groupBy { it.module }
            .mapValues { (_, tasks) -> tasks.sumOf { it.items } }
        val planned = targets.values.sum()
        val finished = targets.entries.sumOf { (module, target) ->
            (done[module] ?: 0).coerceAtMost(target)
        }
        return "今日约 ${recipe.tasks.sumOf { it.minutes }} 分钟，已完成 $finished/$planned"
    }

    /** 每日训练入口第二行：各模块题量。 */
    private fun dailyDetail(recipe: DailyRecipe): String = recipe.tasks
        .filter { it.items > 0 }
        .joinToString("　") { task ->
            // 错题复习和主练同属一个模块，标签要分开，否则会出现"杀法 8　杀法 4"。
            val label = if (task.reason.startsWith("错题复习")) "错题复习" else RecipeEngine.label(task.module)
            "$label ${task.items}" + if (task.module == StudyModule.PLAY) "盘" else "题"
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
            quizRunner.run(questions, redo = true)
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
            quizRunner.run(questions, redo = true)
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
        ChoiceDialog.show(this, "最后一题 · 开局常识", q.question, q.options) { index ->
            finishAssessment(q, index)
        }
    }

    private fun finishAssessment(q: OpeningQuestion, selectedIndex: Int) {
        val openingCorrect = if (selectedIndex == q.answerIndex) 1 else 0
        val level = StudySession.assessmentLevel(openingCorrect, 1)
        val today = LocalDate.now().toEpochDay()
        // 定级写入棋力时间线（首次测评 previous=0），用户可以在「棋力变化记录」里看到起点。
        var state = store.recordLevel(level, today, "测评", "测评成绩定级")
        // 测评本身就是一次完整验证，当前等级不必再做定位验证。
        store.saveVerifiedLevel(level)
        // 首测成绩直接作为初始滚动窗口，供配方引擎参考。
        // 带上题号：测评里做错的杀法题也要进错题本，否则这些题永远不再出现。
        val bank = PuzzleBank.load(this)
        val overrides = store.loadSkillOverrides()
        StudySession.puzzles.take(StudySession.results.size)
            .zip(StudySession.results) { puzzle, ok -> puzzle to ok }
            .forEach { (puzzle, ok) ->
                state = ProgressTracker.recordAnswer(
                    state, StudyModule.MATE, ok, today, puzzle.id,
                    skillIds = SkillAttribution.skillsFor(puzzle, level, StudyModule.MATE, overrides),
                )
            }
        state = ProgressTracker.recordAnswer(
            state, StudyModule.OPENING, openingCorrect == 1, today, q.id,
            skillIds = SkillAttribution.openingSkillId(level)?.let { listOf(it) } ?: emptyList(),
        )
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

    /**
     * 棋力变化记录：按时间从近到远列出每次等级变化，
     * 并在顶部给出等级折线（左旧右新）与四维分项现状。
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
        StrengthProfile.levelTrend(state)?.let { trend ->
            content.addView(TextView(this).apply {
                text = "等级折线（左旧右新）：$trend"
                textSize = 15f
                setTextColor(ContextCompat.getColor(context, R.color.ui_ink))
                setPadding(0, dp(8), 0, 0)
            })
        }
        content.addView(TextView(this).apply {
            text = "四维分项：${StrengthProfile.text(state)}"
            textSize = 14f
            setTextColor(ContextCompat.getColor(context, R.color.ui_muted))
            setPadding(0, dp(6), 0, 0)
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
                // 旧版复核记录把称号写进了备注（且称号表后来改过），只保留数据部分，
                // 称号统一用上面的「A → B」渲染，避免同一条记录前后矛盾。
                val detail = change.note.split("，下调到").first()
                content.addView(TextView(this).apply {
                    text = "$date　$from → $to\n来源：${change.source.ifEmpty { "未知" }}" +
                        if (detail.isEmpty()) "" else "（$detail）"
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

    private fun toast(msg: String) {
        android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show()
    }
}
