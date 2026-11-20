package com.zfdang.chess.controllers;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.zfdang.chess.ChessApp;
import com.zfdang.chess.Settings;
import com.zfdang.chess.gamelogic.Board;
import com.zfdang.chess.gamelogic.Game;
import com.zfdang.chess.gamelogic.GameStatus;
import com.zfdang.chess.gamelogic.Move;
import com.zfdang.chess.gamelogic.Piece;
import com.zfdang.chess.gamelogic.Position;
import com.zfdang.chess.gamelogic.PvInfo;
import com.zfdang.chess.gamelogic.Rule;
import com.zfdang.chess.openbook.BHOpenBook;
import com.zfdang.chess.openbook.BookData;
import com.zfdang.chess.openbook.OpenBook;
import com.zfdang.chess.study.AiTier;
import com.zfdang.chess.study.PuzzleJudge;

import org.jetbrains.annotations.NotNull;
import org.petero.droidfish.player.ComputerPlayer;
import org.petero.droidfish.player.EngineListener;
import org.petero.droidfish.player.SearchListener;
import org.petero.droidfish.player.SearchRequest;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class GameController implements EngineListener, SearchListener {
    public ComputerPlayer player = null;
    private String engineName = "pikafish";
    public String engineInfo; // returned by engine

    // 如果开启了电脑的着法随机选项，那么前N步会随机选择一个着法。这个数值不易过大，否则电脑棋力下降太多
    private final int random_before_max_rounds = 12;

    public Game game = null;
    private int searchId;
    private long searchStartTime;
    private long searchEndTime;

    public boolean isComputerPlaying = true;
    public boolean isAutoPlay = true;

    /**
     * 解题/训练模式：外部脚本自己走子，不要引擎自动对弈，也不要走子后的局面评估。
     *
     * 原因：doMoveAndUpdateStatus() 末尾会 evalCurrentBoard()，其回调 notifyEvalResult()
     * 在 isAutoPlay && isComputerPlaying && 轮到黑方时会 postDelayed(computerForward)。
     * 解题界面本来要用题库 PV 播防守着法，两套走子撞在一起就会让局面比 PV 多走一步，
     * 之后用户任何正确着法都对不上 PV —— 表现为"走对了也判错"。
     */
    public volatile boolean quietMode = false;

    /** @param quiet true = 禁止引擎自动对弈与走子后评估（解题界面用） */
    public synchronized void setQuietMode(boolean quiet) {
        quietMode = quiet;
        if (quiet) {
            isAutoPlay = false;
            isComputerPlaying = false;
        }
    }

    public boolean isShowTrends = false;

    /**
     * 复盘模式：棋盘显示的是历史局面，禁止落子、自动走子与局面评估。
     * 复盘只在 Activity 里切换显示的 Board，不改 game.currentBoard / history，
     * 退出复盘后立刻回到真实对局状态。
     */
    public volatile boolean isReviewMode = false;

    private ControllerListener gui = null;
    protected volatile List<PvInfo> multiPVs = Collections.emptyList();
    /** multiPVs 属于哪一次搜索。核验时要求它和 bestmove 的 searchId 一致，避免读到上一轮的残留 PV。 */
    private volatile int multiPVsSearchId = -1;
    protected List<PvInfo> suggestedPVs = Collections.emptyList();

    BHOpenBook bhBook = null;

    private static final String GAME_OVER_HINT = "对局已结束，可悔棋或开新局";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private volatile boolean closed = false;
    private final Object pvLock = new Object();

    public void close() {
        synchronized (pvLock) {
            closed = true;
        }
        // 关闭后不会再有任何回调，别让调用方一直等
        pendingMateVerify = null;
        pendingReviewHint = null;
        reviewHintBoard = null;
        mainHandler.removeCallbacksAndMessages(null);
        if (player != null) player.close();
    }

    public volatile ControllerState state;
    public volatile ControllerState preEvalState;
    // 正在被评估的局面，评估结果写回到它上面
    private volatile Board evalBoard = null;

    /**
     * 解题核验的回调：见 verifyMateForRed()。
     *
     * 一次搜索的结果用两种方式给出结论：
     * - matingForRed：PV 第一行是 mate 且分数为负（黑方被将死）⇒ 红方仍能强制成杀；
     * - bestDefense：引擎认为黑方最顽强的应着（UCCI），解题界面直接拿它当防守播。
     */
    public interface MateVerifyCallback {
        void onMateVerified(boolean matingForRed, String bestDefense);
    }

    /** 正在等核验结果的回调；null = 没有待处理的核验请求。 */
    private volatile MateVerifyCallback pendingMateVerify = null;

    /**
     * 复盘时"这一步该怎么走"的引擎分析回调。
     * bestMoveUcci 用来在棋盘上画推荐箭头；bestMoveChs / pvChs 是中文着法。
     * 引擎没给结果时均为 null（或空串）。
     * isMate = true 时 scoreCp 是杀棋步数（正数＝轮走方杀），否则是厘兵评估（轮走方视角）。
     */
    public interface ReviewHintCallback {
        void onReviewHint(String bestMoveUcci, String bestMoveChs, String pvChs, boolean isMate, int scoreCp);
    }

    /** 正在等复盘建议的回调；null = 没有待处理的分析请求。 */
    private volatile ReviewHintCallback pendingReviewHint = null;
    /** 本次复盘分析对应的局面，用于把 PV 转成中文着法。 */
    private volatile Board reviewHintBoard = null;
    /** 本次复盘分析的搜索 id；旧请求的 bestmove 靠它丢弃，避免把上一步的建议贴到当前步。 */
    private volatile int reviewHintSearchId = -1;

    /** 复盘建议的固定搜索时长：短到切一步就出结果，长到能看出明显失误。 */
    private static final String REVIEW_HINT_GO_CMD = "go movetime 1200";

    /**
     * 解题界面的"另解核验"：当前局面（用户刚走完，轮到黑方）红方是否仍能强制成杀。
     *
     * 为什么要它：题库正解只是引擎首选，杀法题普遍多解。用户走了同样能杀的另一步，
     * 只按正解字串比对就会判错并悔棋 —— 这是"正确解法也提示错误"的根源。
     * 引擎的 mate 分值是证明过的胜负结论（不是评估值），所以这里不会把错的判对。
     *
     * 必须用固定 movetime 的 go 命令：跟随 AI 难度档会拿到 depth 4 这种浅搜（证不出杀），
     * go infinite 则永不返回。
     *
     * @return false = 状态不对/引擎不可用，调用方按原逻辑判错（不要等回调）
     */
    public synchronized boolean verifyMateForRed(MateVerifyCallback cb) {
        if (closed || game == null || player == null || cb == null) return false;
        if (state != ControllerState.WAITING_FOR_ENGINE) {
            // 只有"红方刚走完、轮到黑方"时才需要核验
            Log.d("GameController", "verifyMateForRed skipped, state=" + state);
            return false;
        }
        pendingMateVerify = cb;
        state = ControllerState.WAITING_FOR_ENGINE_BESTMV;
        queueSearch(1, MATE_VERIFY_GO_CMD);
        return true;
    }

    /** 核验用的 go 命令：2.5 秒。另解往往比题库首选更长，1.5 秒会在中长杀上误判"不成杀"。 */
    private static final String MATE_VERIFY_GO_CMD = "go movetime 2500";

    public Settings settings = null;

    /** 本页面的存档位；学习中心与首页休闲对弈各用各的，避免互相覆盖。 */
    private String saveFileName = Game.SAVE_FILENAME;

    public void setSaveFileName(String fileName) {
        this.saveFileName = fileName == null ? Game.SAVE_FILENAME : fileName;
    }

    public void toggleShowTrends() {
        isShowTrends = !isShowTrends;
    }

    // create enum for controller state
    enum ControllerState {
        IDLE,
        WAITING_FOR_USER, // 红方出子
        WAITING_FOR_USER_MULTIPV, // 红方寻求帮助，等待多PV结果
        WAITING_FOR_ENGINE, // 黑方出子
        WAITING_FOR_ENGINE_BESTMV, // 黑方寻找最佳着法
        WAITING_FOR_ENGINE_MULTIPV, // 黑方变着，等待多PV结果
        WAITING_FOR_EVAL, // 等待eval的结果
        WAITING_FOR_REVIEW_HINT, // 复盘：等待引擎对某个历史局面的建议
        MANUAL_MODE, // 打谱模式
    }

    public boolean isNonGameMode() {
        return state == ControllerState.MANUAL_MODE;
    }
    // Allows controller callback tests without starting a native engine or opening databases.
    GameController(ControllerListener listener, ComputerPlayer computerPlayer) {
        gui = listener;
        player = computerPlayer;
    }

    public GameController(ControllerListener cListener) {
        this(cListener, null);

        isComputerPlaying = true;
        isAutoPlay = true;
        searchId = 0;

        bhBook = new BHOpenBook(ChessApp.getContext());

        settings = new Settings(ChessApp.getContext());

        // Initialize computer player
        if (player == null) {
            player = new ComputerPlayer(this, this, this);
        }
        player.queueStartEngine(searchId++, engineName);
        startNewGame();
    }

    public synchronized void startNewGame() {
        Log.d("GameController", "New game");
        isReviewMode = false;
        pendingReviewHint = null;
        reviewHintBoard = null;
        if (settings.getRed_go_first()) {
            state = ControllerState.WAITING_FOR_USER;
        } else {
            state = ControllerState.WAITING_FOR_ENGINE;
        }
        game = new Game(settings.getRed_go_first());
        player.stopSearch();
        player.uciNewGame();
    }

    public synchronized void startFENGame(String fen) {
        Log.d("GameController", "New FEN game" + fen);
        isReviewMode = false;
        pendingReviewHint = null;
        reviewHintBoard = null;
        Game tempGame = new Game(true);
        boolean result = tempGame.currentBoard.restoreFromFEN(fen);
        if (!result) {
            Log.e("GameController", "Failed to restore from FEN: " + fen);
            gui.onGameEvent(GameStatus.ILLEGAL, "无效的FEN串");
            return;
        }

        game = tempGame;
        if (game.currentBoard.bRedGo) {
            state = ControllerState.WAITING_FOR_USER;
        } else {
            state = ControllerState.WAITING_FOR_ENGINE;
        }
        game.clearHistory();
        game.startPos = null;
        game.endPos = null;
        gui.onGameEvent(GameStatus.UPDATEUI, "从FEN开局");
        player.stopSearch();
        player.uciNewGame();
    }

    public synchronized void toggleComputer() {
        isComputerPlaying = !isComputerPlaying;
    }

    public synchronized void toggleComputerAutoPlay() {
        isAutoPlay = !isAutoPlay;
    }

    /**
     * 外部强制切换等待状态（训练/解题界面的脚本走子用）。
     * @param waitForUser true = 等待用户落子；false = 等待引擎（脚本）走子
     */
    public synchronized void setWaitForUser(boolean waitForUser) {
        state = waitForUser ? ControllerState.WAITING_FOR_USER : ControllerState.WAITING_FOR_ENGINE;
    }

    public boolean isRedTurn() {
        return state == ControllerState.WAITING_FOR_USER;
    }

    public boolean isBlackTurn() {
        return state == ControllerState.WAITING_FOR_ENGINE;
    }

    public synchronized void setSatate(boolean isRedTurn) {
        if (isRedTurn) {
            state = ControllerState.WAITING_FOR_USER;
        } else {
            state = ControllerState.WAITING_FOR_ENGINE;
        }
    }

    // this can be called by either GUI or computer
    public synchronized boolean stepBack() {
        // 复盘不修改 history，回退请用复盘面板
        if (isReviewMode) {
            gui.onGameEvent(GameStatus.ILLEGAL, "复盘中，请用复盘面板切换步骤");
            return false;
        }
        // 只在WAINTING_FOR_USER或WAINTING_FOR_ENGINE状态下才能悔棋
        if (state != ControllerState.WAITING_FOR_USER && state != ControllerState.WAITING_FOR_ENGINE) {
            gui.onGameEvent(GameStatus.ILLEGAL, "搜索中，请稍候...");
            return false;
        }
        if (game.history.size() > 0) {
            // 认输已经记了负局，不能靠悔棋把结果"退回去"
            if (game.isResigned) {
                gui.onGameEvent(GameStatus.ILLEGAL, "本局已认输，请开新局");
                return false;
            }
            Game.HistoryRecord record = game.undoMove();
            setSatate(record.isRedMove);
            gui.onGameEvent(GameStatus.MOVE, game.getLastMoveDesc());
            return true;
        } else {
            gui.onGameEvent(GameStatus.ILLEGAL, "无棋可悔");
            return false;
        }
    }

    /** 认输：立即结束对局并停止引擎搜索。 */
    public synchronized void resignGame() {
        if (game == null) return;
        if (game.isGameOver) {
            gui.onGameEvent(GameStatus.ILLEGAL, GAME_OVER_HINT);
            return;
        }
        player.stopSearch();
        game.clearStartPos();
        game.endPos = null;
        game.resign();
        gui.onGameEvent(GameStatus.LOSE, "你已认输，本局判负");
    }

    /**
     * 进入/退出复盘。进入时停掉正在进行的搜索，避免引擎结果落到复盘局面上；
     * 退出时按真实局面恢复等待状态，用户可以直接接着下棋。
     */
    public synchronized void setReviewMode(boolean review) {
        isReviewMode = review;
        pendingReviewHint = null;
        reviewHintBoard = null;
        if (game == null) return;
        if (state == ControllerState.WAITING_FOR_REVIEW_HINT) {
            // 退出复盘时若建议还在算，直接停掉；结果回来后 state 已不再匹配，会被丢弃
            player.stopSearch();
        }
        if (review) {
            if (state == ControllerState.WAITING_FOR_ENGINE_BESTMV
                    || state == ControllerState.WAITING_FOR_ENGINE_MULTIPV
                    || state == ControllerState.WAITING_FOR_USER_MULTIPV
                    || state == ControllerState.WAITING_FOR_REVIEW_HINT
                    || state == ControllerState.WAITING_FOR_EVAL) {
                player.stopSearch();
            }
            game.clearStartPos();
            game.clearSuggestedMoves();
        }
        state = game.currentBoard != null && !game.currentBoard.bRedGo
                ? ControllerState.WAITING_FOR_ENGINE
                : ControllerState.WAITING_FOR_USER;
    }

    /**
     * 复盘：让引擎分析"已经走了 moveIndex 手"的局面，给出该轮走方的推荐着法。
     * 想看"第 k 手该怎么走"，传 k-1：分析的就是第 k 手之前的局面。
     * 用固定的短 movetime，既不跟随难度档的浅搜，也不会像 go infinite 那样永不返回。
     *
     * @return false = 引擎正忙/不在复盘模式，调用方不要等回调
     */
    public synchronized boolean analyzeReviewPosition(int moveIndex, ReviewHintCallback cb) {
        if (closed || game == null || player == null || cb == null) return false;
        if (!isReviewMode) return false;
        ArrayList<Game.HistoryRecord> history = game.history;
        int n = history.size();
        if (n == 0) return false;

        int idx = Math.max(0, Math.min(moveIndex, n));
        Board startBoard = history.get(0).move.board;
        Board target = idx < n ? history.get(idx).move.board : game.currentBoard;
        if (target == null) return false;

        ArrayList<Move> prefix = new ArrayList<>();
        for (int i = 0; i < idx; i++) {
            prefix.add(history.get(i).move);
        }

        if (state == ControllerState.WAITING_FOR_REVIEW_HINT) {
            // 上一步的分析还没回来，直接停掉，回调由 pendingReviewHint 覆盖，旧结果会被丢弃
            player.stopSearch();
        } else if (state != ControllerState.WAITING_FOR_USER && state != ControllerState.WAITING_FOR_ENGINE) {
            return false;
        }

        pendingReviewHint = cb;
        reviewHintBoard = new Board(target);
        state = ControllerState.WAITING_FOR_REVIEW_HINT;

        int newSearchId = searchId++;
        reviewHintSearchId = newSearchId;
        SearchRequest sr = SearchRequest.searchRequest(
                newSearchId,
                startBoard,
                prefix,
                new Board(target),
                null,
                false,
                engineName,
                1);
        sr.setGoCmdOverride(REVIEW_HINT_GO_CMD);
        player.queueSearchRequest(sr);
        return true;
    }

    /**
     * 复盘"从这步重下"：退回到第 moveIndex 手之后的局面，并清掉终局/认输标记。
     * 不走 stepBack()，因为认输局面不允许悔棋，而复盘重下必须能回到认输前。
     */
    public synchronized boolean rewindTo(int moveIndex) {
        if (closed || game == null) return false;
        if (isReviewMode) setReviewMode(false);
        int target = Math.max(0, moveIndex);
        game.clearGameOver();
        int guard = 0;
        while (game.history.size() > target && guard++ < 1000) {
            Game.HistoryRecord record = game.undoMove();
            if (record == null) break;
        }
        state = game.currentBoard.bRedGo ? ControllerState.WAITING_FOR_USER
                : ControllerState.WAITING_FOR_ENGINE;
        gui.onGameEvent(GameStatus.MOVE,
                game.history.isEmpty() ? "已回到开局" : "已回到第 " + target + " 手");
        return true;
    }

    // computer to play his turn
    public synchronized void computerForward() {
        if (closed) return;
        // 复盘中棋盘是历史局面，绝不能让引擎在这个局面上落子
        if (isReviewMode) return;
        if (game.isGameOver) {
            gui.onGameEvent(GameStatus.ILLEGAL, GAME_OVER_HINT);
            return;
        }
        if (state == ControllerState.WAITING_FOR_USER) {
            // play only plays the black
            gui.onGameEvent(GameStatus.ILLEGAL, "该红方出子");
            return;
        }
        if (state != ControllerState.WAITING_FOR_ENGINE) {
            // play only plays the black
            gui.onGameEvent(GameStatus.ILLEGAL, "搜索中，请稍候或闪电出着");
            return;
        }

        if(settings.getOpenbook()) {
            // 限制开局库：弱手档（新手/入门）不走谱，否则 depth 3 的对手照着棋谱下，
            // "难度"就名不副实；开局库也只在前 12 回合生效。
            AiTier tier = settings.resolveAiTier();
            boolean allowBook = tier == null || !tier.getUseWeakPlay();
            if (allowBook && game.currentBoard.rounds <= 12) {
                // search openbook first
                gui.onGameEvent(GameStatus.UPDATEUI, "检索开局库...");

                long vkey = game.currentBoard.getZobrist(isRedTurn());
                List<BookData> bookData = bhBook.query(vkey, isRedTurn(), OpenBook.SortRule.BEST_SCORE);
                if (bookData != null && bookData.size() > 0) {
                    int idx = 0;
                    if(game.currentBoard.rounds <= random_before_max_rounds && settings.getRandom_move()) {
                        // 如果在前12步，那么可以随机选择一个着法
                        idx =  (int) (Math.random() * bookData.size());
                    }
                    Log.d("GameController", "Openbook hit: size = " + bookData.size() + "; bestmove = " + bookData.get(0).getMove() + "; currentMove = " + bookData.get(idx).getMove());
                    computerMovePiece(bookData.get(idx).getMove());
                    return;
                }
            }
        }

        if (settings.getGo_infinite()) {
            gui.onGameEvent(GameStatus.UPDATEUI, "无限搜索着法中, 须闪电出着!");
        } else {
            gui.onGameEvent(GameStatus.UPDATEUI, "搜索着法中...");
        }
        state = ControllerState.WAITING_FOR_ENGINE_BESTMV;

        // trigger searchrequest, engine will call notifySearchResult for bestmove
        queueSearch(settings.getRandom_move() ? 3 : 1);
    }

    public synchronized void computerAskForMultiPV() {
        if (state == ControllerState.WAITING_FOR_ENGINE_MULTIPV) {
            gui.onGameEvent(GameStatus.ILLEGAL, "搜索变着中,请稍候或闪电出着");
            return;
        }
        if (state == ControllerState.WAITING_FOR_ENGINE_BESTMV) {
            // play only plays the black
            gui.onGameEvent(GameStatus.ILLEGAL, "电脑正在出着,请稍候或闪电出着");
            return;
        }

        // 判断当前的状态，如果是红方出着，那么悔棋一步；如果无法悔棋，则无法变着
        if (state == ControllerState.WAITING_FOR_USER) {
            // undo
            boolean result = stepBack();
            if (!result) {
                gui.onGameEvent(GameStatus.ILLEGAL, "该红方出着，无法变着");
                return;
            }
        }

        // 最后检查目前的状态是否是等待引擎出着
        if (state != ControllerState.WAITING_FOR_ENGINE) {
            Log.d("GameController", "Invalid state, computerAskForMultiPV should not be called now." + state);
            gui.onGameEvent(GameStatus.ILLEGAL, "黑方出招时方可变着");
            return;
        }

        // 开始搜索中
        if (settings.getGo_infinite()) {
            gui.onGameEvent(GameStatus.UPDATEUI, "无限搜索变着中, 须闪电出着!");
        } else {
            gui.onGameEvent(GameStatus.UPDATEUI, "搜索变着中...");
        }
        state = ControllerState.WAITING_FOR_ENGINE_MULTIPV;
        multiPVs = Collections.emptyList();

        // trigger searchrequest, engine will call notifySearchResult for bestmove
        queueSearch(3);
    }


    public synchronized void playerAskForHelp() {
        if (isReviewMode) {
            gui.onGameEvent(GameStatus.ILLEGAL, "复盘中，请等这一步的引擎建议");
            return;
        }
        if (state == ControllerState.WAITING_FOR_USER_MULTIPV) {
            // play only plays the black
            gui.onGameEvent(GameStatus.ILLEGAL, "正在寻求帮助，请稍候或闪电出着");
            return;
        }
        if (state != ControllerState.WAITING_FOR_USER) {
            // play only plays the black
            gui.onGameEvent(GameStatus.ILLEGAL, "己方出招时方可寻求帮助");
            return;
        }

        // 开始搜索中
        if (settings.getGo_infinite()) {
            gui.onGameEvent(GameStatus.UPDATEUI, "无限寻求帮助中, 须闪电出着!");
        } else {
            gui.onGameEvent(GameStatus.UPDATEUI, "寻求帮助中...");
        }
        state = ControllerState.WAITING_FOR_USER_MULTIPV;
        multiPVs = Collections.emptyList();

        // trigger searchrequest, engine will call notifySearchResult for bestmove
        queueSearch(3);
    }

    /*
     * 以初始局面+着法历史的方式发起搜索请求，便于引擎识别重复局面
     */
    private void queueSearch(int numPV) {
        queueSearch(numPV, null);
    }

    /** @param goCmdOverride 本次搜索专用的 go 命令，null = 用全局设置 */
    private void queueSearch(int numPV, String goCmdOverride) {
        searchStartTime = System.currentTimeMillis();
        Board startBoard = game.history.isEmpty() ? game.currentBoard : game.history.get(0).move.board;
        SearchRequest sr = SearchRequest.searchRequest(
                searchId++,
                startBoard,
                game.getMoveList(),
                new Board(game.currentBoard),
                null,
                false,
                engineName,
                numPV);
        sr.setGoCmdOverride(goCmdOverride);
        player.queueSearchRequest(sr);
    }

    public synchronized void evalCurrentBoard() {
        if (!(state == ControllerState.WAITING_FOR_USER || state == ControllerState.WAITING_FOR_ENGINE)) {
            gui.onGameEvent(GameStatus.ILLEGAL, "等待出着时方可评估局面");
            return;
        }

        preEvalState = state;
        state = ControllerState.WAITING_FOR_EVAL;

        // trigger searchrequest, engine will call notifySearchResult for bestmove
        searchStartTime = System.currentTimeMillis();
        Board board = game.currentBoard;
        evalBoard = board;
        SearchRequest sr = SearchRequest.evalRequest(
                searchId++,
                board,
                engineName);
        player.queueSearchRequest(sr);
        // result will be returned by notifyEvalResult
    }

    public void touchPosition(@NotNull Position pos) {
        // 复盘时棋盘只是历史局面的显示，不允许摆子
        if (isReviewMode) {
            gui.onGameEvent(GameStatus.ILLEGAL, "复盘中，退出复盘后才能落子");
            return;
        }
        if (game.startPos == null) {
            // start position is empty
            if (Piece.isValid(game.currentBoard.getPieceByPosition(pos))) {
                // and the piece is valid
                game.setStartPos(pos);
                gui.onGameEvent(GameStatus.SELECT, "选择棋子");
            }
        } else {
            // startPos is not empty
            if (game.startPos.equals(pos)) {
                // click the same position, unselect
                game.clearStartPos();
                gui.onGameEvent(GameStatus.SELECT, "取消选择棋子");
                return;
            }

            // 判断pos是否是合法的move的终点
            Move tempMove = new Move(game.startPos, pos, game.currentBoard);
            boolean valid = Rule.isValidMove(tempMove, game.currentBoard);
            if (valid) {
                game.setEndPos(pos);

                // 非走棋状态，不允许走棋
                if (state != ControllerState.WAITING_FOR_USER && state != ControllerState.WAITING_FOR_ENGINE) {
                    Log.d("GameController", "非走棋状态，请稍候");
                    gui.onGameEvent(GameStatus.ILLEGAL, "非走棋状态，请稍候...");

                    // reset start/end position
                    game.startPos = null;
                    game.endPos = null;
                    return;
                }

                int piece = game.currentBoard.getPieceByPosition(game.startPos);
                // 确保棋子颜色和当前状态匹配
                if (state == ControllerState.WAITING_FOR_USER && !Piece.isRed(piece)) {
                    gui.onGameEvent(GameStatus.ILLEGAL, "该红方出着");
                    game.startPos = null;
                    game.endPos = null;
                    return;
                } else if (state == ControllerState.WAITING_FOR_ENGINE && Piece.isRed(piece)) {
                    gui.onGameEvent(GameStatus.ILLEGAL, "该黑方出着");
                    game.startPos = null;
                    game.endPos = null;
                    return;
                }

                doMoveAndUpdateStatus(null);
            } else {
                // clear start position
                game.startPos = null;
                gui.onGameEvent(GameStatus.ILLEGAL, "非法走法");
            }
        }
    }

    public void stopSearchNow() {
        // send "stop" to engine for "bestmove"
        if (state == ControllerState.WAITING_FOR_ENGINE_BESTMV || state == ControllerState.WAITING_FOR_ENGINE_MULTIPV) {
            player.stopSearch();
            gui.onGameEvent(GameStatus.SELECT, "闪电出着中...");
        } else if (state == ControllerState.WAITING_FOR_USER_MULTIPV) {
            player.stopSearch();
            gui.onGameEvent(GameStatus.SELECT, "停止寻求帮助...");
        } else {
            gui.onGameEvent(GameStatus.ILLEGAL, "无搜索任务");
        }
    }

    public void applyEngineSetting() {
        // apply settings to engine
        Log.d("GameController", "Apply engine settings");
        Map<String, String> uciOptions = new HashMap<>();
        uciOptions.put("Hash", String.valueOf(settings.getHash_size()));
        player.setUCIOptions(uciOptions);
    }


    public void computerMovePiece(String bestmove) {
        // validate the move
        Move move = new Move(game.currentBoard);
        boolean result = move.fromUCCIString(bestmove);

        if (result) {
            Log.d("GameController", "computer move: " + move.getChsString());

            game.setStartPos(move.fromPosition);
            game.setEndPos(move.toPosition);
            doMoveAndUpdateStatus(null);
        } else {
            Log.e("GameController", "Invalid move: " + bestmove);
            gui.onGameEvent(GameStatus.LOSE, "无路可走");
        }
    }

    public void processMultiPVInfos(String bestmove) {
        if (closed) return;
        List<PvInfo> snapshot = multiPVs;
        for (PvInfo pv : snapshot) {
            Log.d("GameController", "PV: " + pv);
        }
        if (snapshot.isEmpty()) {
            Move m = new Move(game.currentBoard);
            if (!m.fromUCCIString(bestmove)) {
                Log.e("GameController", "Invalid move: " + bestmove);
                gui.onGameEvent(GameStatus.LOSE, "无路可走");
                return;
            }
            ArrayList<Move> moves = new ArrayList<>();
            moves.add(m);
            snapshot = Collections.singletonList(new PvInfo(0, 0, 0, 0, 0, 0, 0, 0,
                    false, false, false, moves));
        }
        // Keep the list used for numbered choices separate from ongoing engine updates.
        suggestedPVs = snapshot;
        game.generateSuggestedMoves(snapshot);
        gui.onGameEvent(GameStatus.MULTIPV, "选择编号或直接移动棋子：");
    }

    public void selectMultiPV(int index) {
        List<PvInfo> snapshot = suggestedPVs;
        if (index < 0 || index >= snapshot.size()) return;
        Move move = game.getSuggestedMove(index);
        if (move != null) {
            game.clearSuggestedMoves();
            game.startPos = move.fromPosition;
            game.endPos = move.toPosition;
            doMoveAndUpdateStatus(snapshot.get(index));
        }
    }


    public void doMoveAndUpdateStatus(PvInfo pvinfo) {
        // game.startPos & game.endPos should be ready
        if (state != ControllerState.WAITING_FOR_USER && state != ControllerState.WAITING_FOR_ENGINE) {
            Log.e("GameController", "Invalid state, doMoveAndUpdateStatus should not be called now." + state);
            return;
        }

        // 已将死或困毙，只能悔棋或开新局
        if (game.isGameOver) {
            gui.onGameEvent(GameStatus.ILLEGAL, GAME_OVER_HINT);
            game.clearStartPos();
            game.endPos = null;
            return;
        }

        // check piece color to move
        int piece = game.currentBoard.getPieceByPosition(game.startPos);
        if (Piece.isRed(piece) != isRedTurn()) {
            Log.e("GameController", "Invalid move, piece color is not match");
            if (isRedTurn()) {
                gui.onGameEvent(GameStatus.ILLEGAL, "该红方出着");
            } else {
                gui.onGameEvent(GameStatus.ILLEGAL, "该黑方出着");
            }
            // reset start/end position
            game.startPos = null;
            game.endPos = null;
            return;
        }

        game.movePiece();

        // update controller status
        toggleTurn();

        // update game status after the move
        GameStatus status = game.updateGameStatus();

        // clear multipv status
        game.clearSuggestedMoves();

        // send notification to GUI
        if (status == GameStatus.CHECKMATE) {
            gui.onGameEvent(GameStatus.CHECKMATE, game.isStalemate ? "困毙！" : "将死！");
            // 对局结束：不再评估局面，也不再触发电脑自动走棋
            return;
        } else if (status == GameStatus.CHECK) {
            gui.onGameEvent(GameStatus.CHECK, "将军！");
        } else {
            if (pvinfo != null) {
                Log.d("GameController", "PV: " + pvinfo);

                // show multiPV infos
                Board b = new Board(game.currentBoard);
                ArrayList<Move> moves = pvinfo.pv;
                String desc = "预测着法：";
                for (int i = 1; i < moves.size() && i <= 4; i++) {
                    Move m = moves.get(i);
                    m.setBoard(b);
                    b.doMove(m);
                    desc += m.getChsString() + " ";
                }
                gui.onGameEvent(GameStatus.MOVE, desc);
            } else {
                gui.onGameEvent(GameStatus.MOVE, game.getLastMoveDesc());
            }
        }

        // start request to evaluate board status
        // result will be returned by notifyEvalResult
        // 解题模式下跳过：评估回调会在轮到黑方时唤起 computerForward，与题库脚本防守抢着。
        if (!quietMode) evalCurrentBoard();
    }

    protected void toggleTurn() {
        if (state == ControllerState.WAITING_FOR_USER) {
            state = ControllerState.WAITING_FOR_ENGINE;
        } else if (state == ControllerState.WAITING_FOR_ENGINE) {
            state = ControllerState.WAITING_FOR_USER;
        } else {
            Log.e("GameController", "Invalid state, toggleTurn should not be called now." + state);
        }
    }

    @Override
    public void reportEngineError(String errMsg) {
        Log.d("GameController", "Engine error: " + errMsg);
        // 核验请求等不到结果会让界面一直卡在"核验中"，这里直接把它判成未确认
        MateVerifyCallback verify = pendingMateVerify;
        pendingMateVerify = null;
        if (verify != null) {
            if (gui != null) gui.runOnUIThread(() -> verify.onMateVerified(false, null));
            else verify.onMateVerified(false, null);
        }
        // 复盘建议同样不能无限等
        ReviewHintCallback reviewHint = pendingReviewHint;
        pendingReviewHint = null;
        reviewHintBoard = null;
        if (reviewHint != null) {
            if (gui != null) gui.runOnUIThread(() -> reviewHint.onReviewHint(null, null, null, false, 0));
            else reviewHint.onReviewHint(null, null, null, false, 0);
        }
        if (closed) return;
        mainHandler.post(() -> {
            if (closed) return;
            if (state == ControllerState.WAITING_FOR_EVAL) state = preEvalState;
            else if (state != ControllerState.MANUAL_MODE && game != null && game.currentBoard != null)
                state = game.currentBoard.bRedGo ? ControllerState.WAITING_FOR_USER
                        : ControllerState.WAITING_FOR_ENGINE;
            // The raw message is a Java/exception string; keep it in the log and give the user
            // an actionable hint. A stopped engine is not restarted automatically by design:
            // repeated restarts against a broken engine would just thrash.
            gui.onGameEvent(GameStatus.ILLEGAL, "引擎已停止，请重新走子或开新局");
        });
    }

    @Override
    public void notifyEngineName(String engineName) {
        Log.d("GameController", "Engine name: " + engineName);
        this.engineInfo = engineName;
    }

    @Override
    public void notifyDepth(int id, int depth) {
        Log.d("GameController", "Depth: " + depth);
    }

    @Override
    public void notifyCurrMove(int id, Board board, Move m, int moveNr) {
        Log.d("GameController", "Current move: " + m.getUCCIString());
    }

    @Override
    public void notifyPV(int id, Board board, ArrayList<PvInfo> pvInfos, Move ponderMove) {
        if (closed) return;
        // Serialize publication with close(), without holding this lock while shutting down.
        synchronized (pvLock) {
            if (closed) return;
            multiPVs = Collections.unmodifiableList(new ArrayList<>(pvInfos));
            multiPVsSearchId = id;
        }
        Log.d("GameController", "PV: " + multiPVs);
    }

    @Override
    public void notifyStats(int id, long nodes, int nps, long tbHits, int hash, int time, int seldepth) {
        Log.d("GameController", "Stats: nodes=" + nodes + ", nps=" + nps + ", tbHits=" + tbHits + ", hash=" + hash + ", time=" + time + ", seldepth=" + seldepth);
    }

    @Override
    public void notifyBookInfo(int id, String bookInfo, ArrayList<Move> moveList, String eco, int distToEcoTree) {
        Log.d("GameController", "Book info: bookInfo=" + bookInfo + ", eco=" + eco + ", distToEcoTree=" + distToEcoTree);
    }

    @Override
    public void notifySearchResult(int searchId, String bestMove, String nextPonderMove) {
        if (closed) return;
        // engine返回bestmove, 有3种情况，一种是电脑搜索走棋的结果，一种是红方寻求帮助的结果，一种是电脑被强制要求变着的结果

        Log.d("GameController", "Search result: bestMove=" + bestMove + ", nextPonderMove=" + nextPonderMove);
        searchEndTime = System.currentTimeMillis();

        // 解题核验优先：这次搜索是我们自己发起的，结果直接交给回调，不要走电脑走棋那条路
        MateVerifyCallback verify = pendingMateVerify;
        if (verify != null) {
            pendingMateVerify = null;
            state = ControllerState.WAITING_FOR_ENGINE;
            boolean mating = false;
            List<PvInfo> snapshot = multiPVs;
            if (snapshot != null && !snapshot.isEmpty() && snapshot.get(0) != null
                    && multiPVsSearchId == searchId) {
                PvInfo top = snapshot.get(0);
                mating = PuzzleJudge.INSTANCE.engineProvesRedMate(top.isMate(), top.getScore());
            } else {
                // 核验结果只在"这次搜索的 PV"上成立；空快照/旧快照一律不放行，但要把原因记下来
                Log.d("GameController", "Mate verify: no usable PV, snapshotEmpty="
                        + (snapshot == null || snapshot.isEmpty())
                        + ", pvId=" + multiPVsSearchId + ", searchId=" + searchId);
            }
            Log.d("GameController", "Mate verify: mating=" + mating + ", bestDefense=" + bestMove);
            // 回调里可能要摆子（走防守），放到 UI 线程上做，和 movePiece 串行
            final boolean matingResult = mating;
            final String defense = bestMove;
            if (gui != null) {
                gui.runOnUIThread(() -> verify.onMateVerified(matingResult, defense));
            } else {
                verify.onMateVerified(matingResult, defense);
            }
            return;
        }

        // 复盘建议：这次搜索是我们为某个历史局面发起的，结果只交给回调
        if (state == ControllerState.WAITING_FOR_REVIEW_HINT) {
            if (searchId != reviewHintSearchId) {
                // 切换步骤时 stopSearch 产生的旧 bestmove，丢掉，别污染当前这一步
                Log.d("GameController", "Review hint: stale result ignored, searchId="
                        + searchId + ", expected=" + reviewHintSearchId);
                return;
            }
            ReviewHintCallback hint = pendingReviewHint;
            pendingReviewHint = null;
            Board hintBoard = reviewHintBoard;
            reviewHintBoard = null;
            state = game != null && game.currentBoard != null && !game.currentBoard.bRedGo
                    ? ControllerState.WAITING_FOR_ENGINE : ControllerState.WAITING_FOR_USER;
            if (hint == null) return;

            List<PvInfo> pvSnapshot = multiPVs;
            PvInfo top = null;
            if (pvSnapshot != null && !pvSnapshot.isEmpty()
                    && pvSnapshot.get(0) != null && multiPVsSearchId == searchId) {
                top = pvSnapshot.get(0);
            }
            String bestChs = null;
            String bestUcci = null;
            String pvChs = "";
            boolean isMate = false;
            int scoreCp = 0;
            if (top != null && top.pv != null && !top.pv.isEmpty() && hintBoard != null) {
                isMate = top.isMate();
                scoreCp = top.getScore();
                bestUcci = top.pv.get(0) == null ? null : top.pv.get(0).getUCCIString();
                Board b = new Board(hintBoard);
                int limit = Math.min(top.pv.size(), 4);
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < limit; i++) {
                    Move m = top.pv.get(i);
                    if (m == null) break;
                    m.setBoard(b);
                    String chs = m.getChsString();
                    if (i == 0) bestChs = chs;
                    if (i > 0) sb.append(" ");
                    sb.append(chs);
                    b.doMove(m);
                }
                pvChs = sb.toString();
            }
            final String fBest = bestChs;
            final String fBestUcci = bestUcci;
            final String fPv = pvChs;
            final boolean fMate = isMate;
            final int fScore = scoreCp;
            if (gui != null) {
                gui.runOnUIThread(() -> hint.onReviewHint(fBestUcci, fBest, fPv, fMate, fScore));
            } else {
                hint.onReviewHint(fBestUcci, fBest, fPv, fMate, fScore);
            }
            return;
        }

        if (state == ControllerState.WAITING_FOR_USER_MULTIPV) {
            // 红方寻求帮助
            // 把multiPV的结果显示在界面上，让用户选择
            state = ControllerState.WAITING_FOR_USER;
            gui.runOnUIThread(() -> processMultiPVInfos(bestMove));
        } else if (state == ControllerState.WAITING_FOR_ENGINE_MULTIPV) {
            // 电脑被强制要求变着
            // 把multiPV的结果显示在界面上，让用户选择
            state = ControllerState.WAITING_FOR_ENGINE;
            gui.runOnUIThread(() -> processMultiPVInfos(bestMove));
        } else if (state == ControllerState.WAITING_FOR_ENGINE_BESTMV) {
            // 电脑发起的请求，走下一步棋子
            state = ControllerState.WAITING_FOR_ENGINE;
            // 如果设置了引擎的随机性，则从multiPV中随机选择一个着法。这个只针对前12步有效，后期不让电脑随机选择，否则棋力降低太多
            List<PvInfo> snapshot = multiPVs;
            if (settings.getRandom_move() && !snapshot.isEmpty() && game.currentBoard.rounds <= random_before_max_rounds) {
                int idx = (int) (Math.random() * snapshot.size());
                String randomMove = snapshot.get(idx).pv.get(0).getUCCIString();
                gui.runOnUIThread(() -> computerMovePiece(randomMove));
                Log.d("GameController", "Search result: bestMove=" + bestMove + ", randomMove=" + randomMove);
            } else {
                gui.runOnUIThread(() -> computerMovePiece(bestMove));
                Log.d("GameController", "Search result: bestMove=" + bestMove);
            }
        }
    }

    @Override
    public void notifyEvalResult(int searchId, float eval) {
        if (closed) return;
        if (isReviewMode) {
            // 复盘期间不写回评估，也不要在历史局面上触发电脑走子
            if (state == ControllerState.WAITING_FOR_EVAL) state = preEvalState;
            return;
        }
        Log.d("GameController", "Eval result: eval=" + eval);
        // 写回被评估的那个局面(而不是此刻的currentBoard)，并在UI线程上写，与movePiece串行
        Board evaluated = evalBoard;
        gui.runOnUIThread(() -> {
                if (closed) return;
                if (evaluated != null) {
                    evaluated.score = eval;
                }
                gui.onGameEvent(GameStatus.UPDATEUI);
        });

        // restore state
        state = preEvalState;

        // auto nextstep for computer if applicable
        if (isAutoPlay && isComputerPlaying && isBlackTurn()) {
            // 因为要显示预测着法，所以让电脑延迟500s走棋
            mainHandler.postDelayed(this::computerForward, 500);
        }

    }

    @Override
    public void notifyEngineInitialized() {
        Log.d("GameController", "Engine initialized");
    }

    public void swapSides() {
        // search openbook first
        long vkey = game.currentBoard.getZobrist(isRedTurn());
        List<BookData> bookData = bhBook.query(vkey, isRedTurn(), OpenBook.SortRule.BEST_SCORE);
        // iterate bookData one by one
        for (BookData bd : bookData) {
            Log.d("GameController", "Openbook hit: " + bd.getMove());
        }
    }

    public int getMultiPVSize() {
        return suggestedPVs.size();
    }

    public void saveGameStatus() {
        // save game status
        try {
            game.saveToFile(ChessApp.getContext(), saveFileName);
            Log.d("GameController", "Game status saved");
        } catch (IOException e) {
            Log.e("GameController", "Failed to save game status" + e);
        }
    }

    public void loadGameStatus() {
        // load game status
        try {
            game = Game.loadFromFile(ChessApp.getContext(), saveFileName);
            if (game.currentBoard.bRedGo) {
                state = ControllerState.WAITING_FOR_USER;
            } else {
                state = ControllerState.WAITING_FOR_ENGINE;
            }
            Log.d("GameController", "Game status loaded");
        } catch (IOException e) {
            Log.e("GameController", "Failed to load game status: " + e);
        } catch (ClassNotFoundException e) {
            Log.e("GameController", "Failed to load game status: " + e);
        }
    }
}
