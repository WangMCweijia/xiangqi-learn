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

    /**
     * 修改等级并把这次变化写进棋力时间线。
     *
     * 所有改等级的地方（测评 / 自报 / 每日自动校准）都应该走这里，
     * 否则用户在"棋力变化记录"里看不到这次变化，等级变成无来源的数字。
     *
     * @return 追加记录后的进度状态（调用方继续在这个 state 上做记录再保存）
     */
    fun recordLevel(
        level: Int,
        epochDay: Long,
        source: String,
        note: String = "",
    ): ProgressState {
        val previous = loadLevel()
        val target = level.coerceIn(LevelModel.MIN_LEVEL, LevelModel.MAX_LEVEL)
        if (previous == target) return loadProgress()
        saveLevel(target)
        val state = loadProgress()
        val updated = ProgressTracker.noteLevelHistory(state, epochDay, previous, target, source, note)
        saveProgress(updated)
        return updated
    }

    /** 已写入的课程表版本（0 = 老版本用户，尚未迁移）。 */
    fun loadCurriculumVersion(): Int = prefs.getInt(KEY_CURRICULUM_VERSION, 0)

    fun saveCurriculumVersion(version: Int) {
        prefs.edit().putInt(KEY_CURRICULUM_VERSION, version).apply()
    }

    /** 老用户定位验证已通过的等级（0 = 未验证）。 */
    fun loadVerifiedLevel(): Int = prefs.getInt(KEY_VERIFIED_LEVEL, 0)

    fun saveVerifiedLevel(level: Int) {
        prefs.edit().putInt(KEY_VERIFIED_LEVEL, level.coerceIn(0, LevelModel.MAX_LEVEL)).apply()
    }

    /** 人工校正的技能标签：puzzleId → 技能 ID 列表（优先于自动归类）。 */
    fun loadSkillOverrides(): Map<String, List<String>> {
        val json = prefs.getString(KEY_SKILL_OVERRIDES, null) ?: return emptyMap()
        return try {
            val obj = JSONObject(json)
            val result = mutableMapOf<String, List<String>>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val id = keys.next()
                val arr = obj.optJSONArray(id) ?: continue
                result[id] = (0 until arr.length()).mapNotNull { arr.optString(it, "").takeIf { s -> s.isNotEmpty() } }
            }
            result
        } catch (e: Exception) {
            emptyMap()
        }
    }

    fun saveSkillOverrides(overrides: Map<String, List<String>>) {
        val obj = JSONObject()
        for ((id, skills) in overrides) {
            val arr = org.json.JSONArray()
            skills.forEach { arr.put(it) }
            obj.put(id, arr)
        }
        prefs.edit().putString(KEY_SKILL_OVERRIDES, obj.toString()).apply()
    }

    fun loadProgress(): ProgressState {
        val json = prefs.getString(KEY_PROGRESS, null) ?: return ProgressState()
        val state = ProgressJson.fromJson(JSONObject(json))
        // 老版本用户已经有等级、但没有历史记录：补一条"历史等级"作为起点，
        // 否则「棋力变化记录」对他们永远是空的。
        val level = loadLevel()
        if (state.levelHistory.isEmpty() && level > 0) {
            return ProgressTracker.noteLevelHistory(
                state,
                java.time.LocalDate.now().toEpochDay(),
                previous = 0,
                level = level,
                source = "历史等级（升级后补记）",
                note = "升级前已定级",
            )
        }
        return state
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

    /** 最近一次等级复核的日期（epochDay），同一天只复核一次。 */
    fun loadLevelReviewDay(): Long = prefs.getLong(KEY_LEVEL_REVIEW_DAY, -1)

    fun saveLevelReviewDay(day: Long) {
        prefs.edit().putLong(KEY_LEVEL_REVIEW_DAY, day).apply()
    }

    /** 生成配方的日期（epochDay），用于每日只生成一次缓存。 */
    fun loadRecipeDay(): Long = prefs.getLong(KEY_RECIPE_DAY, -1)

    /** 生成该配方时使用的预算；预算改动后当日缓存必须失效。 */
    fun loadRecipeBudget(): Int = prefs.getInt(KEY_RECIPE_BUDGET, -1)

    /** 读取整份结构化配方（含各模块题量），日期不匹配或解析失败返回 null。 */
    fun loadRecipe(epochDay: Long): DailyRecipe? {
        if (loadRecipeDay() != epochDay) return null
        // 旧版本生成的配方题量与当前算法不一致，升级后直接作废，避免页面数字对不上。
        if (prefs.getInt(KEY_RECIPE_VERSION, 0) != RECIPE_VERSION) return null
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
            .putInt(KEY_RECIPE_VERSION, RECIPE_VERSION)
            .apply()
    }

    /**
     * 今日队列各步骤已完成量：键为 focus / secondary:&lt;skillId&gt; / play。
     * 只有从今日队列开练的答题才记在这里，自由加练记在 [loadFreeDone]。
     */
    fun loadPlanDone(epochDay: Long): Map<String, Int> {
        if (prefs.getLong(KEY_PLAN_DONE_DAY, -1) != epochDay) return emptyMap()
        val json = prefs.getString(KEY_PLAN_DONE, null) ?: return emptyMap()
        return try {
            val obj = JSONObject(json)
            val result = mutableMapOf<String, Int>()
            obj.keys().forEach { key -> result[key] = obj.getInt(key) }
            result
        } catch (e: Exception) {
            emptyMap()
        }
    }

    fun addPlanDone(epochDay: Long, key: String, count: Int) {
        if (count <= 0 || key.isEmpty()) return
        val current = loadPlanDone(epochDay).toMutableMap()
        current[key] = (current[key] ?: 0) + count
        val obj = JSONObject()
        for ((k, n) in current) obj.put(k, n)
        prefs.edit()
            .putLong(KEY_PLAN_DONE_DAY, epochDay)
            .putString(KEY_PLAN_DONE, obj.toString())
            .apply()
    }

    /** 队列内答对数：方案通过率只看队列答题，自由加练不参与。 */
    fun loadPlanCorrect(epochDay: Long): Map<String, Int> {
        if (prefs.getLong(KEY_PLAN_CORRECT_DAY, -1) != epochDay) return emptyMap()
        val json = prefs.getString(KEY_PLAN_CORRECT, null) ?: return emptyMap()
        return try {
            val obj = JSONObject(json)
            val result = mutableMapOf<String, Int>()
            obj.keys().forEach { key -> result[key] = obj.getInt(key) }
            result
        } catch (e: Exception) {
            emptyMap()
        }
    }

    fun addPlanCorrect(epochDay: Long, key: String, correct: Boolean) {
        if (key.isEmpty()) return
        val current = loadPlanCorrect(epochDay).toMutableMap()
        // 答错也要落一条记录，否则「练了但全错」会被误判成「没记录」。
        current[key] = (current[key] ?: 0) + if (correct) 1 else 0
        val obj = JSONObject()
        for ((k, n) in current) obj.put(k, n)
        prefs.edit()
            .putLong(KEY_PLAN_CORRECT_DAY, epochDay)
            .putString(KEY_PLAN_CORRECT, obj.toString())
            .apply()
    }

    /**
     * 当天锁定的队列构成：同一天里学习中心与今日训练必须看到同一批技能。
     * 换天或换级后自动失效，返回 null 表示今天还没生成过队列。
     */
    fun loadPlanLock(epochDay: Long, level: Int): PlanLock? {
        if (prefs.getLong(KEY_PLAN_LOCK_DAY, -1) != epochDay) return null
        if (prefs.getInt(KEY_PLAN_LOCK_LEVEL, -1) != level) return null
        val json = prefs.getString(KEY_PLAN_LOCK, null) ?: return null
        return try {
            val obj = JSONObject(json)
            val focusId = obj.optString("focus", "").takeIf { it.isNotEmpty() }
            val arr = obj.optJSONArray("secondary") ?: org.json.JSONArray()
            PlanLock(
                focusId = focusId,
                secondaryIds = (0 until arr.length())
                    .mapNotNull { arr.optString(it, "").takeIf { id -> id.isNotEmpty() } },
                focusTarget = obj.optInt("target", 0),
            )
        } catch (e: Exception) {
            null
        }
    }

    fun savePlanLock(epochDay: Long, level: Int, lock: PlanLock) {
        val obj = JSONObject()
        lock.focusId?.let { obj.put("focus", it) }
        val arr = org.json.JSONArray()
        lock.secondaryIds.forEach { arr.put(it) }
        obj.put("secondary", arr)
        obj.put("target", lock.focusTarget)
        prefs.edit()
            .putLong(KEY_PLAN_LOCK_DAY, epochDay)
            .putInt(KEY_PLAN_LOCK_LEVEL, level)
            .putString(KEY_PLAN_LOCK, obj.toString())
            .apply()
    }

    /** 今日自由加练量：不计入今日方案，只在页面上单列显示。 */
    fun loadFreeDone(epochDay: Long): Map<StudyModule, Int> {
        if (prefs.getLong(KEY_FREE_DONE_DAY, -1) != epochDay) return emptyMap()
        val json = prefs.getString(KEY_FREE_DONE, null) ?: return emptyMap()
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

    fun addFreeDone(epochDay: Long, module: StudyModule, count: Int) {
        if (count <= 0) return
        val current = loadFreeDone(epochDay).toMutableMap()
        current[module] = (current[module] ?: 0) + count
        val obj = JSONObject()
        for ((m, n) in current) obj.put(m.name, n)
        prefs.edit()
            .putLong(KEY_FREE_DONE_DAY, epochDay)
            .putString(KEY_FREE_DONE, obj.toString())
            .apply()
    }

    /**
     * 最近出过的题：puzzleId → 最近出现日（epochDay）。
     * 抽题时用它避开 10 天内做过的题；只存最近 60 天，避免无限膨胀。
     */
    fun loadRecentPuzzles(): Map<String, Long> {
        val json = prefs.getString(KEY_RECENT_PUZZLES, null) ?: return emptyMap()
        return try {
            val obj = JSONObject(json)
            val result = mutableMapOf<String, Long>()
            obj.keys().forEach { id -> result[id] = obj.getLong(id) }
            result
        } catch (e: Exception) {
            emptyMap()
        }
    }

    fun notePuzzlesShown(puzzleIds: Iterable<String>, epochDay: Long) {
        val ids = puzzleIds.filter { it.isNotEmpty() }.toList()
        if (ids.isEmpty()) return
        val cutoff = epochDay - 60
        val current = loadRecentPuzzles().filterValues { it >= cutoff }.toMutableMap()
        for (id in ids) current[id] = epochDay
        // 上限 6000 条：超出时先丢最久没出的。
        val trimmed = current.entries.sortedByDescending { it.value }.take(6000)
        val obj = JSONObject()
        for ((id, day) in trimmed) obj.put(id, day)
        prefs.edit().putString(KEY_RECENT_PUZZLES, obj.toString()).apply()
    }

    /** 最近 14 天的主攻记录：epochDay → skillId。 */
    fun loadFocusHistory(): Map<Long, String> {
        val json = prefs.getString(KEY_FOCUS_HISTORY, null) ?: return emptyMap()
        return try {
            val obj = JSONObject(json)
            val result = mutableMapOf<Long, String>()
            obj.keys().forEach { day -> result[day.toLong()] = obj.getString(day) }
            result
        } catch (e: Exception) {
            emptyMap()
        }
    }

    fun noteFocusDay(epochDay: Long, skillId: String?) {
        if (skillId.isNullOrEmpty()) return
        val cutoff = epochDay - 14
        val current = loadFocusHistory().filterKeys { it >= cutoff }.toMutableMap()
        current[epochDay] = skillId
        val obj = JSONObject()
        for ((day, id) in current) obj.put(day.toString(), id)
        prefs.edit().putString(KEY_FOCUS_HISTORY, obj.toString()).apply()
    }

    /**
     * 连续两天主攻同一技能时，今天优先换一个——避免同一小池子被反复抽。
     * 只在前两天是同一个技能时返回它；其余情况返回 null。
     */
    fun focusToRotate(today: Long): String? {
        val history = loadFocusHistory()
        val yesterday = history[today - 1] ?: return null
        val before = history[today - 2] ?: return null
        return if (yesterday == before) yesterday else null
    }

    private companion object {
        const val KEY_LEVEL = "level"
        const val KEY_PROGRESS = "progress"
        const val KEY_TIERS = "tiers"
        const val KEY_BUDGET = "budget"
        const val KEY_RECIPE_DAY = "recipe_day"
        const val KEY_RECIPE_BUDGET = "recipe_budget"
        const val KEY_RECIPE_VERSION = "recipe_version"
        /** 配方结构/题量算法变更时 +1，旧缓存自动失效。 */
        const val RECIPE_VERSION = 2
        const val KEY_RECIPE_JSON = "recipe_json"
        const val KEY_PLAN_DONE_DAY = "plan_done_day"
        const val KEY_PLAN_DONE = "plan_done"
        const val KEY_PLAN_CORRECT_DAY = "plan_correct_day"
        const val KEY_PLAN_CORRECT = "plan_correct"
        const val KEY_PLAN_LOCK_DAY = "plan_lock_day"
        const val KEY_PLAN_LOCK_LEVEL = "plan_lock_level"
        const val KEY_PLAN_LOCK = "plan_lock"
        const val KEY_FREE_DONE_DAY = "free_done_day"
        const val KEY_FREE_DONE = "free_done"
        const val KEY_CURRICULUM_VERSION = "curriculum_version"
        const val KEY_VERIFIED_LEVEL = "verified_level"
        const val KEY_SKILL_OVERRIDES = "skill_overrides"
        const val KEY_LEVEL_REVIEW_DAY = "level_review_day"
        const val KEY_RECENT_PUZZLES = "recent_puzzles"
        const val KEY_FOCUS_HISTORY = "focus_history"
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
        val skills = JSONObject()
        for ((skillId, log) in state.skills) {
            val entry = JSONObject()
            val recent = org.json.JSONArray()
            for (v in log.recent) recent.put(if (v) 1 else 0)
            entry.put("recent", recent)
            val days = org.json.JSONArray()
            for (d in log.days) days.put(d)
            entry.put("days", days)
            skills.put(skillId, entry)
        }
        obj.put("skills", skills)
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
        val levelHistory = org.json.JSONArray()
        for (change in state.levelHistory) {
            val entry = JSONObject()
            entry.put("day", change.day)
            entry.put("level", change.level)
            entry.put("prev", change.previous)
            entry.put("source", change.source)
            entry.put("note", change.note)
            levelHistory.put(entry)
        }
        obj.put("levelHistory", levelHistory)
        val daily = org.json.JSONArray()
        for (stat in state.dailyLog) {
            val entry = JSONObject()
            entry.put("day", stat.day)
            entry.put("answered", stat.answered)
            entry.put("correct", stat.correct)
            entry.put("games", stat.games)
            entry.put("score", stat.score)
            entry.put("modules", dayCountJson(stat.modules))
            entry.put("skillCounts", dayCountJson(stat.skills))
            daily.put(entry)
        }
        obj.put("daily", daily)
        val gameRecords = org.json.JSONArray()
        for (record in state.gameRecords) {
            val entry = JSONObject()
            entry.put("day", record.day)
            entry.put("result", record.result)
            entry.put("tier", record.opponentTier)
            entry.put("oppLevel", record.opponentLevel)
            entry.put("userLevel", record.userLevel)
            entry.put("moves", record.moves)
            entry.put("fen", record.finalFen)
            entry.put("opening", record.openingLoss)
            entry.put("middlegame", record.middlegameLoss)
            entry.put("endgame", record.endgameLoss)
            entry.put("mistakes", record.mistakes)
            entry.put("blunders", record.blunders)
            entry.put("missedMate", record.missedMate)
            entry.put("conversion", record.conversionFailure)
            gameRecords.put(entry)
        }
        obj.put("gameRecords", gameRecords)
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
        // 旧版本没有 skills 字段：留空即可，老用户的错题与棋力记录照旧。
        val skills = mutableMapOf<String, SkillLog>()
        val skillsObj = obj.optJSONObject("skills")
        if (skillsObj != null) {
            val keys = skillsObj.keys()
            while (keys.hasNext()) {
                val skillId = keys.next()
                val entry = skillsObj.optJSONObject(skillId) ?: continue
                val recentArr = entry.optJSONArray("recent") ?: org.json.JSONArray()
                val recent = (0 until recentArr.length()).map { recentArr.getInt(it) == 1 }
                val daysArr = entry.optJSONArray("days") ?: org.json.JSONArray()
                val days = (0 until daysArr.length()).map { daysArr.getLong(it) }
                skills[skillId] = SkillLog(recent, days)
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

        val levelHistory = mutableListOf<LevelChange>()
        val historyArr = obj.optJSONArray("levelHistory")
        if (historyArr != null) {
            for (i in 0 until historyArr.length()) {
                val entry = historyArr.optJSONObject(i) ?: continue
                val level = entry.optInt("level", 0)
                if (level <= 0) continue
                levelHistory.add(
                    LevelChange(
                        day = entry.optLong("day", 0),
                        level = level,
                        previous = entry.optInt("prev", 0),
                        source = entry.optString("source", ""),
                        note = entry.optString("note", ""),
                    )
                )
            }
        }

        val dailyLog = mutableListOf<DailyStat>()
        val dailyArr = obj.optJSONArray("daily")
        if (dailyArr != null) {
            for (i in 0 until dailyArr.length()) {
                val entry = dailyArr.optJSONObject(i) ?: continue
                dailyLog.add(
                    DailyStat(
                        day = entry.optLong("day", 0),
                        answered = entry.optInt("answered", 0),
                        correct = entry.optInt("correct", 0),
                        games = entry.optInt("games", 0),
                        score = entry.optDouble("score", 0.0),
                        // 旧版本没有逐模块 / 逐技能统计：留空即可，历史总量照旧。
                        modules = readDayCounts(entry.optJSONObject("modules")),
                        skills = readDayCounts(entry.optJSONObject("skillCounts")),
                    )
                )
            }
        }

        val gameRecords = mutableListOf<GameRecord>()
        val recordArr = obj.optJSONArray("gameRecords")
        if (recordArr != null) {
            for (i in 0 until recordArr.length()) {
                val entry = recordArr.optJSONObject(i) ?: continue
                gameRecords.add(
                    GameRecord(
                        day = entry.optLong("day", 0),
                        result = entry.optDouble("result", 0.0),
                        opponentTier = entry.optString("tier", ""),
                        opponentLevel = entry.optInt("oppLevel", 0),
                        userLevel = entry.optInt("userLevel", 0),
                        moves = entry.optInt("moves", 0),
                        finalFen = entry.optString("fen", ""),
                        openingLoss = entry.optDouble("opening", 0.0),
                        middlegameLoss = entry.optDouble("middlegame", 0.0),
                        endgameLoss = entry.optDouble("endgame", 0.0),
                        mistakes = entry.optInt("mistakes", 0),
                        blunders = entry.optInt("blunders", 0),
                        missedMate = entry.optBoolean("missedMate", false),
                        conversionFailure = entry.optBoolean("conversion", false),
                    )
                )
            }
        }

        return ProgressState(
            recentAnswers = answers,
            skills = skills,
            reviewQueue = queue,
            wrongBook = wrongBook,
            recentGames = games,
            gameRecords = gameRecords,
            levelHistory = levelHistory,
            dailyLog = dailyLog,
            lastLevelChangeDay = obj.optLong("lastLevelChangeDay", -1),
            lastLevelChangeDir = obj.optInt("lastLevelChangeDir", 0),
        )
    }

    private fun dayCountJson(counts: Map<String, DayCount>): JSONObject {
        val obj = JSONObject()
        for ((key, value) in counts) {
            val entry = JSONObject()
            entry.put("a", value.answered)
            entry.put("c", value.correct)
            obj.put(key, entry)
        }
        return obj
    }

    private fun readDayCounts(obj: JSONObject?): Map<String, DayCount> {
        if (obj == null) return emptyMap()
        val result = mutableMapOf<String, DayCount>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val entry = obj.optJSONObject(key) ?: continue
            result[key] = DayCount(entry.optInt("a", 0), entry.optInt("c", 0))
        }
        return result
    }
}

/** DailyRecipe 的 JSON 编解码：落盘完整任务表，训练入口才能按配方题量执行。 */
object RecipeJson {

    fun toJson(recipe: DailyRecipe): JSONObject {
        val obj = JSONObject()
        obj.put("level", recipe.level)
        obj.put("summary", recipe.summary)
        obj.put("trend", recipe.trend.name)
        recipe.focusSkillId?.let { obj.put("focusSkillId", it) }
        obj.put("focusLabel", recipe.focusLabel)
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
            trend = try {
                TrainingTrend.valueOf(obj.optString("trend", TrainingTrend.UNKNOWN.name))
            } catch (e: IllegalArgumentException) {
                TrainingTrend.UNKNOWN
            },
            focusSkillId = obj.optString("focusSkillId", "").takeIf { it.isNotEmpty() },
            focusLabel = obj.optString("focusLabel", ""),
        )
    }
}
