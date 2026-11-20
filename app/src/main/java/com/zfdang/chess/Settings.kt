package com.zfdang.chess

import android.content.Context
import android.util.Log
import java.io.IOException
import java.util.Properties

class Settings(private val context: Context) {
    private val properties = Properties()

    companion object {
        private const val FILE_NAME = "settings.ini"
    }

    private val openbook_key: String = "openbook"
    var openbook = true

    private val sound_effect_key: String = "sound_effect"
    var sound_effect = false
    private val history_moves_key: String = "history_moves"
    var history_moves = 0
    private val go_depth_key: String = "go_depth"
    var go_depth = false
    private val go_depth_value_key: String = "go_depth_value"
    var go_depth_value = 0
    private val go_time_key: String = "go_time"
    var go_time = false
    private val go_time_value_key: String = "go_time_value"
    var go_time_value = 0
    private val go_infinite_key: String = "go_infinite"
    var go_infinite = false

    private val red_go_first_key: String = "red_go_first"
    var red_go_first = true

    private val hash_size_key: String = "hash_size"
    var hash_size = 512

    private val random_move_key: String = "random_move"
    var random_move = false

    private val ai_tier_key: String = "ai_tier"
    /** "AUTO" = 跟随学习等级；其余为 AiTier.name（NEWBIE/EASY/NORMAL/MEDIUM/HARD/EXPERT） */
    var ai_tier = "AUTO"

    /**
     * 单局难度覆盖（只在内存里，不落盘、不影响学习中心）。
     * 首页休闲对弈自选难度时设置；学习中心的人机实战保持 AUTO 跟随等级。
     */
    @Volatile
    var aiTierOverride: com.zfdang.chess.study.AiTier? = null

    init {
        loadSettings()

        // create variables for settings
        openbook = getBoolean(openbook_key, true)
        sound_effect = getBoolean(sound_effect_key, true)
        history_moves = getInt(history_moves_key, 2)
        go_depth = getBoolean(go_depth_key, true)
        go_depth_value = getInt(go_depth_value_key, 20)
        go_time = getBoolean(go_time_key, false)
        go_time_value = getInt(go_time_value_key, 3000)
        go_infinite = getBoolean(go_infinite_key, false)
        red_go_first = getBoolean(red_go_first_key, true)
        hash_size = getInt(hash_size_key, 256)
        random_move = getBoolean(random_move_key, false)
        ai_tier = getString(ai_tier_key, "AUTO")
    }

    private fun loadSettings() {
        try {
            context.openFileInput(Settings.Companion.FILE_NAME).use { fis ->
                properties.load(fis)
            }
        } catch (e: IOException) {
            Log.e("SettingsManager", "Failed to load settings: " + e.message)
        }
    }


    fun saveSettings() {
        // save variables for settings
        setBoolean(openbook_key, openbook)
        setBoolean(sound_effect_key, sound_effect)
        setInt(history_moves_key, history_moves)
        setBoolean(go_depth_key, go_depth)
        setInt(go_depth_value_key, go_depth_value)
        setBoolean(go_time_key, go_time)
        setInt(go_time_value_key, go_time_value)
        setBoolean(go_infinite_key, go_infinite)
        setBoolean(red_go_first_key, red_go_first)
        setInt(hash_size_key, hash_size)
        setBoolean(random_move_key, random_move)
        setString(ai_tier_key, ai_tier)

        // save to file
        try {
            context.openFileOutput(Settings.Companion.FILE_NAME, Context.MODE_PRIVATE).use { fos ->
                properties.store(fos, null)
            }
        } catch (e: IOException) {
            Log.e("SettingsManager", "Failed to save settings" + e.message)
        }
    }

    fun getGoCmd(): String {
        // 学习模式下的分级 AI：覆盖深度设置（弱手档由 ComputerPlayer 加 MultiPV 抽签）
        val tier = resolveAiTier()
        if (tier != null) {
            return "go depth ${tier.depth}"
        }
        var goCmd = "go"
        if (go_depth) {
            goCmd += " depth $go_depth_value"
        } else if (go_time) {
            goCmd += " movetime $go_time_value"
        } else if (go_infinite) {
            goCmd += " infinite"
        }
        return goCmd
    }

    /** 当前生效的 AI 难度档；null = 走用户手动深度/时间设置。 */
    fun resolveAiTier(): com.zfdang.chess.study.AiTier? {
        aiTierOverride?.let { return it }
        if (ai_tier != "AUTO") return com.zfdang.chess.study.AiTier.fromName(ai_tier)
        return try {
            val study = com.zfdang.chess.study.StudyStore(context)
            val level = study.loadLevel()
            // 还没测评过：默认给"入门"，而不是回落到手动深度（默认 depth 20，等于满强度）。
            // 学习版第一次进对弈就被满强度引擎碾压，用户只会以为软件坏了。
            if (level <= 0) return com.zfdang.chess.study.AiTier.EASY
            // 实战近 10 盘胜率再微调一档：连赢就加难度，连输就减难度，
            // 否则"等级→档位"永远固定，对局手感不会跟着人走。
            val winRate = try {
                study.loadProgress().winRateLast10()
            } catch (e: Exception) {
                null
            }
            val delta = winRate?.let { com.zfdang.chess.study.RecipeEngine.aiTierDelta(it) } ?: 0
            val effective = (level + delta).coerceIn(
                com.zfdang.chess.study.LevelModel.MIN_LEVEL,
                com.zfdang.chess.study.LevelModel.MAX_LEVEL,
            )
            com.zfdang.chess.study.AiTier.fromStudyLevel(effective)
        } catch (e: Exception) {
            null
        }
    }

    fun getString(key: String?, defaultValue: String?): String {
        return properties.getProperty(key, defaultValue)
    }

    fun setString(key: String?, value: String?) {
        properties.setProperty(key, value)
    }

    fun getInt(key: String?, defaultValue: Int): Int {
        return try {
            properties.getProperty(key, defaultValue.toString()).toInt()
        } catch (e: NumberFormatException) {
            defaultValue
        }
    }

    fun setInt(key: String?, value: Int) {
        properties.setProperty(key, value.toString())
    }

    fun getBoolean(key: String?, defaultValue: Boolean): Boolean {
        return properties.getProperty(key, defaultValue.toString()).toBoolean()
    }

    fun setBoolean(key: String?, value: Boolean) {
        properties.setProperty(key, value.toString())
    }


}