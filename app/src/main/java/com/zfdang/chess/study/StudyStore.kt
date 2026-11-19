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

    /** 生成该配方时使用的预算；预算改动后当日缓存必须失效。 */
    fun loadRecipeBudget(): Int = prefs.getInt(KEY_RECIPE_BUDGET, -1)

    /** 读取整份结构化配方（含各模块题量），日期不匹配或解析失败返回 null。 */
    fun loadRecipe(epochDay: Long): DailyRecipe? {
        if (loadRecipeDay() != epochDay) return null
        val json = prefs.getString(KEY_RECIPE_JSON, null) ?: return null
        return try {
            RecipeJson.fromJson(JSONObject(json))
        } catch (e: Exception) {
            null // 旧版本或损坏数据：当作没有缓存，重新生成即可
        }
    }

    fun saveRecipe(epochDay: Long, recipe: DailyRecipe, budgetMinutes: Int) {
        prefs.edit()
            .putLong(KEY_RECIPE_DAY, epochDay)
            .putString(KEY_RECIPE_JSON, RecipeJson.toJson(recipe).toString())
            .putInt(KEY_RECIPE_BUDGET, budgetMinutes)
            .apply()
    }

    /** 当日各模块已完成的题量（结算回写，用于 Hub 显示 8/8）。 */
    fun loadRecipeDone(epochDay: Long): Map<StudyModule, Int> {
        if (prefs.getLong(KEY_RECIPE_DONE_DAY, -1) != epochDay) return emptyMap()
        val json = prefs.getString(KEY_RECIPE_DONE, null) ?: return emptyMap()
        return try {
            val obj = JSONObject(json)
            val result = mutableMapOf<StudyModule, Int>()
            for (m in StudyModule.values()) {
                if (obj.has(m.name)) result[m] = obj.getInt(m.name)
            }
            result
        } catch (e: Exception) {
            emptyMap()
        }
    }

    fun addRecipeDone(epochDay: Long, module: StudyModule, count: Int) {
        if (count <= 0) return
        val current = loadRecipeDone(epochDay).toMutableMap()
        current[module] = (current[module] ?: 0) + count
        val obj = JSONObject()
        for ((m, n) in current) obj.put(m.name, n)
        prefs.edit()
            .putLong(KEY_RECIPE_DONE_DAY, epochDay)
            .putString(KEY_RECIPE_DONE, obj.toString())
            .apply()
    }

    private companion object {
        const val KEY_LEVEL = "level"
        const val KEY_PROGRESS = "progress"
        const val KEY_TIERS = "tiers"
        const val KEY_BUDGET = "budget"
        const val KEY_RECIPE_DAY = "recipe_day"
        const val KEY_RECIPE_BUDGET = "recipe_budget"
        const val KEY_RECIPE_JSON = "recipe_json"
        const val KEY_RECIPE_DONE_DAY = "recipe_done_day"
        const val KEY_RECIPE_DONE = "recipe_done"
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
        val queue = org.json.JSONArray()
        for (item in state.reviewQueue) {
            val entry = JSONObject()
            entry.put("id", item.puzzleId)
            entry.put("due", item.dueDay)
            entry.put("stage", item.stage)
            entry.put("module", item.module.name)
            queue.put(entry)
        }
        obj.put("review", queue)
        val wrong = org.json.JSONArray()
        for (item in state.wrongBook) {
            val entry = JSONObject()
            entry.put("id", item.puzzleId)
            entry.put("module", item.module.name)
            entry.put("count", item.wrongCount)
            entry.put("last", item.lastWrongDay)
            wrong.put(entry)
        }
        obj.put("wrong", wrong)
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
        val queue = mutableListOf<ReviewItem>()
        val queueArr = obj.optJSONArray("review")
        if (queueArr != null) {
            for (i in 0 until queueArr.length()) {
                val entry = queueArr.optJSONObject(i) ?: continue
                val id = entry.optString("id", "")
                if (id.isEmpty()) continue
                // 旧版本没有 module 字段：按杀法处理（历史错题几乎都来自杀法训练）
                val module = try {
                    StudyModule.valueOf(entry.optString("module", StudyModule.MATE.name))
                } catch (e: IllegalArgumentException) {
                    StudyModule.MATE
                }
                queue.add(
                    ReviewItem(
                        puzzleId = id,
                        dueDay = entry.optLong("due", 0),
                        stage = entry.optInt("stage", 0),
                        module = module,
                    )
                )
            }
        } // 旧版 "queue" 只存数量不存题号，无法还原，直接丢弃

        // 长期易错账本。旧版本没有这个字段：用现有错题队列补一份初始记录，
        // 不然升级后所有历史错题的"错误次数"都会从 1 重新开始。
        val wrongBook = mutableListOf<WrongItem>()
        val wrongArr = obj.optJSONArray("wrong")
        if (wrongArr != null) {
            for (i in 0 until wrongArr.length()) {
                val entry = wrongArr.optJSONObject(i) ?: continue
                val id = entry.optString("id", "")
                if (id.isEmpty()) continue
                val module = try {
                    StudyModule.valueOf(entry.optString("module", StudyModule.MATE.name))
                } catch (e: IllegalArgumentException) {
                    StudyModule.MATE
                }
                wrongBook.add(
                    WrongItem(
                        puzzleId = id,
                        module = module,
                        wrongCount = entry.optInt("count", 1).coerceAtLeast(1),
                        lastWrongDay = entry.optLong("last", 0),
                    )
                )
            }
        } else {
            for (item in queue) {
                wrongBook.add(WrongItem(item.puzzleId, item.module, 1, item.dueDay - 1))
            }
        }

        val games = mutableListOf<Double>()
        val gamesArr = obj.optJSONArray("games") ?: org.json.JSONArray()
        for (i in 0 until gamesArr.length()) games.add(gamesArr.getDouble(i))
        return ProgressState(
            recentAnswers = answers,
            reviewQueue = queue,
            wrongBook = wrongBook,
            recentGames = games,
            lastLevelChangeDay = obj.optLong("lastLevelChangeDay", -1),
            lastLevelChangeDir = obj.optInt("lastLevelChangeDir", 0),
        )
    }
}

/** DailyRecipe 的 JSON 编解码：落盘完整任务表，训练入口才能按配方题量执行。 */
object RecipeJson {

    fun toJson(recipe: DailyRecipe): JSONObject {
        val obj = JSONObject()
        obj.put("level", recipe.level)
        obj.put("summary", recipe.summary)
        val tasks = org.json.JSONArray()
        for (task in recipe.tasks) {
            val item = JSONObject()
            item.put("module", task.module.name)
            item.put("minutes", task.minutes)
            item.put("items", task.items)
            item.put("tier", task.tier)
            item.put("reason", task.reason)
            tasks.put(item)
        }
        obj.put("tasks", tasks)
        return obj
    }

    fun fromJson(obj: JSONObject): DailyRecipe {
        val tasks = mutableListOf<StudyTask>()
        val arr = obj.optJSONArray("tasks") ?: org.json.JSONArray()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val module = try {
                StudyModule.valueOf(item.optString("module"))
            } catch (e: IllegalArgumentException) {
                continue // 枚举值变更时跳过旧任务，不让整份配方失效
            }
            tasks.add(
                StudyTask(
                    module = module,
                    minutes = item.optInt("minutes", 0),
                    items = item.optInt("items", 0),
                    tier = item.optInt("tier", 1),
                    reason = item.optString("reason", ""),
                )
            )
        }
        return DailyRecipe(
            tasks = tasks,
            level = obj.optInt("level", 0),
            summary = obj.optString("summary", ""),
        )
    }
}
