package com.zfdang.chess.views

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import androidx.appcompat.content.res.AppCompatResources
import com.zfdang.chess.GameActivity
import com.zfdang.chess.R
import com.zfdang.chess.Settings
import com.zfdang.chess.study.DailyRecipe
import com.zfdang.chess.study.LevelCalibrator
import com.zfdang.chess.study.LevelModel
import com.zfdang.chess.study.OpeningQuestions
import com.zfdang.chess.study.PuzzleBank
import com.zfdang.chess.study.PuzzleCategory
import com.zfdang.chess.study.ProgressTracker
import com.zfdang.chess.study.RecipeEngine
import com.zfdang.chess.study.StudyModule
import com.zfdang.chess.study.StudySession
import com.zfdang.chess.study.StudyStore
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
        findViewById<Button>(R.id.hub_mate).setOnClickListener { startMatePractice() }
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
        // 定级不是一次性的：棋力会变，配方也要跟着变，所以随时允许重新测评。
        findViewById<Button>(R.id.hub_reassess).setOnClickListener { confirmReassess() }
    }

    private fun confirmReassess() {
        MaterialAlertDialogBuilder(this)
            .setBackground(AppCompatResources.getDrawable(this, R.drawable.ui_dialog_background))
            .setTitle("重新测评")
            .setMessage("7 道杀法题 + 1 道开局常识，约 10 分钟。完成后会用新成绩覆盖当前等级。")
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
            levelText.text = "尚未测评：先花约 10 分钟完成能力测评，或自报等级开始。"
            assessCard.visibility = LinearLayout.VISIBLE
            planCard.visibility = LinearLayout.GONE
            reassess.visibility = LinearLayout.GONE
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
                store.saveLevel(level)
                state = ProgressTracker.noteLevelChange(state, today, result.delta)
                store.saveProgress(state)
                calibrationNote = "（${result.reason}）"
                lastCalibrationNote = result.reason
            }
        }

        reassess.visibility = LinearLayout.VISIBLE

        assessCard.visibility = LinearLayout.GONE
        planCard.visibility = LinearLayout.VISIBLE
        levelText.text = "当前等级：${LevelModel.title(level)}（$level 级）$calibrationNote"

        // 每日配方：当日已生成则复用，否则重新计算。
        // 但等级刚自动校准过时必须重算 —— 否则配方还是旧等级的配比，"动态调整"等于白调。
        var summary = ""
        if (store.loadRecipeDay() == today && calibrationNote.isEmpty()) {
            summary = store.loadRecipeSummary()
        } else {
            val state = store.loadProgress()
            val recipe = RecipeEngine.generate(
                level = level,
                budgetMinutes = store.loadBudget(),
                moduleTiers = store.loadTiers(),
                errorRates = StudyModule.values().mapNotNull { m -> state.errorRate(m)?.let { m to it } }.toMap(),
                dueReviewCount = ProgressTracker.dueReviews(state, today),
            )
            summary = recipe.summary
            store.saveRecipe(today, summary)
        }
        findViewById<TextView>(R.id.hub_recipe).text = summary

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

        // 题库可用性提示。
        findViewById<TextView>(R.id.hub_bank_hint).text =
            if (PuzzleBank.isAvailable(this)) "题库共 ${PuzzleBank.puzzleCount(this)} 题" else "题库尚未生成（流水线构建中）"
    }

    // ---------- 测评 ----------

    private fun startAssessment() {
        if (!PuzzleBank.isAvailable(this)) {
            toast("题库尚未生成，请稍后再试，或先自报等级。")
            return
        }
        // 测评组成：一步杀×3、二步杀×2、三步杀×2（开局常识在杀法后补一题）。
        val puzzles = PuzzleBank.pick(this, 1, 3) + PuzzleBank.pick(this, 2, 2) + PuzzleBank.pick(this, 3, 2)
        if (puzzles.size < 7) {
            toast("题库题量不足（现有 ${puzzles.size} 题），请稍后再试。")
            return
        }
        StudySession.start(puzzles, StudySession.Mode.ASSESSMENT, StudyModule.MATE)
        pendingOpeningQuestion = true
        startActivity(Intent(this, PuzzleActivity::class.java))
    }

    /** 杀法部分完成后：弹出开局常识题，然后定级。 */
    private fun settleAssessment() {
        val q = OpeningQuestions.pickOne()
        val options = q.options.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setBackground(AppCompatResources.getDrawable(this, R.drawable.ui_dialog_background))
            .setTitle("最后一题 · 开局常识")
            .setSingleChoiceItems(options, -1) { dialog, which ->
                dialog.dismiss()
                val openingCorrect = if (which == q.answerIndex) 1 else 0
                val level = StudySession.assessmentLevel(openingCorrect, 1)
                store.saveLevel(level)
                // 首测成绩直接作为初始滚动窗口，供配方引擎参考。
                var state = store.loadProgress()
                StudySession.results.forEach { r ->
                    state = ProgressTracker.recordAnswer(state, StudyModule.MATE, r, LocalDate.now().toEpochDay())
                }
                state = ProgressTracker.recordAnswer(state, StudyModule.OPENING, openingCorrect == 1, LocalDate.now().toEpochDay())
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
            .setCancelable(false)
            .show()
    }

    private fun showSelfClaimDialog() {
        val titles = (1..9).map { "${LevelModel.title(it)}（$it 级）" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("自报当前水平")
            .setItems(titles) { _, which ->
                store.saveLevel(which + 1)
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
        val puzzles = PuzzleBank.pickRange(this, minSteps, maxSteps, 10)
        if (puzzles.isEmpty()) {
            toast("题库暂无 $minSteps-$maxSteps 步杀题目。")
            return
        }
        StudySession.start(puzzles, StudySession.Mode.PRACTICE, StudyModule.MATE)
        startActivity(Intent(this, PuzzleActivity::class.java))
    }

    /**
     * 中局 / 残局训练：与杀法共用一套引擎验证过的题库，但按题材筛选（见 PuzzleBank.pickCategory），
     * 不再为凑模块另编内容 —— 假题比没题更糟。
     */
    private fun startCategoryPractice(module: StudyModule, category: PuzzleCategory, count: Int) {
        if (!PuzzleBank.isAvailable(this)) {
            toast("题库尚未生成，请稍后再试。")
            return
        }
        val level = store.loadLevel().let { if (it == 0) 5 else it }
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
        val questions = OpeningQuestions.pickMany(5)
        if (questions.isEmpty()) {
            toast("开局题库为空。")
            return
        }
        var correct = 0
        var i = 0
        fun askNext() {
            if (i >= questions.size) {
                val state = ProgressTracker.recordAnswer(
                    store.loadProgress(), StudyModule.OPENING, correct >= questions.size - 1, LocalDate.now().toEpochDay(),
                )
                store.saveProgress(state)
                MaterialAlertDialogBuilder(this)
                    .setBackground(AppCompatResources.getDrawable(this, R.drawable.ui_dialog_background))
                    .setTitle("开局常识完成")
                    .setMessage(
                        "答对 $correct/${questions.size}\n" +
                            if (correct == questions.size) {
                                "布局原则掌握得不错。"
                            } else {
                                "错的那几题解析里已经写清原因，明天配方还会再考。"
                            }
                    )
                    .setPositiveButton("好") { _, _ -> render() }
                    .setCancelable(false)
                    .show()
                return
            }
            val q = questions[i]
            MaterialAlertDialogBuilder(this)
                .setBackground(AppCompatResources.getDrawable(this, R.drawable.ui_dialog_background))
                .setTitle("开局常识 ${i + 1}/${questions.size}")
                .setMessage(q.question)
                .setCancelable(false)
                .setItems(q.options.toTypedArray()) { _, which ->
                    val ok = which == q.answerIndex
                    if (ok) correct++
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
                .show()
        }
        askNext()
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
