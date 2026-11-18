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
import com.zfdang.chess.study.Puzzle
import com.zfdang.chess.study.PuzzleBank
import com.zfdang.chess.study.PuzzleJudge
import com.zfdang.chess.study.ProgressTracker
import com.zfdang.chess.study.RecipeEngine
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
    /** 已播完 solution 的着法数（奇数为攻方、偶数为防守方）。 */
    private var solutionIdx = 0
    private var solved = false
    private var usedHint = false
    private var revealed = false
    private var finished = false
    /** 脚本走子（防守播放/答案演示）中，忽略其产生的 MOVE/CHECK 事件。 */
    private var scripted = false
    /** 防守着法排队播放中，禁止用户落子。 */
    private var awaitingDefense = false
    /**
     * 悔棋中：stepBack() 会回调 MOVE 事件，若不屏蔽会被 validateLastMove 当成新的一步再判一次，
     * 造成连环悔棋（用户看到"走对了也一直回退"的根源之一）。
     */
    private var undoing = false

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
        solutionIdx = 0
        solved = false
        usedHint = false
        revealed = false
        finished = false
        // 脚本走子/防守播放的残留标志会让新题的棋盘完全点不动（用户报"第二题点不了子"），逐题清零。
        scripted = false
        awaitingDefense = false
        undoing = false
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
        titleView.text = "$moduleLabel · 第 $idx/$total 题 · ${p.steps} 步杀$theme"
        statusView.text = "红先，找出正解着法完成连杀"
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
        val attackerStep = solutionIdx % 2 == 0
        // 把对方将死/困毙即算解出：多解、旧题库错解都不会把正确着法判错
        val deliveredMate = attackerStep && controller.game.isGameOver
        val expected = puzzle.solution.getOrNull(solutionIdx)
        val played = controller.game.history.joinToString(",") { it.ucciString }
        android.util.Log.d(
            "PuzzleDebug",
            "validate idx=$solutionIdx attacker=$attackerStep expected=$expected " +
                "actual=${last.ucciString} over=${controller.game.isGameOver} hist=$played"
        )
        if (expected == null) {
            // 正解已播完（题库题解被截断的历史遗留），用户自己杀成了也算解出
            if (deliveredMate) onSolved()
            return
        }
        if (PuzzleJudge.isAccepted(expected, last.ucciString, attackerStep, deliveredMate)) {
            solutionIdx += 1
            if (PuzzleJudge.isLineFinished(deliveredMate, solutionIdx, puzzle.solution.size)) {
                onSolved()
            } else {
                statusView.text = "正确！看防守方应对…"
                scheduleDefenseMove()
            }
        } else {
            if (StudySession.mode == StudySession.Mode.ASSESSMENT) {
                // 测评：答错一次即判错，演示正解后自动进入下一题（不能无限重试，否则流程卡死）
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
        val defense = puzzle.solution.getOrNull(solutionIdx) ?: return
        android.util.Log.d("PuzzleDebug", "defense idx=$solutionIdx move=$defense")
        awaitingDefense = true
        handler.postDelayed({
            if (finished || isDestroyed || isFinishing) return@postDelayed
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
            if (controller.game.history.size == before) {
                android.util.Log.d("PuzzleDebug", "defense blocked at idx=$solutionIdx move=$defense")
                statusView.text = "题库这道题的防守数据异常，点\"看答案\"继续"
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
        StudySession.record(!revealed && !usedHint)
        recordToStore(!revealed && !usedHint)
        statusView.text = "解题成功！${puzzle.steps} 步连杀"
        showNextOnly(if (StudySession.hasNext()) "下一题" else "完成")
        soundPlayer.checkmate()
    }

    /**
     * 一题结束（答对或演示完）后只留「下一题」和「退出」。
     * 提示/看答案此时已无用，四个按钮挤在一行会把文字压成两行。
     */
    private fun showNextOnly(label: String) {
        hintButton.visibility = View.GONE
        revealButton.visibility = View.GONE
        nextButton.visibility = View.VISIBLE
        nextButton.text = label
    }

    /** 训练模式下实时记进度；测评模式由 Hub 结算。 */
    private fun recordToStore(correct: Boolean) {
        if (StudySession.mode != StudySession.Mode.PRACTICE) return
        val store = StudyStore(this)
        val today = LocalDate.now().toEpochDay().toInt().toLong()
        val state = ProgressTracker.recordAnswer(store.loadProgress(), StudySession.module, correct, today)
        store.saveProgress(state)
    }

    private fun revealSolution() {
        revealed = true
        awaitingDefense = false
        scripted = false
        // 重置到题目局面再从头演示，避免半途状态错乱。
        controller.startFENGame(puzzle.fen)
        solutionIdx = 0
        playNextSolutionMove()
    }

    private fun playNextSolutionMove() {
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
        handler.postDelayed({ if (!isDestroyed && !isFinishing && !finished) playNextSolutionMove() }, 900)
    }

    override fun onClick(v: View?) {
        val isAssessment = StudySession.mode == StudySession.Mode.ASSESSMENT
        when (v) {
            hintButton -> {
                if (isAssessment) {
                    statusView.text = "测评模式不提供提示，训练模式可用"
                    return
                }
                val expected = puzzle.solution.getOrNull(solutionIdx) ?: return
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
                if (isAssessment) {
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
     * recordAnswer 写错题只往队列里加，从不结算 —— 于是"今日到期错题 N 题"天天涨、
     * 永远做不完，配方里的复习项就变成一句永远清不掉的废话。
     * 这里在训练结束时按本次做题结果冲抵今日到期量（全对才毕业，否则推后 7 天）。
     */
    private fun settleDueReviews() {
        if (StudySession.mode != StudySession.Mode.PRACTICE) return
        if (StudySession.results.isEmpty()) return
        try {
            val store = StudyStore(this)
            val today = LocalDate.now().toEpochDay()
            var state = store.loadProgress()
            val due = ProgressTracker.dueReviews(state, today)
            if (due <= 0) return
            val settled = minOf(StudySession.results.size, due)
            state = ProgressTracker.settleReview(state, today, settled, StudySession.results.all { it })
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
}
