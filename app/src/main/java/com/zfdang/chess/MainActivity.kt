package com.zfdang.chess

import android.content.Intent
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.StyleSpan
import android.graphics.Typeface
import android.widget.Button
import androidx.appcompat.content.res.AppCompatResources
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.zfdang.chess.study.AiTier
import com.zfdang.chess.views.InformationActivity

class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        com.zfdang.chess.utils.WindowInsetsUtil.apply(this, findViewById(R.id.main))

        // Bind buttons
        val buttonPlay: Button = findViewById(R.id.button_play)
        val buttonStudy: Button = findViewById(R.id.button_study)
        val buttonLearn: Button = findViewById(R.id.button_learn)
        val buttonHelp: Button = findViewById(R.id.button_help)
        val buttonAbout: Button = findViewById(R.id.button_about)
        val buttonPrivacy: Button = findViewById(R.id.button_privacy)

        // Give the three main entries a clear title and a quieter second line.
        for (button in listOf(buttonPlay, buttonStudy, buttonLearn)) {
            val label = SpannableString(button.text)
            val subtitleStart = label.indexOf('\n') + 1
            if (subtitleStart > 0) {
                label.setSpan(AbsoluteSizeSpan(14, true), subtitleStart, label.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                label.setSpan(StyleSpan(Typeface.BOLD), 0, subtitleStart, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            button.text = label
        }

        // Set click listeners
        buttonPlay.setOnClickListener {
            showCasualGamePicker()
        }

        buttonStudy.setOnClickListener {
            val intent = Intent(this, com.zfdang.chess.views.StudyHubActivity::class.java)
            startActivity(intent)
        }

        buttonLearn.setOnClickListener {
            // launch manual activity
            val intent = Intent(this, ManualActivity::class.java)
            startActivity(intent)
        }


        buttonHelp.setOnClickListener {
            val intent = Intent(this, InformationActivity::class.java).apply {
                putExtra(InformationActivity.EXTRA_PAGE, InformationActivity.HELP)
            }
            startActivity(intent)
        }

        buttonAbout.setOnClickListener {
            val intent = Intent(this, InformationActivity::class.java).apply {
                putExtra(InformationActivity.EXTRA_PAGE, InformationActivity.ABOUT)
            }
            startActivity(intent)
        }

        buttonPrivacy.setOnClickListener {
            val intent = Intent(this, InformationActivity::class.java).apply {
                putExtra(InformationActivity.EXTRA_PAGE, InformationActivity.PRIVACY)
            }
            startActivity(intent)
        }
    }

    /**
     * 首页对弈是休闲模式：难度自己选，不写学习中心的实战数据，也不占用那边的存档位。
     * 上次选过的难度会记住，下次默认选中。
     */
    private fun showCasualGamePicker() {
        val tiers = AiTier.entries
        val prefs = getSharedPreferences("casual_play", MODE_PRIVATE)
        val remembered = prefs.getString("ai_tier", null)
        var checked = tiers.indexOfFirst { it.name == remembered }
            .let { if (it >= 0) it else tiers.indexOf(AiTier.NORMAL) }

        MaterialAlertDialogBuilder(this)
            .setBackground(AppCompatResources.getDrawable(this, R.drawable.ui_dialog_background))
            .setTitle("选择对手难度")
            .setMessage("首页对弈为休闲模式：每次进入开始新的一局，不计入学习中心的实战胜率、等级与每日训练。")
            .setSingleChoiceItems(
                tiers.map { "${it.label} · 深度 ${it.depth}" }.toTypedArray(),
                checked,
            ) { _, which -> checked = which }
            .setPositiveButton("开始对弈") { _, _ ->
                val tier = tiers[checked]
                prefs.edit().putString("ai_tier", tier.name).apply()
                startActivity(
                    Intent(this, GameActivity::class.java)
                        .putExtra(GameActivity.EXTRA_CASUAL, true)
                        .putExtra(GameActivity.EXTRA_AI_TIER, tier.name)
                )
            }
            .setNegativeButton("取消", null)
            .show()
    }
}