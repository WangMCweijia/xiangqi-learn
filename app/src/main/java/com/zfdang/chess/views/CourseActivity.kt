package com.zfdang.chess.views

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.zfdang.chess.R
import com.zfdang.chess.study.CourseLevel
import com.zfdang.chess.study.CourseProgress
import com.zfdang.chess.study.CourseSkill
import com.zfdang.chess.study.Curriculum
import com.zfdang.chess.study.CurriculumMigration
import com.zfdang.chess.study.LevelModel
import com.zfdang.chess.study.OpeningQuestion
import com.zfdang.chess.study.OpeningQuestions
import com.zfdang.chess.study.PuzzleBank
import com.zfdang.chess.study.RecipeEngine
import com.zfdang.chess.study.SkillDiagnosis
import com.zfdang.chess.study.SkillDiagnosisEngine
import com.zfdang.chess.study.SkillDomain
import com.zfdang.chess.study.StudyModule
import com.zfdang.chess.study.StudySession
import com.zfdang.chess.study.StudyStore
import java.time.LocalDate

/**
 * 本级课程（独立页面）：逐项技能状态 + 一键开练 + 晋级门槛。
 *
 * 进度分母是本级实际技能数（4 或 5 项），不硬凑 5；
 * 技能是否达标由 [CourseProgress] 按近 10 题正确率与练习日判定，没数据就如实显示"未开始"。
 */
class CourseActivity : AppCompatActivity() {

    private lateinit var store: StudyStore
    private lateinit var skillsBox: LinearLayout
    private var level: Int = 0
    private var course: CourseLevel = Curriculum.of(LevelModel.MIN_LEVEL)

    /** 逐技能诊断（近 7 日 / 今日 / 错题），随课程一起渲染。 */
    private var diagnoses: Map<String, SkillDiagnosis> = emptyMap()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_course)
        store = StudyStore(this)
        skillsBox = findViewById(R.id.course_skills)
        CurriculumMigration.ensure(store)
        findViewById<Button>(R.id.course_back).setOnClickListener { finish() }
        findViewById<Button>(R.id.course_verify).setOnClickListener { startGate(StudySession.Gate.PLACEMENT) }
        findViewById<Button>(R.id.course_promote).setOnClickListener { startGate(StudySession.Gate.PROMOTION) }
        findViewById<Button>(R.id.course_tagfix).setOnClickListener { showTagFixDialog() }
    }

    override fun onResume() {
        super.onResume()
        handleGateResult()
        render()
    }

    // ---------- 渲染 ----------

    private fun render() {
        level = store.loadLevel()
        val state = store.loadProgress()
        val all = PuzzleBank.load(this)
        val overrides = store.loadSkillOverrides()

        if (level <= 0) {
            course = Curriculum.of(LevelModel.MIN_LEVEL)
            findViewById<TextView>(R.id.course_title).text = "尚未定级"
            findViewById<TextView>(R.id.course_focus).text =
                "先完成能力测评或自报等级，课程才知道从哪一级开始。\n" +
                    "阶段映射：1–2 启蒙 · 3–4 入门 · 5–6 初级 · 7–8 中级 · 9 高级"
            findViewById<TextView>(R.id.course_progress).text = "还没有等级，暂时无法计算课程进度。"
            findViewById<TextView>(R.id.course_gate).text = ""
            findViewById<Button>(R.id.course_verify).visibility = View.GONE
            findViewById<Button>(R.id.course_promote).visibility = View.GONE
            skillsBox.removeAllViews()
            return
        }

        course = Curriculum.of(level)
        val verified = store.loadVerifiedLevel()
        val gate = CourseProgress.levelGate(state, level, level, verified)
        val statuses = CourseProgress.statuses(state, course, all, OpeningQuestions.count(), overrides)
        val covered = Curriculum.coveredCount(all, course, overrides)
        diagnoses = SkillDiagnosisEngine.diagnose(
            state = state,
            level = level,
            today = LocalDate.now().toEpochDay(),
            all = all,
            overrides = overrides,
            openingCount = OpeningQuestions.count(),
        ).diagnoses.associateBy { it.skill.id }

        findViewById<TextView>(R.id.course_title).text =
            "${course.level} 级 · ${course.stage.label} · ${LevelModel.title(course.level)}"
        findViewById<TextView>(R.id.course_focus).text =
            course.focus + "\n本阶段怎么学：" + course.stage.method

        findViewById<TextView>(R.id.course_progress).text = buildString {
            append("本级 ${statuses.size} 项技能，已达标 ${gate.mastered}/${gate.total}\n")
            append("题库共 ${all.size} 题，本级课程可练 $covered 题\n")
            append("达标标准：近 10 题正确率 ≥80%，且分布在 ≥2 个练习日")
        }

        findViewById<TextView>(R.id.course_gate).text = buildString {
            append(CourseProgress.gapText(gate))
            if (gate.verified) append("\n当前等级已通过定位验证。")
        }

        val verifyBtn = findViewById<Button>(R.id.course_verify)
        val needVerify = verified < level && gate.mastered < gate.total
        verifyBtn.visibility = if (needVerify) View.VISIBLE else View.GONE
        verifyBtn.text = "定位验证（${CourseProgress.GATE_QUESTIONS} 题）\n" +
            "老用户当前等级确认：答对 ${CourseProgress.PLACEMENT_PASS} 题即通过"

        val promoteBtn = findViewById<Button>(R.id.course_promote)
        if (level >= LevelModel.MAX_LEVEL) {
            promoteBtn.visibility = View.GONE
        } else {
            promoteBtn.visibility = View.VISIBLE
            promoteBtn.isEnabled = gate.canPromote
            promoteBtn.alpha = if (gate.canPromote) 1f else 0.5f
            promoteBtn.text = if (gate.canPromote) {
                "晋级测试（${CourseProgress.GATE_QUESTIONS} 题）\n" +
                    "答对 ${CourseProgress.PROMOTION_PASS} 题升到 ${level + 1} 级"
            } else {
                "晋级测试未解锁\n先让本级技能全部达标，或完成定位验证"
            }
        }

        findViewById<TextView>(R.id.course_bank_hint).text =
            if (all.isEmpty()) "题库尚未生成（流水线构建中）" else "同一题可能计入多个技能；题量不足时会自动放宽步数范围并标注。"

        skillsBox.removeAllViews()
        statuses.forEach { status -> skillsBox.addView(skillRow(status)) }
    }

    private fun skillRow(status: CourseProgress.SkillStatus): View {
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            setBackgroundResource(R.drawable.ui_card)
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
            lp.topMargin = dp(10)
            layoutParams = lp
        }
        row.addView(TextView(this).apply {
            text = "${status.skill.domain.label} · ${status.skill.name}"
            textSize = 16f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.ui_ink))
        })
        row.addView(TextView(this).apply {
            text = status.skill.goal
            textSize = 13f
            setTextColor(ContextCompat.getColor(context, R.color.ui_muted))
            setPadding(0, dp(4), 0, dp(2))
        })
        row.addView(TextView(this).apply {
            text = CourseProgress.skillStatusText(status)
            textSize = 13f
            setTextColor(
                ContextCompat.getColor(
                    context,
                    if (status.mastered) R.color.ui_red else R.color.ui_ink,
                )
            )
            setPadding(0, 0, 0, dp(6))
        })
        // 精确到知识点的近期数据：近 7 日练了多少、今天练了多少、累计错题多少。
        diagnoses[status.skill.id]?.let { diag ->
            val weekRate = diag.week.accuracy?.let { "${(it * 100).toInt()}%" } ?: "—"
            row.addView(TextView(this).apply {
                text = "近 7 日 ${diag.week.answered} 题（正确率 $weekRate） · " +
                    "今日 ${diag.today.answered} 题 · 错题 ${diag.wrongCount}"
                textSize = 12f
                setTextColor(ContextCompat.getColor(context, R.color.ui_muted))
                setPadding(0, 0, 0, dp(6))
            })
        }

        val canPractice = status.skill.domain == SkillDomain.OPENING || status.available > 0
        row.addView(MaterialButton(this).apply {
            isAllCaps = false
            isEnabled = canPractice
            text = when {
                status.skill.domain == SkillDomain.OPENING -> "练这项（开局常识 ×5）"
                status.available > 0 -> "练这项（${Curriculum.TARGET_PER_SKILL.coerceAtMost(status.available)} 题）"
                else -> "题库暂无这项内容"
            }
            textSize = 14f
            setTextColor(ContextCompat.getColor(context, R.color.ui_ink))
            setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                ContextCompat.getColor(context, R.color.ui_surface)
            ))
            strokeWidth = dp(1)
            strokeColor = android.content.res.ColorStateList.valueOf(
                ContextCompat.getColor(context, R.color.ui_red)
            )
            cornerRadius = dp(14)
            insetTop = 0
            insetBottom = 0
            setOnClickListener { practiceSkill(status.skill) }
        })
        return row
    }

    // ---------- 技能训练 ----------

    private fun practiceSkill(skill: CourseSkill) {
        if (skill.domain == SkillDomain.OPENING) {
            startOpeningPractice(skill)
            return
        }
        val all = PuzzleBank.load(this)
        val today = java.time.LocalDate.now().toEpochDay()
        val picks = PuzzleBank.pickForSkill(
            all,
            skill,
            Curriculum.TARGET_PER_SKILL,
            store.loadSkillOverrides(),
            recent = store.loadRecentPuzzles(),
            today = today,
        )
        if (picks.puzzles.isEmpty()) {
            toast("题库暂无这项技能的题目，先去练杀法。")
            return
        }
        if (picks.relaxed) toast(picks.note)
        store.notePuzzlesShown(picks.puzzles.map { it.id }, today)
        StudySession.start(
            picks.puzzles,
            StudySession.Mode.PRACTICE,
            moduleOf(skill),
            skillId = skill.id,
        )
        startActivity(Intent(this, PuzzleActivity::class.java))
    }

    private fun moduleOf(skill: CourseSkill): StudyModule = when (skill.domain) {
        SkillDomain.MATE -> StudyModule.MATE
        SkillDomain.ENDGAME -> StudyModule.ENDGAME
        SkillDomain.TACTICS -> StudyModule.MIDDLEGAME
        SkillDomain.OPENING -> StudyModule.OPENING
        else -> StudyModule.MATE
    }

    /** 开局常识没有棋盘，走选择题；逐题记录，写回技能掌握度。 */
    private fun startOpeningPractice(skill: CourseSkill) {
        val questions = OpeningQuestions.pickMany(5)
        if (questions.isEmpty()) {
            toast("开局题库为空。")
            return
        }
        val answers = mutableListOf<Pair<String, Boolean>>()
        var i = 0
        fun finish() {
            val today = LocalDate.now().toEpochDay()
            var state = store.loadProgress()
            for ((id, ok) in answers) {
                state = com.zfdang.chess.study.ProgressTracker.recordAnswer(
                    state, StudyModule.OPENING, ok, today, id,
                )
                state = com.zfdang.chess.study.ProgressTracker.recordSkillAnswer(
                    state, skill.id, ok, today,
                )
            }
            store.saveProgress(state)
            val correct = answers.count { it.second }
            dialog("开局常识完成", "答对 $correct/${answers.size}。\n做错的题已收进错题本。")
            render()
        }
        fun askNext() {
            if (i >= questions.size) {
                finish()
                return
            }
            val q: OpeningQuestion = questions[i]
            askChoice("${skill.name} ${i + 1}/${questions.size}", q.question, q.options) { which ->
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

    private fun askChoice(title: String, question: String, options: List<String>, onPick: (Int) -> Unit) {
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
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

    // ---------- 定位验证 / 晋级测试 ----------

    private fun startGate(gate: StudySession.Gate) {
        if (!PuzzleBank.isAvailable(this)) {
            toast("题库尚未生成，请稍后再试。")
            return
        }
        val all = PuzzleBank.load(this)
        val today = java.time.LocalDate.now().toEpochDay()
        val puzzles = PuzzleBank.pickForLevel(
            all, course, CourseProgress.GATE_QUESTIONS, store.loadSkillOverrides(),
            recent = store.loadRecentPuzzles(),
            today = today,
        )
        if (puzzles.size < CourseProgress.GATE_QUESTIONS) {
            toast("题库题量不足（现有 ${puzzles.size} 题），稍后再试。")
            return
        }
        store.notePuzzlesShown(puzzles.map { it.id }, today)
        val mode = if (gate == StudySession.Gate.PLACEMENT) {
            StudySession.Mode.PLACEMENT
        } else {
            StudySession.Mode.PROMOTION
        }
        StudySession.start(
            puzzles, mode, StudyModule.MATE,
            gate = gate, gateLevel = level,
        )
        startActivity(Intent(this, PuzzleActivity::class.java))
    }

    private fun handleGateResult() {
        val result = StudySession.consumeGateResults() ?: return
        val today = LocalDate.now().toEpochDay()
        val passed = when (result.gate) {
            StudySession.Gate.PLACEMENT -> result.correct >= CourseProgress.PLACEMENT_PASS
            StudySession.Gate.PROMOTION -> result.correct >= CourseProgress.PROMOTION_PASS
            StudySession.Gate.NONE -> false
        }
        // 课程练习不再写"今日配方完成度"：今日完成度只认每日训练队列。
        when (result.gate) {
            StudySession.Gate.PLACEMENT -> {
                if (passed) {
                    store.saveVerifiedLevel(maxOf(store.loadVerifiedLevel(), result.level))
                    dialog(
                        "定位验证通过",
                        "答对 ${result.correct}/${result.total}，${result.level} 级已确认。\n" +
                            "接下来可以继续练技能，全部达标后参加晋级测试。",
                    )
                } else {
                    dialog(
                        "定位验证未通过",
                        "答对 ${result.correct}/${result.total}，需要 ${CourseProgress.PLACEMENT_PASS} 题。\n" +
                            "先按课程练一练本级技能，再回来验证。",
                    )
                }
            }
            StudySession.Gate.PROMOTION -> {
                if (passed) {
                    store.recordLevel(
                        result.level + 1,
                        today,
                        "晋级测试",
                        "答对 ${result.correct}/${result.total}，本级技能达标",
                    )
                    dialog(
                        "晋级成功",
                        "答对 ${result.correct}/${result.total}，升到 ${result.level + 1} 级" +
                            "（${LevelModel.title(result.level + 1)}）。\n新等级课程已切换。",
                    )
                } else {
                    dialog(
                        "还差一点",
                        "答对 ${result.correct}/${result.total}，需要 ${CourseProgress.PROMOTION_PASS} 题。\n" +
                            "做错的题已收进错题本，练熟后再来。",
                    )
                }
            }
            StudySession.Gate.NONE -> Unit
        }
    }

    // ---------- 题目标签校正 ----------

    /**
     * 自动归类只能按步数 / 子力数猜，高频题归错时在这里人工指定技能。
     * 校正按题号生效，优先于题库标签与自动归类。
     */
    private fun showTagFixDialog() {
        val skills = course.skills
        val labels = skills.map { "${it.domain.label} · ${it.name}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("选择要校正的技能")
            .setItems(labels) { _, which -> askPuzzleIds(skills[which]) }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun askPuzzleIds(skill: CourseSkill) {
        val overrides = store.loadSkillOverrides()
        val input = EditText(this).apply {
            hint = "题号，多个用逗号或空格分隔"
            setText(overrides.filterValues { it == listOf(skill.id) }.keys.joinToString(" "))
        }
        MaterialAlertDialogBuilder(this)
            .setBackground(AppCompatResources.getDrawable(this, R.drawable.ui_dialog_background))
            .setTitle("把题目归到「${skill.name}」")
            .setMessage("已校正 ${overrides.size} 道题。保存后这些题只计入所选技能。")
            .setView(input)
            .setPositiveButton("保存") { _, _ ->
                val ids = input.text.toString().split(',', '，', ' ', '　')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                val updated = overrides.toMutableMap()
                // 先移除这些题原有的校正，再统一指向当前技能，避免一题挂多处。
                ids.forEach { updated.remove(it) }
                ids.forEach { updated[it] = listOf(skill.id) }
                store.saveSkillOverrides(updated)
                toast("已校正 ${ids.size} 道题")
                render()
            }
            .setNeutralButton("清空全部校正") { _, _ ->
                store.saveSkillOverrides(emptyMap())
                toast("已清空题目标签校正")
                render()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    // ---------- 小工具 ----------

    private fun dialog(title: String, message: String) {
        MaterialAlertDialogBuilder(this)
            .setBackground(AppCompatResources.getDrawable(this, R.drawable.ui_dialog_background))
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton("好") { _, _ -> render() }
            .setCancelable(true)
            .show()
    }

    private fun toast(msg: String) {
        android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show()
    }
}
