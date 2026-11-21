package com.zfdang.chess.views

import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.content.res.AppCompatResources
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.zfdang.chess.R
import com.zfdang.chess.study.OpeningQuestion
import com.zfdang.chess.study.ProgressTracker
import com.zfdang.chess.study.StudyModule
import com.zfdang.chess.study.StudyStore
import com.zfdang.chess.study.SkillAttribution
import java.time.LocalDate

/**
 * 开局常识逐题串答（无棋盘）。学习中心的错题重做与每日训练页共用。
 *
 * 每题单独记结果与题号：只有这样才能知道"第几题错了"，
 * 错题本才能把这一道原题重新拿出来。
 *
 * @param redo true = 错题本重做，按 settleReview 消账（做对毕业，做错推到下一段间隔）
 */
class OpeningQuizRunner(
    private val activity: AppCompatActivity,
    private val store: StudyStore,
    private val onFinished: () -> Unit,
) {

    /**
     * @param redo        true = 错题本重做，按 settleReview 消账（做对毕业，做错推到下一段间隔）
     * @param planStepKey 今日队列步骤键；null = 自由加练，不计入今日方案
     */
    fun run(questions: List<OpeningQuestion>, redo: Boolean, planStepKey: String? = null) {
        val answers = mutableListOf<Pair<String, Boolean>>()
        var i = 0

        fun finish() {
            val today = LocalDate.now().toEpochDay()
            var state = store.loadProgress()
            if (redo) {
                state = ProgressTracker.settleReview(state, today, answers)
            } else {
                // 开局常识题没有棋盘，按本级唯一的开局技能归因，知识点诊断才看得到。
                val skillId = SkillAttribution.openingSkillId(store.loadLevel())
                for ((id, ok) in answers) {
                    state = ProgressTracker.recordAnswer(
                        state, StudyModule.OPENING, ok, today, id,
                        skillIds = skillId?.let { listOf(it) } ?: emptyList(),
                    )
                }
                // 结算回写：从今日队列进来的计入方案；自由加练单独记账。
                if (planStepKey != null) {
                    store.addPlanDone(today, planStepKey, questions.size)
                } else {
                    store.addFreeDone(today, StudyModule.OPENING, questions.size)
                }
            }
            store.saveProgress(state)

            val correct = answers.count { it.second }
            MaterialAlertDialogBuilder(activity)
                .setBackground(AppCompatResources.getDrawable(activity, R.drawable.ui_dialog_background))
                .setTitle(if (redo) "错题重做完成" else "开局常识完成")
                .setMessage(
                    "答对 $correct/${questions.size}\n" +
                        when {
                            correct == questions.size -> "全部答对。"
                            redo -> "做错的题留在错题本里，过 1/3/7 天再考。"
                            else -> "答错的题已收进错题本，可在学习中心「错题本」里重做。"
                        }
                )
                .setPositiveButton("好") { _, _ -> onFinished() }
                .setCancelable(false)
                .show()
        }

        fun askNext() {
            if (i >= questions.size) {
                finish()
                return
            }
            val q = questions[i]
            ChoiceDialog.show(
                activity,
                if (redo) "错题重做 ${i + 1}/${questions.size}" else "开局常识 ${i + 1}/${questions.size}",
                q.question,
                q.options,
            ) { which ->
                val ok = which == q.answerIndex
                answers.add(q.id to ok)
                MaterialAlertDialogBuilder(activity)
                    .setBackground(AppCompatResources.getDrawable(activity, R.drawable.ui_dialog_background))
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
}
