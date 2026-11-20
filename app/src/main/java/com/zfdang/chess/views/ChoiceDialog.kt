package com.zfdang.chess.views

import android.view.View
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.zfdang.chess.R

/**
 * 题干 + 单选选项弹窗（测评补题、开局常识题共用）。
 *
 * AlertController 里 message 与列表互斥：setMessage + setItems 的结果是只剩题干、没有选项，
 * 所以这里自己拼视图。
 */
object ChoiceDialog {

    fun show(
        activity: AppCompatActivity,
        title: String,
        question: String,
        options: List<String>,
        onPick: (Int) -> Unit,
    ) {
        val density = activity.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(4), dp(24), dp(8))
        }
        content.addView(TextView(activity).apply {
            text = question
            textSize = 17f
            setTextColor(ContextCompat.getColor(activity, R.color.ui_ink))
        })
        val group = RadioGroup(activity).apply {
            orientation = RadioGroup.VERTICAL
            setPadding(0, dp(12), 0, 0)
        }
        content.addView(group)

        val dialog = MaterialAlertDialogBuilder(activity)
            .setBackground(AppCompatResources.getDrawable(activity, R.drawable.ui_dialog_background))
            .setTitle(title)
            .setView(content)
            .setCancelable(false)
            .create()

        options.forEachIndexed { index, option ->
            val radio = RadioButton(activity).apply {
                id = View.generateViewId()
                text = option
                textSize = 16f
                setTextColor(ContextCompat.getColor(activity, R.color.ui_ink))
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
}
