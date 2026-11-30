package com.zfdang.chess.views

import android.annotation.SuppressLint
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import androidx.appcompat.content.res.AppCompatResources
import com.zfdang.chess.controllers.GameController
import com.zfdang.chess.R
import com.zfdang.chess.SoundPlayer
import com.zfdang.chess.controllers.ControllerListener
import com.zfdang.chess.gamelogic.GameStatus
import com.zfdang.chess.gamelogic.Piece
import com.zfdang.chess.gamelogic.Position
import com.zfdang.chess.study.Curriculum
import com.zfdang.chess.study.Puzzle
import com.zfdang.chess.study.PuzzleBank
import com.zfdang.chess.study.PuzzleJudge
import com.zfdang.chess.study.ProgressTracker
import com.zfdang.chess.study.RecipeEngine
import com.zfdang.chess.study.ReviewCoach
import com.zfdang.chess.study.SkillAttribution
import com.zfdang.chess.study.StudyModule
import com.zfdang.chess.study.StudySession
import com.zfdang.chess.study.StudyStore
import com.zfdang.chess.views.ChessView
import java.time.LocalDate

/**
 * 解题界面：摆出题库局面，攻方（红）找正解着法。
 *
 * 交互：走对 → 自动播放防守着 → 继续；走错 → 提示后自动悔棋重试；
 * 完成一题 → 弹结果，进入下一题；整场结束 → 回调（测评计分 / 训练记进度）。
 *
 * 判定分两条路：
 * 1. 快速路：着法与题库正解一致，或这步直接把对方将死/困毙 → 立即通过，不惊动引擎；
 * 2. 核验路：着法与正解不同，就先让引擎确认"红方是否仍能强制成杀"，确认了才通过，
 *    之后的防守改由引擎出最顽强应着（engineDriven）。杀法题普遍多解，
 *    只按正解字串比对会把人走了同样能杀的另一步判成错误。
 */
class PuzzleActivity : AppCompatActivity(), View.OnTouchListener, ControllerListener, View.OnClickListener {

    private lateinit var chessLayout: FrameLayout
    private lateinit var chessView: ChessView
    private lateinit var controller: GameController
    private lateinit var soundPlayer: SoundPlayer
    private val handler = Handler(Looper.getMainLooper())

    private lateinit var titleView: TextView
    private lateinit var statusView: TextView
    private lateinit var hintButton: Button
    private lateinit var revealButton: Button
    private lateinit var nextButton: Button

    private lateinit var puzzle: Puzzle
    /**
     * 当前正在执行的着法线。默认是题库正解；用户走了题库自带备选线里的着法时，
     * 切换到那条完整备选线，后续防守也按它播，不必逐步惊动引擎。
     */
    private var activeLine: List<String> = emptyList()
    /** 已播完 solution 的着法数（奇数为攻方、偶数为防守方）。 */
    private var solutionIdx = 0
    private var solved = false
    private var usedHint = false
    private var revealed = false
    private var finished = false
    /** 本题用户走过的错误着法（UCCI），用于分级复盘"关键错误"一行。 */
    private val wrongMoves = mutableListOf<String>()
    /** 脚本走子（防守播放/答案演示）中，忽略其产生的 MOVE/CHECK 事件。 */
    private var scripted = false
    /** 防守着法排队播放中，禁止用户落子。 */
    private var awaitingDefense = false
    /**
     * 悔棋中：stepBack() 会回调 MOVE 事件，若不屏蔽会被 validateLastMove 当成新的一步再判一次，
     * 造成连环悔棋（用户看到"走对了也一直回退"的根源之一）。
     */
    private var undoing = false
    /** 正在等引擎核验"这步是不是仍然成杀"。期间禁止落子，也防止重复发起。 */
    private var verifying = false
    /**
     * 已进入引擎应招模式：用户走了题库正解之外的着法（引擎确认仍能杀），
     * 之后每一步都由引擎核验 + 引擎出防守着，题库 PV 不再参与判定。
     */
    private var engineDriven = false
    /**
     * 局面代次：换题/看答案重置局面时自增。
     * 延迟任务（防守着法、引擎核验回调）都记着自己那一代，
     * 局面已经换掉就直接作废 —— 否则会在新局面上补一手旧着法。
     */
    private var gen = 0

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_puzzle)

        chessLayout = findViewById(R.id.puzzle_chesslayout)
        titleView = findViewById(R.id.puzzle_title)
        statusView = findViewById(R.id.puzzle_status)
        hintButton = findViewById(R.id.puzzle_hint)
        revealButton = findViewById(R.id.puzzle_reveal)
        nextButton = findViewById(R.id.puzzle_next)
        findViewById<Button>(R.id.puzzle_exit).setOnClickListener(this)
        hintButton.setOnClickListener(this)
        revealButton.setOnClickListener(this)
        nextButton.setOnClickListener(this)
        nextButton.visibility = View.GONE

        controller = GameController(this)
        // 解题界面自己按题库 PV 走子，必须关掉引擎自动对弈（详见 GameController.quietMode）
        controller.setQuietMode(true)
        chessView = ChessView(this, controller)
        chessView.showTurnIndicator = false // 边缘轮次帅图标会与棋子混淆，解题界面隐藏
        chessLayout.addView(chessView)
        chessView.setOnTouchListener(this)
        soundPlayer = SoundPlayer(this, controller)

        // Board square: height follows width at the board aspect ratio.
        chessLayout.post { fitBoard() }

        val current = StudySession.current()
        if (current == null) {
            finish()
            return
        }
        loadPuzzle(current)
    }

    private fun fitBoard() {
        val width = chessLayout.width
        if (width <= 0) return
        val height = width * ChessView.BOARD_HEIGHT / ChessView.BOARD_WIDTH
        chessLayout.layoutParams = chessLayout.layoutParams.also { it.height = height }
    }

    private fun loadPuzzle(p: Puzzle) {
        puzzle = p
        activeLine = p.solution
        solutionIdx = 0
        solved = false
        usedHint = false
        revealed = false
        finished = false
        // 脚本走子/防守播放的残留标志会让新题的棋盘完全点不动（用户报"第二题点不了子"），逐题清零。
        scripted = false
        awaitingDefense = false
        undoing = false
        verifying = false
        engineDriven = false
        wrongMoves.clear()
        gen += 1
        nextButton.visibility = View.GONE
        hintButton.visibility = View.VISIBLE
        revealButton.visibility = View.VISIBLE
        // 测评模式下按钮保持可点、点击时提示原因（禁用态无任何反馈，容易被当成 bug）；
        // 真正的功能拦截在 onClick 里做。
        hintButton.isEnabled = true
        revealButton.isEnabled = true
        val total = StudySession.puzzles.size
        val idx = StudySession.index + 1
        val theme = if (p.theme.isNotBlank()) " · ${p.theme}" else ""
        val moduleLabel = RecipeEngine.label(StudySession.module)
        // 按技能练时标题直接用技能名，避免"练的是马炮收宫、标题却写实用残局"。
        val skillName = StudySession.skillId?.let { id ->
            Curriculum.of(StudyStore(this).loadLevel()).skills.firstOrNull { it.id == id }?.name
        }
        titleView.text = "${skillName ?: moduleLabel} · 第 $idx/$total 题 · ${p.steps} 步杀$theme"
        statusView.text = if (p.theme == PuzzleBank.GAME_FRAGMENT_THEME && p.source.isNotBlank()) {
            "红先，找出实战中的入局着法（${p.source}）"
        } else {
            "红先，找出正解着法完成连杀"
        }
        controller.startFENGame(p.fen)
        android.util.Log.d(
            "PuzzleDebug",
            "load id=${p.id} steps=${p.steps} fen=${p.fen} sol=${p.solution}"
        )
    }

    override fun onTouch(v: View?, event: MotionEvent?): Boolean {
        if (event == null || finished || scripted || awaitingDefense) return false
        if (event.action != MotionEvent.ACTION_UP) return true
        val pos = chessView.getPosByCoord(event.x, event.y) ?: return true
        controller.touchPosition(pos)
        return true
    }

    /** 校验刚走的一步是否与正解一致，并推进解法序列。 */
    private fun validateLastMove() {
        if (undoing) return
        val last = controller.game.history.lastOrNull() ?: return
        // 攻守判定用着法历史的奇偶（红先，第 0 着是攻方），比 solutionIdx 可靠：
        // 一旦改走引擎应招，solutionIdx 与真实局面就不再一一对应了。
        val attackerStep = controller.game.history.size % 2 == 1
        val deliveredMate = attackerStep && controller.game.isGameOver
        // 把对方将死/困毙即算解出：多解、旧题库错解都不会把正确着法判错
        val expected = activeLine.getOrNull(solutionIdx)
        val actual = last.ucciString
        val playedBefore = controller.game.history.dropLast(1).map { it.ucciString }
        val played = playedBefore.joinToString(",") + "," + actual
        android.util.Log.d(
            "PuzzleDebug",
            "validate idx=$solutionIdx attacker=$attackerStep expected=$expected " +
                "actual=$actual over=${controller.game.isGameOver} driven=$engineDriven hist=$played"
        )
        if (!attackerStep) return // 防守着法（题库脚本或引擎出的），无需判定
        // 题库自带备选正解线（离线枚举、verify_alts 校验过）：命中即切换整条线，后续防守照播。
        // 这比运行时引擎核验可靠得多，也避免"另解被直接悔棋"。
        if (!engineDriven && !deliveredMate && expected != actual && playedBefore.size == solutionIdx) {
            val alt = PuzzleJudge.matchAlternative(puzzle.alternatives, solutionIdx, playedBefore, actual)
            if (alt != null) {
                android.util.Log.d("PuzzleDebug", "alt line matched at idx=$solutionIdx move=$actual")
                activeLine = alt
                solutionIdx += 1
                statusView.text = "正确（题库备选解法）！看防守方应对…"
                scheduleDefenseMove()
                return
            }
        }
        when (PuzzleJudge.classify(expected, actual, attackerStep, deliveredMate, engineDriven)) {
            PuzzleJudge.Verdict.ACCEPT -> {
                if (!deliveredMate && !engineDriven && expected != null && expected == actual) {
                    solutionIdx += 1
                    statusView.text = "正确！看防守方应对…"
                    scheduleDefenseMove()
                } else {
                    // 将死即解出：多解、旧题库错解都不会把正确着法判错
                    android.util.Log.d("PuzzleDebug", "solved by mate, move=$actual driven=$engineDriven")
                    onSolved()
                }
            }
            // 与正解不同（或已进入引擎应招）：先问引擎这步是否仍能成杀，别急着判错
            PuzzleJudge.Verdict.ASK_ENGINE -> requestEngineVerdict()
            PuzzleJudge.Verdict.IGNORE -> {}
        }
    }

    /**
     * 请引擎确认"当前局面红方是否仍能强制成杀"。
     * 确认通过 → 进入 [engineDriven]，防守交给引擎；否则按原逻辑判错。
     */
    private fun requestEngineVerdict() {
        statusView.text = "这步不在题库正解里，正在核验是否同样成杀…"
        withEngineVerdict(
            onVerdict = { mating, defense ->
                if (mating) {
                    android.util.Log.d("PuzzleDebug", "engine confirmed mating, defense=$defense")
                    engineDriven = true
                    statusView.text = "这步同样能成杀（引擎已确认），继续收杀"
                    playEngineDefense(defense)
                } else {
                    android.util.Log.d("PuzzleDebug", "engine denied mating, defense=$defense")
                    onWrongMove()
                }
            },
            onFail = { onWrongMove() },
        )
    }

    /**
     * 题库这条防守线走不出来（数据异常）时，改由引擎应招，别让用户卡死在这道题上。
     */
    private fun askEngineDefense() {
        statusView.text = "题库这条防守线走不出来，改由引擎应招…"
        withEngineVerdict(
            onVerdict = { _, defense ->
                engineDriven = true
                if (defense == null || defense.length < 4) {
                    statusView.text = "引擎没给出应对着法，点\"看答案\"继续这一题"
                } else {
                    playEngineDefense(defense)
                }
            },
            onFail = { statusView.text = "题库这道题的防守数据异常，点\"看答案\"继续" },
        )
    }

    /**
     * 发起一次引擎核验，代管 verifying/awaitingDefense 两个标志与看门狗。
     * 引擎不可用或超时（[VERDICT_TIMEOUT_MS]）走 [onFail]，界面不会卡在"核验中"。
     */
    private fun withEngineVerdict(
        onVerdict: (mating: Boolean, defense: String?) -> Unit,
        onFail: () -> Unit,
        attempt: Int = 0,
    ) {
        if (verifying || finished) return
        verifying = true
        awaitingDefense = true
        val myGen = gen
        var handled = false
        val settle: (Boolean, String?) -> Unit = { mating, defense ->
            if (!handled && myGen == gen) {
                handled = true
                verifying = false
                awaitingDefense = false
                if (!isDestroyed && !isFinishing) onVerdict(mating, defense)
            }
        }
        val started = controller.verifyMateForRed { mating, defense -> settle(mating, defense) }
        if (!started) {
            handled = true
            verifying = false
            awaitingDefense = false
            // 引擎冷启动/控制器状态切换期间可能暂时发起不了核验；
            // 先短暂重试，别把"核验还没就绪"直接当成"这步走错了"。
            if (attempt < 2 && myGen == gen && !finished && !isDestroyed && !isFinishing) {
                handler.postDelayed({
                    if (!finished && myGen == gen && !isDestroyed && !isFinishing) {
                        withEngineVerdict(onVerdict, onFail, attempt + 1)
                    }
                }, 200)
                return
            }
            onFail()
            return
        }
        handler.postDelayed({
            if (!handled && myGen == gen) {
                handled = true
                verifying = false
                awaitingDefense = false
                android.util.Log.d("PuzzleDebug", "engine verdict timeout")
                onFail()
            }
        }, VERDICT_TIMEOUT_MS)
    }

    /** 判错后的处理：测评 / 验证卷直接演示答案进下一题，训练悔棋重试。 */
    private fun onWrongMove() {
        if (finished) return
        // 记下这步错误着法：分级复盘只讲"关键错误 + 更好走法"，要有具体着法可说。
        controller.game.history.lastOrNull()?.ucciString?.let { wrong ->
            if (wrongMoves.none { it == wrong }) wrongMoves.add(wrong)
        }
        if (StudySession.mode == StudySession.Mode.PRACTICE) recordMistake()
        if (StudySession.mode != StudySession.Mode.PRACTICE) {
            // 测评 / 定位验证 / 晋级测试：答错一次即判错，演示正解后自动进入下一题
            // （不能无限重试，否则成绩与晋级门槛都失去意义）
            statusView.text = "这步不对。本题记错，演示正解后继续…"
            handler.postDelayed({
                if (!isDestroyed && !isFinishing) {
                    undoOnePly()
                    revealSolution()
                }
            }, 800)
        } else {
            statusView.text = "这一步不对，再想想（已悔棋）"
            handler.postDelayed({
                if (!finished && !isDestroyed) {
                    undoOnePly()
                    statusView.text = "重新找正解着法"
                }
            }, 900)
        }
    }

    /** 犯错回写弱项：练习中走错的每一步都记一次模块失误，四维棋力才看得到真实短板。 */
    private fun recordMistake() {
        try {
            val store = StudyStore(this)
            val state = ProgressTracker.recordAnswer(
                store.loadProgress(),
                StudySession.module,
                false,
                LocalDate.now().toEpochDay(),
                null,
            )
            store.saveProgress(state)
        } catch (e: Exception) {
            android.util.Log.w("PuzzleDebug", "recordMistake failed", e)
        }
    }

    /** 引擎应招模式下的防守着法（引擎给出的最顽强应着）。 */
    private fun playEngineDefense(defense: String?) {
        if (finished) return
        if (controller.game.isGameOver) {
            onSolved()
            return
        }
        if (defense == null || defense.length < 4) {
            statusView.text = "引擎没给出应对着法，点\"看答案\"继续这一题"
            return
        }
        awaitingDefense = true
        val myGen = gen
        handler.postDelayed({
            if (finished || isDestroyed || isFinishing || myGen != gen) return@postDelayed
            val (fx, fy) = PuzzleBank.positionFromUcci(defense)
            val (tx, ty) = PuzzleBank.targetFromUcci(defense)
            val before = controller.game.history.size
            scripted = true
            controller.setWaitForUser(false)
            controller.game.setStartPos(Position(fx, fy))
            controller.game.setEndPos(Position(tx, ty))
            controller.doMoveAndUpdateStatus(null)
            scripted = false
            awaitingDefense = false
            controller.setWaitForUser(true)
            if (controller.game.history.size == before) {
                android.util.Log.d("PuzzleDebug", "engine defense blocked move=$defense")
                statusView.text = "引擎给出的应对走不出来，点\"看答案\"继续"
                return@postDelayed
            }
            statusView.text = "继续找杀着（防守由引擎应招）"
        }, 500)
    }

    /** 悔一步；期间屏蔽 stepBack 自己触发的 MOVE 事件，避免连环悔棋。 */
    private fun undoOnePly() {
        undoing = true
        try {
            controller.stepBack()
        } finally {
            undoing = false
        }
    }

    /** 播放正解中的防守着法。 */
    private fun scheduleDefenseMove() {
        // 已经将死/困毙就不该再播防守（题库尾部常带一步杀后着法）
        if (controller.game.isGameOver) {
            onSolved()
            return
        }
        val defense = activeLine.getOrNull(solutionIdx)
        if (defense == null) {
            // 正解线走完了（正常情况最后一步就是将死，这里只是兜底，避免停在一个走不下去的局面）
            android.util.Log.d("PuzzleDebug", "solution exhausted at idx=$solutionIdx")
            onSolved()
            return
        }
        android.util.Log.d("PuzzleDebug", "defense idx=$solutionIdx move=$defense")
        awaitingDefense = true
        val myGen = gen
        handler.postDelayed({
            if (finished || isDestroyed || isFinishing || myGen != gen) return@postDelayed
            val (fx, fy) = PuzzleBank.positionFromUcci(defense)
            val (tx, ty) = PuzzleBank.targetFromUcci(defense)
            val before = controller.game.history.size
            scripted = true
            controller.setWaitForUser(false)
            controller.game.setStartPos(Position(fx, fy))
            controller.game.setEndPos(Position(tx, ty))
            controller.doMoveAndUpdateStatus(null)
            scripted = false
            awaitingDefense = false
            controller.setWaitForUser(true)
            // 防守着法没落地（PV 与局面/规则不符）时必须停下来说清楚，
            // 否则后续 expected 永远是这条走不出的着法，用户再走什么都判错。
            // 现在引擎在场，直接交给它应招，别让用户只能点"看答案"跳过。
            if (controller.game.history.size == before) {
                android.util.Log.d("PuzzleDebug", "defense blocked at idx=$solutionIdx move=$defense")
                // 核验要求"轮到黑方"，而上面已按红方等待复位过状态，这里改回来
                controller.setWaitForUser(false)
                askEngineDefense()
                return@postDelayed
            }
            solutionIdx += 1
            if (solutionIdx < puzzle.solution.size) {
                statusView.text = "继续找正解着法"
            }
        }, 700)
    }

    private fun onSolved() {
        solved = true
        finished = true
        scripted = false
        awaitingDefense = false
        verifying = false
        StudySession.record(!revealed && !usedHint)
        recordToStore(!revealed && !usedHint)
        statusView.text = if (engineDriven) "解题成功（另解，同样成杀）" else "解题成功！${puzzle.steps} 步连杀"
        showNextOnly(if (StudySession.hasNext()) "下一题" else "完成")
        soundPlayer.checkmate()
        showReviewIfAny()
    }

    /**
     * 分级复盘：只对"干净做对"的训练题显示。
     * 信息量随等级递增：1–2 级两行、3–5 级加战术归类、6+ 级给多候选与变化长度。
     */
    private fun showReviewIfAny() {
        if (StudySession.mode != StudySession.Mode.PRACTICE) return
        val level = StudyStore(this).loadLevel()
        val note = ReviewCoach.review(level, puzzle, wrongMoves, revealed, usedHint) ?: return
        MaterialAlertDialogBuilder(this)
            .setBackground(AppCompatResources.getDrawable(this, R.drawable.ui_dialog_background))
            .setTitle(note.title)
            .setMessage(note.lines.joinToString("\n"))
            .setPositiveButton("继续", null)
            .show()
    }

    /** 一题结束（答对或演示完）后只留「下一题」和「退出」。
     * 提示/看答案此时已无用，四个按钮挤在一行会把文字压成两行。
     */
    private fun showNextOnly(label: String) {
        hintButton.visibility = View.GONE
        revealButton.visibility = View.GONE
        nextButton.visibility = View.VISIBLE
        nextButton.text = label
    }

    /** 训练 / 验证模式下实时记进度；测评模式由 Hub 结算。 */
    private fun recordToStore(correct: Boolean) {
        val mode = StudySession.mode
        if (mode == StudySession.Mode.ASSESSMENT) return
        val store = StudyStore(this)
        val today = LocalDate.now().toEpochDay()
        // 错题重做会话不在这里动队列：结算统一走 settleReview，
        // 否则同一道题会被 recordAnswer 加一次、又被 settleReview 推一次间隔（1 天直接跳到 3 天）。
        val puzzleId = if (StudySession.isReviewSession) null else puzzle.id
        // 带题号：错题本要能记住"哪一道"，而不是只记一个数字。
        // 验证卷按题目自身题材写回模块，免得把残局题算进杀法正确率。
        val module = if (mode == StudySession.Mode.PRACTICE) {
            StudySession.module
        } else {
            PuzzleBank.moduleFor(puzzle)
        }
        var state = ProgressTracker.recordAnswer(
            store.loadProgress(), module, correct, today, puzzleId,
            skillIds = skillIdsFor(puzzle, module),
        )
        // 主攻里夹带的到期错题：答对就按单题毕业，不能等下次错题本才清理，
        // 否则同一批题会天天出现在“继续第 N 步”的开头。
        if (correct && !StudySession.isReviewSession && puzzle.id in StudySession.reviewPuzzleIds) {
            state = ProgressTracker.settleReview(state, today, listOf(puzzle.id to true))
        }
        store.saveProgress(state)
        // 当日的方案完成量按"做完一题记一题"落库：不再依赖回到上一页时补记，
        // 这样中途退出、直接返回学习中心都能看到真实进度。
        // 只有从今日队列开练的题才计入方案；自由加练单独记账，不把方案步骤做满。
        if (mode == StudySession.Mode.PRACTICE) {
            val stepKey = StudySession.planStepKey
            if (stepKey != null) {
                store.addPlanDone(today, stepKey, 1)
                // 队列内答对数单独记：方案通过率只认队列答题，加练不参与。
                store.addPlanCorrect(today, stepKey, correct)
            } else {
                store.addFreeDone(today, module, 1)
            }
        }
    }

    /**
     * 知识点归因：课程页按技能开练时用会话指定的技能，
     * 普通训练按题库标签反查；PLAY 不归技能（实战走 GameRecord 诊断）。
     */
    private fun skillIdsFor(puzzle: Puzzle, module: StudyModule): List<String> {
        StudySession.skillId?.let { return listOf(it) }
        if (module == StudyModule.PLAY) return emptyList()
        val store = StudyStore(this)
        return SkillAttribution.skillsFor(
            puzzle,
            store.loadLevel(),
            module,
            store.loadSkillOverrides(),
        )
    }

    private fun revealSolution() {
        revealed = true
        awaitingDefense = false
        verifying = false
        scripted = false
        // 重置到题目局面再从头演示，避免半途状态错乱。
        gen += 1
        controller.startFENGame(puzzle.fen)
        activeLine = puzzle.solution
        solutionIdx = 0
        playNextSolutionMove()
    }

    private fun playNextSolutionMove() {
        val myGen = gen
        val move = puzzle.solution.getOrNull(solutionIdx)
        if (move == null) {
            finished = true
            scripted = false
            statusView.text = "正解演示完毕"
            recordToStore(false)
            StudySession.record(false)
            showNextOnly(if (StudySession.hasNext()) "下一题" else "完成")
            return
        }
        val (fx, fy) = PuzzleBank.positionFromUcci(move)
        val (tx, ty) = PuzzleBank.targetFromUcci(move)
        val isAttacker = solutionIdx % 2 == 0
        scripted = true
        controller.setWaitForUser(isAttacker)
        controller.game.setStartPos(Position(fx, fy))
        controller.game.setEndPos(Position(tx, ty))
        controller.doMoveAndUpdateStatus(null)
        solutionIdx += 1
        // 已杀完就结束演示：题库尾部常残留一步"杀后着法"，继续播会撞上"已将死，只能悔棋"
        if (controller.game.isGameOver) {
            finished = true
            scripted = false
            statusView.text = "正解演示完毕"
            recordToStore(false)
            StudySession.record(false)
            showNextOnly(if (StudySession.hasNext()) "下一题" else "完成")
            return
        }
        handler.postDelayed({ if (!isDestroyed && !isFinishing && !finished && myGen == gen) playNextSolutionMove() }, 900)
    }

    override fun onClick(v: View?) {
        // 测评 / 定位验证 / 晋级测试都不提供提示与答案，否则成绩没有意义。
        val noHelp = StudySession.mode != StudySession.Mode.PRACTICE
        when (v) {
            hintButton -> {
                if (noHelp) {
                    statusView.text = "测评模式下不提供提示，训练模式可用"
                    return
                }
                if (engineDriven) {
                    // 已改走引擎应招，题库 PV 与当前局面不再对应，给提示只会指错子
                    statusView.text = "这道题已改由引擎应招，提示不可用；可点\"看答案\"看正解"
                    return
                }
                val expected = activeLine.getOrNull(solutionIdx) ?: return
                val (fx, fy) = PuzzleBank.positionFromUcci(expected)
                val piece = controller.game.currentBoard.getPieceByPosition(Position(fx, fy))
                if (!Piece.isValid(piece)) {
                    // 题库这条正解的起点上没有子：数据与局面不自洽，不能假装提示成功，也不计提示
                    statusView.text = "题库这道题的正解数据异常，点\"看答案\"跳过即可"
                    return
                }
                usedHint = true
                controller.setWaitForUser(true)
                controller.game.setStartPos(Position(fx, fy))
                controller.game.setEndPos(null)
                chessView.invalidate()
                statusView.text = "提示：走被高亮圈出的这颗子（已计入提示）"
            }
            revealButton -> {
                if (noHelp) {
                    statusView.text = "测评模式不能看答案"
                    return
                }
                revealSolution()
            }
            nextButton -> onNext()
            findViewById<Button>(R.id.puzzle_exit) -> {
                // 中途退出也把今日错题按已做部分冲抵，并标记结果已消费，
                // 免得下次进学习中心还弹一个"本次小结"讲上一场的旧账。
                settleDueReviews()
                StudySession.resultsConsumed = true
                finish()
            }
        }
    }

    private fun onNext() {
        if (StudySession.hasNext()) {
            loadPuzzle(StudySession.current()!!)
        } else {
            settleDueReviews()
            finish() // Hub 通过 StudySession.results 结算
        }
    }

    /**
     * 错题复习消账。
     *
     * 按题号逐题结算：做对的老题从队列毕业，做错的推进到下一段间隔；
     * 本次没做到的题保持原状。队列里只记题号后，结算才真正对应到"这一道"。
     */
    private fun settleDueReviews() {
        if (StudySession.mode != StudySession.Mode.PRACTICE) return
        // 只有"错题重做"会话才结算错题队列；普通训练靠 recordAnswer 收录新错题。
        if (!StudySession.isReviewSession) return
        if (StudySession.results.isEmpty()) return
        try {
            val store = StudyStore(this)
            val today = LocalDate.now().toEpochDay()
            var state = store.loadProgress()
            // 错题本允许"没到期也重做"，所以这里不再用 dueReviews 卡住；
            // settleReview 只结算本次真正做过的题号，队列里其余条目不动。
            // puzzles 与 results 按完成顺序一一对应：第 n 个结果就是第 n 道题。
            val perPuzzle = StudySession.puzzles.zip(StudySession.results).map { (p, ok) -> p.id to ok }
            state = ProgressTracker.settleReview(state, today, perPuzzle)
            store.saveProgress(state)
        } catch (e: Exception) {
            android.util.Log.w("PuzzleDebug", "settleDueReviews failed", e)
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (::controller.isInitialized) controller.close()
        if (::soundPlayer.isInitialized) soundPlayer.release()
        super.onDestroy()
    }

    // ---------- ControllerListener ----------

    override fun onGameEvent(status: GameStatus?, message: String?) {
        if (undoing) return // 悔棋自身的回调，不参与判定（validateLastMove 内已有守卫，这里再兜一层）
        if (scripted) {
            // 脚本走子只出声音，不触发校验/悔棋。
            when (status) {
                GameStatus.MOVE -> soundPlayer.move()
                GameStatus.CHECK -> soundPlayer.check()
                GameStatus.CHECKMATE -> soundPlayer.checkmate()
                else -> {}
            }
            return
        }
        when (status) {
            GameStatus.ILLEGAL -> {
                statusView.text = message ?: "非法走法"
                soundPlayer.illegal()
            }
            GameStatus.CHECKMATE -> {
                // 由 validateLastMove 统一判定（含 CHECKMATE 时的正解校验）
                validateLastMove()
            }
            GameStatus.CHECK -> {
                soundPlayer.check()
                validateLastMove()
            }
            GameStatus.MOVE -> {
                soundPlayer.move()
                validateLastMove()
            }
            GameStatus.SELECT -> soundPlayer.select()
            GameStatus.UPDATEUI -> statusView.text = message ?: statusView.text
            else -> {}
        }
    }

    override fun onGameEvent(event: GameStatus?) {
        onGameEvent(event, null)
    }

    override fun runOnUIThread(runnable: Runnable?) {
        runOnUiThread {
            if (!isFinishing && !isDestroyed) runnable?.run()
        }
    }

    /** 结束会话弹窗：测评显示定级结果，训练显示本次成绩。 */
    fun showSessionSummary(onDone: () -> Unit) {
        val builder = MaterialAlertDialogBuilder(this)
            .setBackground(AppCompatResources.getDrawable(this, R.drawable.ui_dialog_background))
        builder.setTitle("本场结束")
        builder.setMessage("答对 ${StudySession.results.count { it }}/${StudySession.results.size}")
        builder.setPositiveButton("好的") { _, _ -> onDone() }
        builder.setCancelable(false)
        builder.show()
    }

    private companion object {
        /**
         * 等引擎核验的上限。引擎侧的 go 命令是 movetime 2500，
         * 再留 2.5 秒给排队、引擎冷启动与 IPC；超时按"未确认"处理（判错），界面不会一直挂着。
         */
        const val VERDICT_TIMEOUT_MS = 5000L
    }
}
