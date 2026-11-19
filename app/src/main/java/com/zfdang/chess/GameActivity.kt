package com.zfdang.chess

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.DialogInterface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import androidx.appcompat.content.res.AppCompatResources
import androidx.appcompat.app.AppCompatActivity
import com.github.mikephil.charting.components.Description
import com.github.mikephil.charting.data.Entry
import com.github.mikephil.charting.highlight.Highlight
import com.github.mikephil.charting.listener.OnChartValueSelectedListener
import com.zfdang.chess.adapters.HistoryAndTrendAdapter
import com.zfdang.chess.controllers.GameController
import com.zfdang.chess.controllers.ControllerListener
import com.zfdang.chess.databinding.ActivityGameBinding
import com.zfdang.chess.gamelogic.Game
import com.zfdang.chess.gamelogic.GameStatus
import com.zfdang.chess.openbook.BHOpenBook
import com.zfdang.chess.views.ChessView


class GameActivity() : AppCompatActivity(), View.OnTouchListener, ControllerListener,
    View.OnClickListener, SettingDialogFragment.SettingDialogListener {

    // 防止重复点击
    private val MIN_CLICK_DELAY_TIME: Int = 100
    private var curClickTime: Long = 0
    private var lastClickTime: Long = 0

    /** 已记录胜负的着法数，用于保证一局只记一次。 */
    private var recordedOutcomeForHistorySize: Int = -1

    /**
     * 用户执红（人机对局固定红方为用户）。从棋谱局面进入时用户不固定执一方，
     * 置为 null 表示本局只是研习，不写入战绩，避免污染胜率与等级校准。
     */
    private var humanPlaysRed: Boolean? = true

    private lateinit var binding: ActivityGameBinding
    private lateinit var chessLayout: FrameLayout

    // 棋盘
    private lateinit var chessView: ChessView
    private lateinit var historyAndTrendAdapter: HistoryAndTrendAdapter

    // controller, player, game
    private lateinit var controller: GameController

    // mediaplayer
    private lateinit var soundPlayer: SoundPlayer

    private lateinit var bhBook: BHOpenBook

    private var isFromManual = false

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Disable screen saver
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        binding = ActivityGameBinding.inflate(layoutInflater)
        setContentView(binding.root)
        // Insets change padding, not bounds, so the layout listener below would never fire for
        // keyboard, rotation or cutout changes. Recompute the board from the insets callback too.
        com.zfdang.chess.utils.WindowInsetsUtil.apply(this, binding.root) {
            binding.root.post { fitBoardToScreen() }
        }
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { saveThenExit() }
        })
        binding.morebt.setOnClickListener {
            val expanded = binding.advancedTools.visibility != View.VISIBLE
            binding.advancedTools.visibility = if (expanded) View.VISIBLE else View.GONE
            binding.morebt.text = if (expanded) "收起引擎与棋局工具  ▴" else "引擎与棋局工具  ▾"
        }

        // Size the board for the collapsed page; expanded tools may extend below the fold.
        binding.root.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                binding.root.post { fitBoardToScreen() }
            }
        }

        // new game
        controller = GameController(this)
        controller.loadGameStatus()

        // 初始化棋盘
        chessLayout = binding.chesslayout
        chessView = ChessView(this, controller)
        chessLayout.addView(chessView)
        chessView.setOnTouchListener(this)

        bhBook = BHOpenBook(this)

        // Bind all imagebuttons here, and set their onClickListener
        val imageButtons = listOf(
            binding.playerbt,
            binding.playerbackbt,
            binding.playerforwardbt,
            binding.autoplaybt,
            binding.quickbt,
            binding.playeraltbt,
            binding.optionbt,
            binding.newbt,
            binding.backbt,
            binding.importbt,
            binding.exportbt,
            binding.helpbt,
            binding.stophelpbt,
            binding.trendsbt,
            binding.exitbt,
            binding.choice1bt,
            binding.choice2bt,
            binding.choice3bt,
            binding.resignbt
        )
        for (button in imageButtons) {
            button.setOnClickListener(this)
        }

        // init audio files
        soundPlayer = SoundPlayer(this, controller)

        // Bind historyTable and initialize it with dummy data
        val historyTable = binding.historyTable
        val chart = binding.trendchart
        historyAndTrendAdapter = HistoryAndTrendAdapter(this, historyTable, chart, controller)
        updateGameHistory()

        // customize chart
        chart.description = Description().apply {
            text = ""
        }
        val xAxis = chart.xAxis
        xAxis.setGranularityEnabled(true)
        xAxis.position = com.github.mikephil.charting.components.XAxis.XAxisPosition.BOTTOM
        xAxis.granularity = 1f
        val yAxis = chart.axisLeft
        yAxis.setDrawGridLines(false)
        yAxis.setDrawZeroLine(true);
        val rightAxis = chart.axisRight
        rightAxis.setDrawGridLines(false)

        // init button status
        if(controller.isAutoPlay) {
            binding.autoplaybt.setImageResource(R.drawable.play_circle)
        } else {
            binding.autoplaybt.setImageResource(R.drawable.pause_circle)
        }
        if(controller.isComputerPlaying){
            binding.playerbt.setImageResource(R.drawable.computer)
        } else {
            binding.playerbt.setImageResource(R.drawable.person)
        }

        // init status text
        refreshStatusFromPosition()

        // 走势图点选 → 棋盘回溯到那一手
        chart.setOnChartValueSelectedListener(object : OnChartValueSelectedListener {
            override fun onValueSelected(e: Entry?, h: Highlight?) {
                val index = e?.x?.toInt() ?: return
                jumpToHistoryIndex(index)
            }

            override fun onNothingSelected() {}
        })

        // receive parameters from intent
        val fenString = intent.getStringExtra("FENString")
        if(fenString != null){
            controller.startFENGame(fenString)
            isFromManual = true
            humanPlaysRed = null // 研习局面：用户可能执任一方，不计入个人战绩
            controller.toggleComputerAutoPlay()
            binding.autoplaybt.setImageResource(R.drawable.pause_circle)
            // 导入的局面本身可能就已经是杀棋，状态文案要按局面来
            refreshStatusFromPosition()
        }
    }

    override fun onTouch(v: View?, event: MotionEvent?): Boolean {
        if (event == null) return false
        // A page drag is intercepted by the scroll view and cancels this tap.
        if (event.action != MotionEvent.ACTION_UP) return true
        lastClickTime = System.currentTimeMillis()
        if (lastClickTime - curClickTime < MIN_CLICK_DELAY_TIME) return true
        curClickTime = lastClickTime
        v?.performClick()
        val pos = chessView.getPosByCoord(event.x, event.y) ?: return true
        controller.touchPosition(pos)
        return true
    }

    private fun fitBoardToScreen() {
        val content = binding.gameContent
        var fixedHeight = content.paddingTop + content.paddingBottom
        for (i in 0 until content.childCount) {
            val child = content.getChildAt(i)
            if (child === binding.chesslayout || child === binding.advancedTools) continue
            val margins = child.layoutParams as ViewGroup.MarginLayoutParams
            fixedHeight += child.measuredHeight + margins.topMargin + margins.bottomMargin
        }
        val boardParams = binding.chesslayout.layoutParams as ViewGroup.MarginLayoutParams
        val available = binding.root.height - binding.root.paddingTop - binding.root.paddingBottom - fixedHeight - boardParams.topMargin - boardParams.bottomMargin
        val fullWidthHeight = (content.width - content.paddingLeft - content.paddingRight) * ChessView.BOARD_HEIGHT / ChessView.BOARD_WIDTH
        val height = minOf(fullWidthHeight, available.coerceAtLeast(0))
        if (boardParams.height != height) {
            boardParams.height = height
            binding.chesslayout.layoutParams = boardParams
        }
    }

    private fun updateGameHistory() {
        historyAndTrendAdapter.update()
        binding.historyTitle.text = if (controller.isShowTrends) "局势评估" else "棋局记录"
        binding.historyEmpty.visibility =
            if (controller.game.history.isEmpty() && !controller.isShowTrends) View.VISIBLE else View.GONE
        binding.trendchart.visibility = if (controller.isShowTrends) View.VISIBLE else View.GONE
        binding.historyscroll.visibility = if (controller.isShowTrends) View.GONE else View.VISIBLE
    }

    // create function to set status text
    fun setStatusText(text: String) {
        binding.statustv.text = text
        binding.opponentLabel.text = if (controller.isComputerPlaying) "你执红 · 电脑执黑" else "红黑双方 · 人工执棋"
    }

    /**
     * 恢复或初始化时按真实局面显示状态。
     * 原来无条件写"等待红方走棋"：被将死的存档重开后仍然这么写，用户以为还能走，
     * 实际点哪里都被"对局已结束"拒绝，看起来就像棋局永远不结束。
     */
    private fun refreshStatusFromPosition() {
        val game = controller.game ?: return
        game.evaluatePositionStatus()
        if (game.isGameOver) {
            setStatusText(gameOverText(game))
        } else {
            setStatusText(if (game.currentBoard.bRedGo) "等待红方走棋" else "等待黑方走棋")
        }
    }

    private fun gameOverText(game: Game): String {
        if (game.isResigned) return "对局结束：你已认输，本局判负"
        val redToMove = game.currentBoard.bRedGo
        val loser = if (redToMove) "红方" else "黑方"
        val winner = if (redToMove) "黑方" else "红方"
        return when {
            game.isStalemate -> "对局结束：$loser 无子可走（困毙），$winner 胜"
            game.isCheckMate -> "对局结束：$loser 被将死，$winner 胜"
            else -> "对局结束"
        }
    }

    /**
     * 走势图点选回溯：Entry.x 表示"已走完的手数"，x=k 就是走完第 k 手后的局面。
     * 直接回退到那里，并说明这一手的评估变化和本局最大问题手，回答"错在哪"。
     */
    private fun jumpToHistoryIndex(index: Int) {
        val game = controller.game ?: return
        if (game.history.isEmpty()) return
        if (!controller.isRedTurn && !controller.isBlackTurn) {
            setStatusText("引擎正在思考，稍后再点走势图")
            return
        }

        // 回溯会截短 history，先把原始着法与终局评估留一份
        val moves = ArrayList(game.history)
        val finalScore = game.currentBoard.score
        val target = index.coerceIn(0, moves.size)

        var guard = 0
        while (controller.game.history.size > target && guard++ < 500) {
            if (!controller.stepBack()) break
        }
        setStatusText("复盘：已回到第 $target 手之后")

        val builder = MaterialAlertDialogBuilder(this)
            .setBackground(AppCompatResources.getDrawable(this, R.drawable.ui_dialog_background))
            .setTitle("回溯到第 $target 手")
            .setMessage(buildReviewMessage(moves, target, finalScore))
            .setNegativeButton("只看局面", null)
        if (controller.isRedTurn && humanPlaysRed != false) {
            builder.setPositiveButton("让引擎给建议") { _, _ -> controller.playerAskForHelp() }
        }
        builder.show()
    }

    private fun buildReviewMessage(
        moves: List<Game.HistoryRecord>,
        target: Int,
        finalScore: Float,
    ): String {
        val text = StringBuilder(if (target == 0) "已回到开局。" else "已回到第 $target 手后的局面。")
        text.append("\n")

        val next = moves.getOrNull(target)
        if (next != null) {
            val side = if (next.isRedMove) "红方" else "黑方"
            text.append("下一手：$side ${next.chsString}\n")
            val before = next.move.board.score
            val after = if (target + 1 < moves.size) moves[target + 1].move.board.score else finalScore
            if (before.isFinite() && after.isFinite()) {
                val delta = after - before
                text.append("这一手评估：${fmtScore(before)} → ${fmtScore(after)}")
                // 评估是红方视角：红方走子后掉分＝红方吃亏，黑方走子后涨分＝黑方吃亏
                val badForMover = if (next.isRedMove) delta < -0.5f else delta > 0.5f
                val goodForMover = if (next.isRedMove) delta > 0.5f else delta < -0.5f
                text.append(
                    when {
                        badForMover -> "（$side 明显走亏）"
                        goodForMover -> "（$side 得利）"
                        else -> "（基本正常）"
                    }
                )
                text.append("\n")
            }
        }

        val worst = worstMove(moves, finalScore)
        if (worst != null) {
            val record = moves[worst.first]
            val side = if (record.isRedMove) "红方" else "黑方"
            text.append(
                "\n本局最大问题手：第 ${worst.first + 1} 手 $side ${record.chsString}，" +
                    "$side 评估损失 ${"%.2f".format(worst.second)}\n"
            )
        }
        text.append("\n想让引擎推荐这里的走法，就点「让引擎给建议」。")
        return text.toString()
    }

    /** 找全盘评估损失最大的一手；分数是红方视角，按走子方换算成"自己掉了多少"。 */
    private fun worstMove(moves: List<Game.HistoryRecord>, finalScore: Float): Pair<Int, Float>? {
        var bestIndex = -1
        var bestLoss = 0f
        for (i in moves.indices) {
            val before = moves[i].move.board.score
            val after = if (i + 1 < moves.size) moves[i + 1].move.board.score else finalScore
            if (!before.isFinite() || !after.isFinite()) continue
            val loss = if (moves[i].isRedMove) before - after else after - before
            if (loss > bestLoss) {
                bestLoss = loss
                bestIndex = i
            }
        }
        return if (bestIndex >= 0) bestIndex to bestLoss else null
    }

    private fun fmtScore(score: Float): String = "%.2f".format(score)

    fun showNewGameConfirmDialog() {
        val builder = MaterialAlertDialogBuilder(this)
            .setBackground(AppCompatResources.getDrawable(this, R.drawable.ui_dialog_background))
        builder.setTitle("开始新的一局？")
        builder.setMessage("当前棋局将被替换。准备好了，就重新落子吧。")

        builder.setPositiveButton("开始新局") { dialog, which ->
            // User clicked Yes button
            controller.startNewGame()
            humanPlaysRed = true // 新开人机对局：用户执红，恢复战绩记录
            updateGameHistory()
            if(controller.settings.red_go_first) {
                setStatusText("新游戏，红方先行")
            } else {
                setStatusText("新游戏，黑方先行")
            }
            // hide choice buttons
            if(binding.choice1bt.visibility == View.VISIBLE){
                binding.choice1bt.visibility = View.GONE;
                binding.choice2bt.visibility = View.GONE;
                binding.choice3bt.visibility = View.GONE;
            }

            Handler(Looper.getMainLooper()).postDelayed({
                if(controller.isComputerPlaying && controller.isAutoPlay && !controller.settings.red_go_first){
                    controller.computerForward()
                }
            }, 1000)
        }

        builder.setNegativeButton("继续对弈") { dialog, which ->
            // User clicked No button
            dialog.dismiss()
        }

        builder.setCancelable(true)
        val dialog = builder.create()
        dialog.show()
    }

    fun saveThenExit() {
        controller.close()
        if(!isFromManual){
            // 如果从打谱界面进入，不保存游戏状态
            controller.saveGameStatus();
        }
        finish()
    }

    fun showInputFENDialog() {
        val builder = MaterialAlertDialogBuilder(this)
            .setBackground(AppCompatResources.getDrawable(this, R.drawable.ui_dialog_background))
        builder.setTitle("导入棋局")
        builder.setMessage("粘贴 FEN 棋局串，从这个局面开始对弈。")

        // Set up the input
        val inputView = layoutInflater.inflate(R.layout.dialog_fen, null)
        val input = inputView.findViewById<EditText>(R.id.fen_input)

        // get content from clipboard
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        val clip = clipboard.primaryClip
        if (clip != null && clip.itemCount > 0) {
            val text = clip.getItemAt(0).text
            input.setText(text)
        }
        input.setSelection(input.text.length)
        input.setSelectAllOnFocus(true)

        builder.setView(inputView)

        // Set up the buttons
        builder.setPositiveButton("导入棋局", DialogInterface.OnClickListener { dialog, which ->
            val userInput = input.text.toString()
            controller.startFENGame(userInput)
            humanPlaysRed = true // 导入局面继续人机对局，用户仍执红
            // Handle the input string here
        })
        builder.setNegativeButton("取消", DialogInterface.OnClickListener { dialog, which ->
            dialog.cancel()
        })

        builder.show()
    }

    override fun onClick(v: View?) {
        // handle events for all imagebuttons in activity_player.xml
        when(v) {
            binding.playerbt -> {
                controller.toggleComputer()
                if(controller.isComputerPlaying){
                    binding.playerbt.setImageResource(R.drawable.computer)
                    setStatusText("切换为电脑执黑棋")
                } else {
                    binding.playerbt.setImageResource(R.drawable.person)
                    setStatusText("切换为人工执黑棋")
                }
            }
            binding.playerbackbt -> {
                controller.stepBack()
            }
            binding.playerforwardbt -> {
                controller.computerForward()
            }
            binding.autoplaybt -> {
                controller.toggleComputerAutoPlay()
                if(controller.isAutoPlay){
                    binding.autoplaybt.setImageResource(R.drawable.play_circle)
                    setStatusText("开启自动走棋")

                    if(controller.isBlackTurn() && controller.isComputerPlaying){
                        // 如果电脑执黑，自动走棋
                        controller.computerForward();
                    }
                } else {
                    binding.autoplaybt.setImageResource(R.drawable.pause_circle)
                    setStatusText("暂停自动走棋")
                }
            }
            binding.quickbt -> {
                controller.stopSearchNow()
            }
            binding.playeraltbt -> {
                controller.computerAskForMultiPV();
            }
            binding.optionbt -> {
                // Show the dialog
                val dialog = SettingDialogFragment()
                dialog.setController(controller)
                dialog.listener = this
                dialog.setEngineInfo(controller.engineInfo)
                dialog.show(supportFragmentManager, "CustomDialog")
            }
            binding.newbt -> {
                // display dialog to ask users for confirmation
                showNewGameConfirmDialog()
            }
            binding.backbt -> {
                controller.stepBack()
            }
            binding.importbt -> {
                showInputFENDialog()
            }
            binding.exportbt -> {
                val fenString = controller.game.currentBoard.toFENString()
                // copy to clipboard
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                val clip = android.content.ClipData.newPlainText("FEN", fenString)
                clipboard.setPrimaryClip(clip)
                setStatusText("FEN串已复制到剪贴板")
                Log.d("GameActivity", "fenString: $fenString")
            }
            binding.helpbt -> {
                setStatusText("正在搜索建议着法...")
                controller.playerAskForHelp();
            }
            binding.stophelpbt -> {
                controller.stopSearchNow()
            }
            binding.trendsbt -> {
                // get image resource of trends button
                controller.toggleShowTrends()
                val imageResource = if(controller.isShowTrends) R.drawable.trend else R.drawable.history
                binding.trendsbt.setImageResource(imageResource)

                if(controller.isShowTrends){
                    setStatusText("显示评估趋势图")
                    binding.trendchart.visibility = View.VISIBLE
                    binding.historyscroll.visibility = View.GONE
                } else {
                    setStatusText("显示走法历史")
                    binding.trendchart.visibility = View.GONE
                    binding.historyscroll.visibility = View.VISIBLE
                }

                updateGameHistory()
            }
            binding.resignbt -> {
                confirmResign()
            }
            binding.exitbt -> {
                saveThenExit();
            }
            binding.choice1bt -> {
                setStatusText("选择着数1")
                binding.choice1bt.visibility = View.GONE;
                binding.choice2bt.visibility = View.GONE;
                binding.choice3bt.visibility = View.GONE;
                controller.selectMultiPV(0)
            }
            binding.choice2bt -> {
                setStatusText("选择着数2")
                binding.choice1bt.visibility = View.GONE;
                binding.choice2bt.visibility = View.GONE;
                binding.choice3bt.visibility = View.GONE;
                controller.selectMultiPV(1)
            }
            binding.choice3bt -> {
                setStatusText("选择着数3")
                binding.choice1bt.visibility = View.GONE;
                binding.choice2bt.visibility = View.GONE;
                binding.choice3bt.visibility = View.GONE;
                controller.selectMultiPV(2)
            }
        }

    }

    override fun onGameEvent(status: GameStatus?, message: String?) {
        Log.d(  "PlayActivity", "onGameEvent: $status, $message")
        when(status) {
            GameStatus.ILLEGAL -> {
                message?.let { setStatusText(it) }
                soundPlayer.illegal();
            }
            GameStatus.MOVE -> {
                message?.let { setStatusText(it) }
                soundPlayer.move();

                if(binding.choice1bt.visibility == View.VISIBLE){
                    binding.choice1bt.visibility = View.GONE;
                    binding.choice2bt.visibility = View.GONE;
                    binding.choice3bt.visibility = View.GONE;
                }
            }
            GameStatus.CAPTURE -> {
                message?.let { setStatusText(it) }
                soundPlayer.capture()
            }
            GameStatus.CHECK -> {
                message?.let { setStatusText(it) }
                soundPlayer.check()
            }
            GameStatus.CHECKMATE -> {
                message?.let { setStatusText(it) }
                soundPlayer.checkmate()
                // updateGameStatus 在 toggleTurn 之后调用，所以 currentBoard.bRedGo 就是被将死的一方。
                // 不能再用 isRedTurn()（它实际含义是"等待用户走棋"），用户执黑或研习局面时会记反。
                recordMateOutcome()
            }
            GameStatus.SELECT -> {
                message?.let { setStatusText(it) }
                soundPlayer.select()
            }
            GameStatus.WIN -> message?.let { setStatusText(it) }
            GameStatus.LOSE -> message?.let { setStatusText(it) }
            GameStatus.DRAW -> {
                message?.let { setStatusText(it) }
                if (humanPlaysRed != null && controller.isComputerPlaying) recordGameOutcome(0.5)
            }
            GameStatus.ENGINE -> message?.let { setStatusText(it) }
            null -> TODO()
            GameStatus.MULTIPV -> {
                // show message
                message?.let { setStatusText(it) }

                // show choice buttons
                if(binding.choice1bt.visibility == View.GONE){
                    binding.choice1bt.visibility = View.VISIBLE;
                    if(controller.getMultiPVSize() >= 2){
                        binding.choice2bt.visibility = View.VISIBLE;
                    }
                    if(controller.getMultiPVSize() >= 3){
                        binding.choice3bt.visibility = View.VISIBLE;
                    }
                }

                soundPlayer.ready()
            }
            GameStatus.UPDATEUI -> {
                message?.let { setStatusText(message) }
                // 新开一局：允许再次记录结果
                recordedOutcomeForHistorySize = -1
                // do nothing here
            }
        }

        // update history table
        updateGameHistory()
    }

    /**
     * 记录一局的胜负（1.0 胜 / 0.5 和 / 0.0 负），驱动「实战近 10 盘胜率 → AI 档位」与等级校准。
     * 不记录的话胜率永远为空，那套调档规则就是死代码。
     */
    private fun recordGameOutcome(result: Double) {
        val key = controller.game.history.size
        if (recordedOutcomeForHistorySize == key) return // 同一局可能连续回调多个终局事件
        recordedOutcomeForHistorySize = key
        try {
            val store = com.zfdang.chess.study.StudyStore(this)
            val state = com.zfdang.chess.study.ProgressTracker.recordGame(store.loadProgress(), result)
            store.saveProgress(state)
            // 结算回写：一局实战计入当日配方的"实战"盘数。
            store.addRecipeDone(
                java.time.LocalDate.now().toEpochDay(),
                com.zfdang.chess.study.StudyModule.PLAY,
                1,
            )
            Log.d("PlayActivity", "recorded game outcome=$result, total=${state.recentGames.size}")
        } catch (e: Exception) {
            Log.w("PlayActivity", "record game outcome failed", e)
        }
    }

    /** 按实际被将死的一方换算成用户的胜负；非人机对局或研习局面不记战绩。 */
    private fun recordMateOutcome() {
        val humanRed = humanPlaysRed ?: return
        if (!controller.isComputerPlaying) return
        val redIsMated = controller.game.currentBoard.bRedGo
        // 被将死的一方 == 用户执的一方 → 负；否则用户将死了对方 → 胜。
        recordGameOutcome(if (redIsMated == humanRed) 0.0 else 1.0)
    }

    /** 认输：先确认，避免误点；结束后立即判负并停掉引擎。 */
    private fun confirmResign() {
        val game = controller.game ?: return
        if (game.isGameOver) {
            setStatusText(gameOverText(game))
            return
        }
        MaterialAlertDialogBuilder(this)
            .setBackground(AppCompatResources.getDrawable(this, R.drawable.ui_dialog_background))
            .setTitle("认输？")
            .setMessage("认输后本局判负，会计入实战胜率。")
            .setPositiveButton("认输") { _, _ -> resignGame() }
            .setNegativeButton("继续对弈", null)
            .show()
    }

    private fun resignGame() {
        controller.resignGame()
        if (humanPlaysRed != null && controller.isComputerPlaying) {
            recordGameOutcome(0.0)
        }
        updateGameHistory()
    }

    // create fun to handle onbackpressed
    override fun onDestroy() {
        if (::controller.isInitialized) controller.close()
        if (::soundPlayer.isInitialized) soundPlayer.release()
        super.onDestroy()
    }

    override fun onGameEvent(event: GameStatus?) {
        onGameEvent(event, null);
    }

    override fun runOnUIThread(runnable: Runnable?) {
        runOnUiThread {
            if (!isFinishing && !isDestroyed) runnable?.run()
        }
    }

    override fun onDialogPositiveClick() {
        // save setting values to variables in settings
        Log.d("GameActivity", "onDialogPositiveClick" + controller.settings.toString())
    }

    override fun onDialogNegativeClick() {
        // do nothing
    }

}
