package com.zfdang.chess.study

import android.content.Context
import org.json.JSONObject

/**
 * 学习数据持久化：SharedPreferences + JSON。
 *
 * 存储内容：当前等级、各模块难度档、ProgressState（滚动正确率/错题队列/胜率）。
 * 纯转发，无业务逻辑（业务在 LevelModel / RecipeEngine / ProgressTracker）。
 */
class StudyStore(context: Context) {

    private val prefs =
        context.getSharedPreferences("study_store", Context.MODE_PRIVATE)

    fun loadLevel(): Int = prefs.getInt(KEY_LEVEL, 0) // 0 = 未测评

    fun saveLevel(level: Int) {
        prefs.edit().putInt(KEY_LEVEL, level.coerceIn(LevelModel.MIN_LEVEL, LevelModel.MAX_LEVEL)).apply()
    }

    fun loadProgress(): ProgressState {
        val json = prefs.getString(KEY_PROGRESS, null) ?: return ProgressState()
        return ProgressJson.fromJson(JSONObject(json))
    }

    fun saveProgress(state: ProgressState) {
        prefs.edit().putString(KEY_PROGRESS, ProgressJson.toJson(state).toString()).apply()
    }

    /** 各模块难度档（缺省 1）。 */
    fun loadTiers(): Map<StudyModule, Int> {
        val json = prefs.getString(KEY_TIERS, null) ?: return emptyMap()
        val obj = JSONObject(json)
        val result = mutableMapOf<StudyModule, Int>()
        for (module in StudyModule.values()) {
            if (obj.has(module.name)) result[module] = obj.getInt(module.name)
        }
        return result
    }

    fun saveTiers(tiers: Map<StudyModule, Int>) {
        val obj = JSONObject()
        for ((m, t) in tiers) obj.put(m.name, t)
        prefs.edit().putString(KEY_TIERS, obj.toString()).apply()
    }

    /** 每日时间预算（分钟）。 */
    fun loadBudget(): Int = prefs.getInt(KEY_BUDGET, 30)

    fun saveBudget(minutes: Int) {
        prefs.edit().putInt(KEY_BUDGET, minutes.coerceIn(10, 120)).apply()
    }

    /** 生成配方的日期（epochDay），用于每日只生成一次缓存。 */
    fun loadRecipeDay(): Long = prefs.getLong(KEY_RECIPE_DAY, -1)
    fun loadRecipeSummary(): String = prefs.getString(KEY_RECIPE_SUMMARY, "") ?: ""
    fun saveRecipe(epochDay: Long, summary: String) {
        prefs.edit().putLong(KEY_RECIPE_DAY, epochDay).putString(KEY_RECIPE_SUMMARY, summary).apply()
    }

    private companion object {
        const val KEY_LEVEL = "level"
        const val KEY_PROGRESS = "progress"
        const val KEY_TIERS = "tiers"
        const val KEY_BUDGET = "budget"
        const val KEY_RECIPE_DAY = "recipe_day"
        const val KEY_RECIPE_SUMMARY = "recipe_summary"
    }
}

/** ProgressState 的 JSON 编解码（纯函数，可单测）。 */
object ProgressJson {

    fun toJson(state: ProgressState): JSONObject {
        val obj = JSONObject()
        val answers = JSONObject()
        for ((m, list) in state.recentAnswers) {
            val arr = org.json.JSONArray()
            for (v in list) arr.put(if (v) 1 else 0)
            answers.put(m.name, arr)
        }
        obj.put("answers", answers)
        val queue = JSONObject()
        for ((day, n) in state.reviewQueue) queue.put(day.toString(), n)
        obj.put("queue", queue)
        val games = org.json.JSONArray()
        for (v in state.recentGames) games.put(v)
        obj.put("games", games)
        obj.put("lastLevelChangeDay", state.lastLevelChangeDay)
        obj.put("lastLevelChangeDir", state.lastLevelChangeDir)
        return obj
    }

    fun fromJson(obj: JSONObject): ProgressState {
        val answers = mutableMapOf<StudyModule, List<Boolean>>()
        val answersObj = obj.optJSONObject("answers") ?: JSONObject()
        for (m in StudyModule.values()) {
            if (answersObj.has(m.name)) {
                val arr = answersObj.getJSONArray(m.name)
                answers[m] = (0 until arr.length()).map { arr.getInt(it) == 1 }
            }
        }
        val queue = mutableMapOf<Long, Int>()
        val queueObj = obj.optJSONObject("queue") ?: JSONObject()
        for (key in queueObj.keys()) queue[key.toLong()] = queueObj.getInt(key)
        val games = mutableListOf<Double>()
        val gamesArr = obj.optJSONArray("games") ?: org.json.JSONArray()
        for (i in 0 until gamesArr.length()) games.add(gamesArr.getDouble(i))
        return ProgressState(
            recentAnswers = answers,
            reviewQueue = queue,
            recentGames = games,
            lastLevelChangeDay = obj.optLong("lastLevelChangeDay", -1),
            lastLevelChangeDir = obj.optInt("lastLevelChangeDir", 0),
        )
    }
}
