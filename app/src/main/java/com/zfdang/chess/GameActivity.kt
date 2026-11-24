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
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.github.mikephil.charting.components.Description
import com.github.mikephil.charting.data.Entry
import com.github.mikephil.charting.data.LineData
import com.github.mikephil.charting.data.LineDataSet
import com.github.mikephil.charting.highlight.Highlight
import com.github.mikephil.charting.listener.OnChartValueSelectedListener
import com.zfdang.chess.adapters.HistoryAndTrendAdapter
import com.zfdang.chess.controllers.GameController
import com.zfdang.chess.controllers.ControllerListener
import com.zfdang.chess.databinding.ActivityGameBinding
import com.zfdang.chess.gamelogic.Board
import com.zfdang.chess.gamelogic.Game
import com.zfdang.chess.gamelogic.GameStatus
import com.zfdang.chess.gamelogic.Position
import com.zfdang.chess.openbook.BHOpenBook
import com.zfdang.chess.study.GameDiagnosis
import com.zfdang.chess.study.ProgressTracker
import com.zfdang.chess.study.StudyStore
import com.zfdang.chess.views.ChessView


class GameActivity() : AppCompatActivity(), View.OnTouchListener, ControllerListener,
    View.OnClickListener, SettingDialogFragment.SettingDialogListener {

    companion object {
        /** 首页休闲对弈：难度自选、不写学习数据、不占用学习中心的存档位。 */
        const val EXTRA_CASUAL = "extra_casual_play"
        /** 首页自选的对手难度（AiTier.name）。 */
        const val EXTRA_AI_TIER = "extra_ai_tier"
        /** 从今日队列进入的实战步骤键（play）；带此值才计入今日方案。 */
        const val EXTRA_PLAN_STEP = "extra_plan_step"
        /** 每次进入都开新局：学习中心的实战任务不该接着上一盘（尤其是已结束的那盘）。 */
        const val EXTRA_NEW_GAME = "extra_new_game"
    }

    // 防止重复点击
    private val MIN_CLICK_DELAY_TIME: Int = 100
    private var curClickTime: Long = 0
    private var lastClickTime: Long = 0

    /** 首页休闲对弈：与学习中心的人机实战完全分开（难度、存档、战绩都不共享）。 */
    private var isCasual = false

    /** 沉浸模式：收起底部记录/操作区并隐藏系统栏，把高度让给棋盘。 */
    private var isImmersive = false
    private var immersiveSavedAdvancedVisible = false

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

    // ---- 复盘模式 ----
    /** 复盘时棋盘显示的是历史局面，只切换显示，不改 game 的 history / currentBoard。 */
    private var isReviewing = false
    /** reviewPositions[k] = 走完第 k 手后的局面（0 = 开局）。 */
    private var reviewPositions: List<Board> = emptyList()
    private var reviewMoves: List<Game.HistoryRecord> = emptyList()
    private var reviewIndex = 0
    private var reviewWorstIndex = -1
    private var reviewWorstLoss = 0f
    private var reviewHintText = ""
    private val reviewHintHandler = Handler(Looper.getMainLooper())
    private var reviewHintToken = 0
    private var reviewSavedAdvancedVisible = false
    private var reviewSavedActionVisible = true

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
        // 首页休闲对弈：自选难度只作用于本局，不写入学习进度，也不读写学习中心的存档。
        isCasual = intent.getBooleanExtra(EXTRA_CASUAL, false)
        // 学习中心实战任务每次都要开新局，不能恢复上一盘（旧逻辑会把结束的那盘反复摆出来）。
        val wantsNewGame = intent.getBooleanExtra(EXTRA_NEW_GAME, false)
        if (isCasual) {
            com.zfdang.chess.study.AiTier.fromName(intent.getStringExtra(EXTRA_AI_TIER))
                ?.let { controller.settings.aiTierOverride = it }
        } else if (!wantsNewGame) {
            controller.loadGameStatus()
        }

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
            binding.immersivebt,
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
            binding.resignbt,
            binding.reviewbt
        )
        for (button in imageButtons) {
            button.setOnClickListener(this)
        }

        // 复盘面板的导航与建议按钮
        binding.reviewExit.setOnClickListener { exitReview() }
        binding.reviewFirst.setOnClickListener { showReviewAt(0) }
        binding.reviewPrev.setOnClickListener { showReviewAt(reviewIndex - 1) }
        binding.reviewNext.setOnClickListener { showReviewAt(reviewIndex + 1) }
        binding.reviewLast.setOnClickListener { showReviewAt(reviewPositions.size - 1) }
        binding.reviewRetry.setOnClickListener { confirmReplayFromReview() }
        // 建议文本放在固定高度的滚动区里：文字换行不再改变面板高度，
        // 也就不会触发棋盘重新测量 —— 原来每点一步都会闪一下就是这个原因。
        binding.reviewText.movementMethod = android.text.method.ScrollingMovementMethod()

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

        // 复盘走势图：与主走势图同源（每手后的引擎评估），翻手时高亮当前手。
        val reviewChart = binding.reviewTrendchart
        reviewChart.description = Description().apply { text = "" }
        reviewChart.legend.isEnabled = false
        reviewChart.setNoDataText("本局没有引擎评估数据")
        reviewChart.setTouchEnabled(true)
        reviewChart.xAxis.setGranularityEnabled(true)
        reviewChart.xAxis.position = com.github.mikephil.charting.components.XAxis.XAxisPosition.BOTTOM
        reviewChart.xAxis.granularity = 1f
        reviewChart.xAxis.setDrawGridLines(false)
        reviewChart.axisLeft.setDrawGridLines(false)
        reviewChart.axisLeft.setDrawZeroLine(true)
        reviewChart.axisRight.isEnabled = false
        reviewChart.setOnChartValueSelectedListener(object : OnChartValueSelectedListener {
            override fun onValueSelected(e: Entry?, h: Highlight?) {
                if (isReviewing && e != null) showReviewAt(e.x.toInt())
            }

            override fun onNothingSelected() {}
        })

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
            // GONE 的 child 还保留着上次的 measuredHeight，不能算进固定高度，
            // 否则复盘面板出现、操作行收起后，棋盘仍按旧高度留白。
            if (child.visibility == View.GONE) continue
            val margins = child.layoutParams as ViewGroup.MarginLayoutParams
            fixedHeight += child.measuredHeight + margins.topMargin + margins.bottomMargin
        }
        val boardParams = binding.chesslayout.layoutParams as ViewGroup.MarginLayoutParams
        val available = binding.root.height - binding.root.paddingTop - binding.root.paddingBottom - fixedHeight - boardParams.topMargin - boardParams.bottomMargin
        // 棋盘保持原始长宽比（约 1.08）：沉浸模式只占满宽度，不再纵向拉伸格子。
        // 之前拉到 1:1.45 会把方格拉成长方形，看着就不像棋盘了。
        val width = (content.width - content.paddingLeft - content.paddingRight).coerceAtLeast(1)
        val preferred = ChessView.BOARD_HEIGHT.toFloat() / ChessView.BOARD_WIDTH
        val fullWidthHeight = (width * preferred).toInt()
        val height = minOf(fullWidthHeight, available.coerceAtLeast(0))
        // 高度不够时按可用高度等比收敛，宁可整体小一点也不裁掉底边。
        val aspect = if (height > 0 && height < fullWidthHeight) {
            height.toFloat() / width
        } else {
            preferred
        }
        if (chessView.verticalAspect != aspect) {
            chessView.verticalAspect = aspect
            chessView.requestLayout()
        }
        if (boardParams.height != height) {
            boardParams.height = height
            binding.chesslayout.layoutParams = boardParams
        }
    }

    /**
     * 沉浸模式：收起底部操作区、工具栏与棋局记录，并隐藏系统状态栏/导航栏，
     * 把腾出来的高度全部给棋盘。顶部返回、设置与状态行保留，随时可以退出。
     */
    private fun toggleImmersive() {
        isImmersive = !isImmersive
        binding.immersivebt.setImageResource(
            if (isImmersive) R.drawable.ic_fullscreen_exit else R.drawable.ic_fullscreen
        )
        binding.immersivebt.contentDescription = if (isImmersive) "退出沉浸模式" else "沉浸模式"

        if (isImmersive) {
            immersiveSavedAdvancedVisible = binding.advancedTools.visibility == View.VISIBLE
            binding.actionRow.visibility = View.GONE
            binding.morebt.visibility = View.GONE
            binding.advancedTools.visibility = View.GONE
            binding.historyPanel.visibility = View.GONE
        } else {
            setSystemBarsHidden(false)
            if (!isReviewing) {
                binding.actionRow.visibility = View.VISIBLE
                binding.morebt.visibility = View.VISIBLE
                binding.historyPanel.visibility = View.VISIBLE
                binding.advancedTools.visibility =
                    if (immersiveSavedAdvancedVisible) View.VISIBLE else View.GONE
            }
        }
        if (isImmersive) setSystemBarsHidden(true)
        binding.root.post { fitBoardToScreen() }
    }

    private fun setSystemBarsHidden(hidden: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (hidden) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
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

    /** 当前生效的电脑难度档（首次读取后缓存，避免每次状态刷新都解析进度）。 */
    private val aiTierLabel: String by lazy {
        try {
            controller.settings?.resolveAiTier()?.label ?: "手动"
        } catch (e: Exception) {
            "手动"
        }
    }

    // create function to set status text
    fun setStatusText(text: String) {
        binding.statustv.text = text
        binding.opponentLabel.text = if (controller.isComputerPlaying) {
            "你执红 · 电脑执黑 · $aiTierLabel" + if (isCasual) " · 休闲不计战绩" else ""
        } else {
            "红黑双方 · 人工执棋"
        }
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
     * 走势图点选：Entry.x 表示"已走完的手数"，x=k 就是走完第 k 手后的局面。
     * 直接进入复盘看那一手（只切换显示，不回退 history），旁边就写着解释与建议。
     */
    private fun jumpToHistoryIndex(index: Int) {
        val game = controller.game ?: return
        if (game.history.isEmpty()) return
        if (isReviewing) {
            showReviewAt(index)
        } else {
            enterReview(index)
        }
    }

    // ---------------- 复盘模式 ----------------

    /** 对局结束后自动进入复盘；用户随时也可以点状态栏的「复盘」。 */
    private fun maybeAutoReview() {
        if (isReviewing || controller.game.history.isEmpty()) return
        // 等这一轮事件（状态文案、战绩记录）处理完再切界面
        binding.root.post {
            if (!isFinishing && !isDestroyed && !isReviewing
                && controller.game.history.isNotEmpty()) {
                enterReview(controller.game.history.size)
            }
        }
    }

    /**
     * 进入复盘：把每一手之后的局面做成快照，棋盘只显示快照，不动真实对局。
     * @param startIndex 从第几手之后开始看（0 = 开局）
     */
    private fun enterReview(startIndex: Int) {
        val game = controller.game ?: return
        val moves = ArrayList(game.history)
        if (moves.isEmpty()) {
            setStatusText("还没有走子，暂时没有可复盘的内容")
            return
        }
        // history[k].move.board = 走完第 k 手之前的局面，即"走完第 k 手后的局面"
        val positions = ArrayList<Board>(moves.size + 1)
        for (record in moves) positions.add(record.move.board)
        positions.add(game.currentBoard)

        reviewMoves = moves
        reviewPositions = positions
        val worst = worstMove(moves, game.currentBoard.score)
        reviewWorstIndex = worst?.first ?: -1
        reviewWorstLoss = worst?.second ?: 0f

        isReviewing = true
        controller.setReviewMode(true)
        chessView.showTurnIndicator = false

        reviewSavedAdvancedVisible = binding.advancedTools.visibility == View.VISIBLE
        reviewSavedActionVisible = binding.actionRow.visibility == View.VISIBLE
        binding.reviewPanel.visibility = View.VISIBLE
        // 复盘时新局/悔棋/提示/走势都用不上，收起来把高度让给棋盘
        binding.actionRow.visibility = View.GONE
        binding.reviewTitle.text =
            if (game.isGameOver) "复盘模式 · 对局已结束" else "复盘模式"
        binding.reviewbt.text = "退出复盘"
        binding.historyPanel.visibility = View.GONE
        binding.morebt.visibility = View.GONE
        binding.advancedTools.visibility = View.GONE
        setStatusText("复盘模式：逐手查看解释与建议")

        updateReviewTrend()
        showReviewAt(startIndex.coerceIn(0, positions.size - 1))
        binding.root.post { fitBoardToScreen() }
    }

    private fun exitReview() {
        if (!isReviewing) return
        isReviewing = false
        reviewHintHandler.removeCallbacksAndMessages(null)
        reviewHintToken++
        controller.setReviewMode(false)
        chessView.displayBoard = null
        chessView.showTurnIndicator = true
        chessView.reviewActualFrom = null
        chessView.reviewActualTo = null
        chessView.reviewBestFrom = null
        chessView.reviewBestTo = null

        binding.reviewPanel.visibility = View.GONE
        // 沉浸模式下退出复盘也要保持底部收起，否则棋盘会突然变小
        binding.actionRow.visibility =
            if (!isImmersive && reviewSavedActionVisible) View.VISIBLE else View.GONE
        binding.reviewbt.text = "复盘"
        binding.historyPanel.visibility = if (isImmersive) View.GONE else View.VISIBLE
        binding.morebt.visibility = if (isImmersive) View.GONE else View.VISIBLE
        binding.advancedTools.visibility =
            if (!isImmersive && reviewSavedAdvancedVisible) View.VISIBLE else View.GONE

        refreshStatusFromPosition()
        updateGameHistory()
        binding.root.post { fitBoardToScreen() }
    }

    /** 显示"走完第 index 手之后"的局面，并生成这一手的解释。 */
    private fun showReviewAt(index: Int) {
        if (!isReviewing || reviewPositions.isEmpty()) return
        val k = index.coerceIn(0, reviewPositions.size - 1)
        reviewIndex = k
        chessView.displayBoard = reviewPositions[k]

        binding.reviewStep.text = "第 $k 手后 / 共 ${reviewMoves.size} 手" +
            reviewPositions[k].score.let { if (it.isFinite()) " · 红方 ${fmtScore(it)}" else "" }
        binding.reviewFirst.isEnabled = k > 0
        binding.reviewPrev.isEnabled = k > 0
        binding.reviewNext.isEnabled = k < reviewPositions.size - 1
        binding.reviewLast.isEnabled = k < reviewPositions.size - 1
        binding.reviewRetry.isEnabled = k < reviewMoves.size

        // 蓝箭头：这一手实际走的；绿箭头等引擎结果回来再补
        if (k >= 1) {
            val record = reviewMoves[k - 1]
            chessView.reviewActualFrom = record.move.fromPosition
            chessView.reviewActualTo = record.move.toPosition
        } else {
            chessView.reviewActualFrom = null
            chessView.reviewActualTo = null
        }
        chessView.reviewBestFrom = null
        chessView.reviewBestTo = null

        reviewHintText = ""
        renderReviewText()
        highlightReviewTrend()
        requestReviewHint(k)
    }

    /** 按 reviewPositions 重建整局评估曲线（x = 走完第几手，y = 红方视角评估）。 */
    private fun updateReviewTrend() {
        val chart = binding.reviewTrendchart
        val entries = ArrayList<Entry>()
        reviewPositions.forEachIndexed { index, board ->
            val score = board.score
            if (score.isFinite()) entries.add(Entry(index.toFloat(), score))
        }
        if (entries.isEmpty()) {
            chart.clear()
            chart.invalidate()
            return
        }
        val dataSet = LineDataSet(entries, "红方局势评估").apply {
            setColor(android.graphics.Color.RED)
            setCircleColor(android.graphics.Color.RED)
            setDrawValues(false)
            setDrawFilled(true)
            fillColor = android.graphics.Color.RED
            fillAlpha = 20
            lineWidth = 1.6f
            setHighLightColor(android.graphics.Color.DKGRAY)
        }
        chart.axisLeft.axisMinimum = minOf(entries.minOf { it.y } - 0.5f, -1f)
        chart.axisLeft.axisMaximum = maxOf(entries.maxOf { it.y } + 0.5f, 1f)
        chart.data = LineData(dataSet)
        chart.invalidate()
        highlightReviewTrend()
    }

    /** 当前复盘手在走势图上的高亮，翻手时同步移动。 */
    private fun highlightReviewTrend() {
        if (reviewPositions.isEmpty()) return
        binding.reviewTrendchart.highlightValue(reviewIndex.toFloat(), 0)
    }

    private fun renderReviewText() {
        if (!isReviewing || reviewPositions.isEmpty()) return
        val sb = StringBuilder()
        if (reviewIndex == 0) {
            sb.append("开局局面")
            sb.append(if (reviewPositions[0].bRedGo) "，轮到红方走。" else "，轮到黑方走。")
        } else {
            val record = reviewMoves[reviewIndex - 1]
            val side = if (record.isRedMove) "红方" else "黑方"
            sb.append("第 ${reviewIndex} 手：$side ${record.chsString}（${record.ucciString}）\n")
            val before = reviewPositions[reviewIndex - 1].score
            val after = reviewPositions[reviewIndex].score
            if (before.isFinite() && after.isFinite()) {
                val delta = after - before
                val loss = if (record.isRedMove) before - after else after - before
                sb.append("评估（红方视角）：${fmtScore(before)} → ${fmtScore(after)}")
                sb.append("（${if (delta >= 0) "+" else ""}${"%.2f".format(delta)}）")
                sb.append("，${reviewGrade(loss)}\n")
            } else {
                sb.append("这一步没有评估数据。\n")
            }
        }
        if (reviewWorstIndex >= 0 && reviewWorstLoss >= 0.3f) {
            val worstRecord = reviewMoves[reviewWorstIndex]
            val side = if (worstRecord.isRedMove) "红方" else "黑方"
            sb.append("本局最大问题手：第 ${reviewWorstIndex + 1} 手 $side ${worstRecord.chsString}")
            sb.append("（损失约 ${"%.2f".format(reviewWorstLoss)}）\n")
        }
        if (reviewHintText.isNotEmpty()) {
            sb.append(reviewHintText)
        } else {
            sb.append("引擎正在分析这一手之前的局面…")
        }
        binding.reviewText.text = sb.toString()
        // 固定高度滚动区：切到另一手时回到顶部，否则会停在上一手的滚动位置。
        binding.reviewText.scrollTo(0, 0)
    }

    /** 评估损失 → 人话。loss 已按走子方换算：正数＝走子方吃亏。 */
    private fun reviewGrade(loss: Float): String = when {
        loss >= 1.5f -> "严重失误"
        loss >= 0.6f -> "失误"
        loss >= 0.25f -> "略亏"
        loss <= -0.6f -> "好手"
        else -> "正常"
    }

    /**
     * 请求引擎给"第 displayIndex 手之前"的局面一个建议；切换步骤时旧的请求会被丢弃。
     * 注意分析的是走这一步之前的局面，这样推荐的才是"当时应该怎么走"，
     * 而不是"走完之后下一步该怎么走"。
     */
    private fun requestReviewHint(displayIndex: Int) {
        reviewHintHandler.removeCallbacksAndMessages(null)
        val token = ++reviewHintToken
        val analysisIndex = if (displayIndex == 0) 0 else displayIndex - 1
        reviewHintHandler.postDelayed({
            if (!isReviewing || token != reviewHintToken || reviewIndex != displayIndex) return@postDelayed
            val started = controller.analyzeReviewPosition(analysisIndex) { bestUcci, best, pv, isMate, scoreCp ->
                if (!isReviewing || token != reviewHintToken || reviewIndex != displayIndex) return@analyzeReviewPosition
                applyReviewBestArrow(displayIndex, bestUcci)
                reviewHintText = buildReviewHintText(displayIndex, bestUcci, best, pv, isMate, scoreCp)
                renderReviewText()
                // 不要在这里重算棋盘：文字区高度固定，棋盘无需跟着建议文本变化，
                // 每次分析完都重排 SurfaceView 会表现为棋盘闪烁。
            }
            if (!started) {
                reviewHintText = "引擎正忙，切换一步会重新分析。"
                renderReviewText()
            }
        }, 300)
    }

    /** 绿箭头画引擎推荐着法；和实际走法相同就不重复画，免得两条箭头叠在一起。 */
    private fun applyReviewBestArrow(displayIndex: Int, bestUcci: String?) {
        if (displayIndex < 1 || bestUcci == null || bestUcci.length < 4) {
            chessView.reviewBestFrom = null
            chessView.reviewBestTo = null
            return
        }
        val actualUcci = reviewMoves[displayIndex - 1].ucciString
        if (actualUcci == bestUcci) {
            chessView.reviewBestFrom = null
            chessView.reviewBestTo = null
            return
        }
        chessView.reviewBestFrom = ucciToPosition(bestUcci.substring(0, 2))
        chessView.reviewBestTo = ucciToPosition(bestUcci.substring(2, 4))
    }

    /** UCCI 坐标（a0-i9，y 从红方底线向上）→ 棋盘坐标（y=0 为黑方底线）。 */
    private fun ucciToPosition(square: String): Position? {
        if (square.length < 2) return null
        val x = square[0] - 'a'
        val ucciY = square[1] - '0'
        if (x !in 0..8 || ucciY !in 0..9) return null
        return Position(x, 9 - ucciY)
    }

    private fun buildReviewHintText(
        displayIndex: Int,
        bestUcci: String?,
        best: String?,
        pv: String?,
        isMate: Boolean,
        scoreCp: Int,
    ): String {
        if (best.isNullOrEmpty()) return "引擎没有给出建议。"
        // 分析的是"走这一手之前"的局面，轮走方就是当时应该走子的一方
        val analysisIndex = if (displayIndex == 0) 0 else displayIndex - 1
        val moverRed = reviewPositions[analysisIndex].bRedGo
        val moverName = if (moverRed) "红方" else "黑方"
        // scoreCp 是轮走方（= 当时走子方）视角
        val evalMoverText = if (isMate) {
            val mateSteps = kotlin.math.abs(scoreCp)
            if ((moverRed && scoreCp > 0) || (!moverRed && scoreCp < 0)) {
                "$moverName $mateSteps 步内可杀"
            } else {
                "对方 $mateSteps 步内可杀"
            }
        } else {
            "${moverName}视角 ${if (scoreCp >= 0) "+" else ""}${"%.2f".format(scoreCp / 100.0)}"
        }

        if (displayIndex == 0) {
            val follow = if (pv.isNullOrEmpty()) "" else "\n推荐变化：$pv"
            return "轮到$moverName，还没有走子。\n" +
                "推荐走法（绿箭头）：$best（$evalMoverText）$follow"
        }

        val record = reviewMoves[displayIndex - 1]
        val before = reviewPositions[displayIndex - 1].score
        val after = reviewPositions[displayIndex].score
        val sb = StringBuilder()

        // 1. 实际走法的问题
        sb.append("实际走法（蓝箭头）：${record.chsString}（${record.ucciString}）\n")
        if (before.isFinite() && after.isFinite()) {
            val delta = after - before
            val loss = if (record.isRedMove) before - after else after - before
            sb.append("评估（红方视角）：${fmtScore(before)} → ${fmtScore(after)}")
            sb.append("（${if (delta >= 0) "+" else ""}${"%.2f".format(delta)}），${reviewGrade(loss)}\n")
            sb.append("问题：${actualProblemText(loss)}\n")
        } else {
            sb.append("问题：这一步缺少评估数据，只能参考下面的引擎建议。\n")
        }

        // 2. 推荐走法的优势
        val same = bestUcci != null && bestUcci == record.ucciString
        if (same) {
            sb.append("推荐走法：$best，与实际走法一致 —— 这步没有问题，继续保持。")
        } else {
            sb.append("推荐走法（绿箭头）：$best（$evalMoverText）")
            if (!isMate && after.isFinite()) {
                // 推荐着法离局面的分数 - 实际走完后的分数，都是"走子方视角"
                val actualMover = if (record.isRedMove) after else -after
                val gain = scoreCp / 100.0 - actualMover
                if (gain > 0.05) {
                    sb.append("；比实际走法多 ${"%.2f".format(gain)} 兵（${advantageText(gain.toFloat())}）")
                } else if (gain < -0.05) {
                    sb.append("；实际走法反而略优于引擎短时首选（约 ${"%.2f".format(-gain)} 兵）")
                } else {
                    sb.append("；与实际走法基本等价")
                }
            }
            if (!pv.isNullOrEmpty()) sb.append("\n推荐变化：$pv")
        }
        return sb.toString()
    }

    /** 实际走法损失 → 具体问题描述（loss 已按走子方换算，正数＝自己吃亏）。 */
    private fun actualProblemText(loss: Float): String = when {
        loss >= 1.5f -> "损失约 ${"%.2f".format(loss)} 兵，基本是漏看了对方的强制手段（将军、吃子或杀棋）"
        loss >= 0.6f -> "损失约 ${"%.2f".format(loss)} 兵，选择不够稳，有更安全的走法"
        loss >= 0.25f -> "小亏约 ${"%.2f".format(loss)} 兵，局面还能下，但不是最优"
        loss <= -0.6f -> "这步是好手，比常规选择更好"
        else -> "没有明显问题，属于正常走法"
    }

    /** 推荐着法相对实际着法的优势程度。 */
    private fun advantageText(gain: Float): String = when {
        gain >= 1.5f -> "优势明显"
        gain >= 0.6f -> "优势较大"
        gain >= 0.25f -> "略优"
        else -> "差别不大"
    }

    /** 从当前复盘位置重下：会删除之后的着法，先确认。 */
    private fun confirmReplayFromReview() {
        val k = reviewIndex
        if (k >= reviewMoves.size) {
            setStatusText("已经在最后一手，无法从这里重下")
            return
        }
        MaterialAlertDialogBuilder(this)
            .setBackground(AppCompatResources.getDrawable(this, R.drawable.ui_dialog_background))
            .setTitle("从第 $k 手重下？")
            .setMessage("第 ${k + 1} 手及之后的着法会被删除，对局回到第 $k 手之后。")
            .setPositiveButton("从这里重下") { _, _ -> replayFromReview(k) }
            .setNegativeButton("继续看复盘", null)
            .show()
    }

    private fun replayFromReview(k: Int) {
        exitReview()
        if (!controller.rewindTo(k)) {
            setStatusText("无法回到第 $k 手")
            return
        }
        // 重下改写了棋局，之前记录的战绩不再对应这一局
        recordedOutcomeForHistorySize = -1
        updateGameHistory()
        Handler(Looper.getMainLooper()).postDelayed({
            if (!isFinishing && !isDestroyed && controller.isComputerPlaying
                && controller.isAutoPlay && !controller.game.currentBoard.bRedGo) {
                controller.computerForward()
            }
        }, 400)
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
            exitReview()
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
        // 离开本页时把系统栏还原，避免返回首页后仍没有状态栏/导航栏
        if (isImmersive) setSystemBarsHidden(false)
        controller.close()
        if(!isFromManual && !isCasual){
            // 如果从打谱界面进入，不保存游戏状态；首页休闲对弈也不占用学习中心的存档位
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
            exitReview()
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
            binding.immersivebt -> toggleImmersive()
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
                if (isReviewing) exitReview()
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
            binding.reviewbt -> {
                if (isReviewing) {
                    exitReview()
                } else if (controller.game.history.isEmpty()) {
                    setStatusText("还没有走子，暂时没有可复盘的内容")
                } else {
                    enterReview(controller.game.history.size)
                }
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
                // 人机对弈结束直接进复盘，逐手解释 + 建议
                maybeAutoReview()
            }
            GameStatus.SELECT -> {
                message?.let { setStatusText(it) }
                soundPlayer.select()
            }
            GameStatus.WIN -> message?.let { setStatusText(it) }
            GameStatus.LOSE -> {
                message?.let { setStatusText(it) }
                // 只有真的终局（认输）才自动复盘；"无路可走"这类异常提示不切换界面
                if (controller.game.isGameOver) maybeAutoReview()
            }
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
        // 首页休闲对弈与学习中心的数据完全分开：不写实战胜率、等级校准与每日配方。
        if (isCasual) return
        val key = controller.game.history.size
        if (recordedOutcomeForHistorySize == key) return // 同一局可能连续回调多个终局事件
        recordedOutcomeForHistorySize = key
        try {
            val store = StudyStore(this)
            val today = java.time.LocalDate.now().toEpochDay()
            var state = ProgressTracker.recordGame(store.loadProgress(), result, today)
            // 实战诊断：把这一局的阶段损失、失误类型存成摘要，供学习中心双轨诊断使用。
            state = ProgressTracker.recordGameRecord(state, buildGameRecord(result, today, store))
            store.saveProgress(state)
            // 结算回写：从今日队列进入的实战计入方案；其余对局算自由加练。
            val planStep = intent.getStringExtra(EXTRA_PLAN_STEP)
            if (planStep != null) {
                store.addPlanDone(today, planStep, 1)
            } else {
                store.addFreeDone(today, com.zfdang.chess.study.StudyModule.PLAY, 1)
            }
            Log.d("PlayActivity", "recorded game outcome=$result, total=${state.recentGames.size}")
        } catch (e: Exception) {
            Log.w("PlayActivity", "record game outcome failed", e)
        }
    }

    /**
     * 汇总这一局的引擎评估：起始局面评估视为 0，之后每手取走完该手后的局面分。
     * 只存摘要（各阶段损失 / 失误数 / 是否漏杀 / 是否转化失败），不存完整着法树。
     */
    private fun buildGameRecord(result: Double, today: Long, store: StudyStore): com.zfdang.chess.study.GameRecord {
        val game = controller.game
        val scores = ArrayList<Float>(game.history.size + 1)
        val pieces = ArrayList<Int>(game.history.size + 1)
        // 起始局面双方均为均势，评估按 0 计；子力 32 枚。
        scores.add(0f)
        pieces.add(32)
        for (record in game.history) {
            val board = record.move.board
            scores.add(board.score)
            pieces.add(pieceCount(board))
        }
        if (game.history.isEmpty()) {
            scores.add(game.currentBoard.score)
            pieces.add(pieceCount(game.currentBoard))
        }
        val tier = try {
            controller.settings?.resolveAiTier()
        } catch (e: Exception) {
            null
        }
        return GameDiagnosis.analyze(
            humanRed = humanPlaysRed ?: true,
            result = result,
            day = today,
            opponentTier = tier?.label ?: "手动",
            opponentLevel = GameDiagnosis.opponentLevelOf(tier),
            userLevel = store.loadLevel(),
            scores = scores,
            pieces = pieces,
            finalFen = game.currentBoard.toFENString(),
        )
    }

    /** 棋子总数（FEN 第一段里的字母数）。 */
    private fun pieceCount(board: Board): Int =
        board.toFENString().substringBefore(' ').count { it.isLetter() }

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
            .setMessage(
                if (isCasual) "认输后本局判负。休闲对局不计入学习数据。"
                else "认输后本局判负，会计入实战胜率。"
            )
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
        reviewHintHandler.removeCallbacksAndMessages(null)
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
