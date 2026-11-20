package com.zfdang.chess.gamelogic;

import android.content.Context;
import android.util.Log;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

public class Game implements Serializable {
    private static final long serialVersionUID = 1L;

    /** 学习中心那盘棋的默认存档名。首页休闲对弈用另一个存档位（或干脆不存），互不覆盖。 */
    public static final String SAVE_FILENAME = "GameSaveFile";

    //  create public data class HistoryRecord
    public static class HistoryRecord implements Serializable {
        private static final long serialVersionUID = 1L;

        public Move move;
        public String ucciString;
        public String chsString;
        public boolean isRedMove;

        public HistoryRecord() {
            move = null;
            ucciString = "";
            chsString = "";
            isRedMove = false;
        }

        // create constructor
        public HistoryRecord(Move move, String ucciString, String chsString, boolean isRedMove) {
            this.move = move;
            this.ucciString = ucciString;
            this.chsString = chsString;
            this.isRedMove = isRedMove;
        }

        public String getChsString(){
            return chsString;
        }
    }

    // history和currentBoard会被绘制线程读取：只整体替换引用，不原地修改(copy-on-write)
    public volatile ArrayList<HistoryRecord> history = new ArrayList<>();

    public volatile Board currentBoard = null;
    public transient Move currentMove = null;
    public transient Position startPos =  null;
    public transient Position endPos = null;
    // 这两个列表会被绘制线程读取，因此只整体替换、不原地修改，避免ConcurrentModificationException
    public transient volatile List<Position> possibleToPositions = new ArrayList<>();
    public transient volatile List<Move> suggestedMoves = new ArrayList<>();

    public boolean isGameOver = false;
    public boolean isCheckMate = false;
    // 困毙：未被将军但无子可走，同样判负
    public boolean isStalemate = false;
    // 认输：用户主动结束对局
    public boolean isResigned = false;

    public Game(boolean isRedGoFirst){
        initGame(isRedGoFirst);
    }

    public void initGame(boolean isRedGoFirst)
    {
        currentBoard = new Board();
        currentBoard.bRedGo = isRedGoFirst;
        resetGameOver();

        startPos = null;
        endPos = null;
    }

    public void movePiece() {
        if(startPos == null || endPos == null) {
            Log.d("Game", "Invalid move, startPos or endPos is null");
            return;
        }

        int piece = currentBoard.getPieceByPosition(startPos);

        // save to history: boards are never mutated after being published (copy-on-write),
        // so the pre-move board can be shared with the history record without copying
        Board before = currentBoard;
        Move m = new Move(new Position(startPos.x, startPos.y), new Position(endPos.x, endPos.y), before);
        String chsString = m.getChsString();
        String ucciString = m.getUCCIString();
        HistoryRecord record = new HistoryRecord(m, ucciString, chsString, Piece.isRed(piece));
        ArrayList<HistoryRecord> newHistory = new ArrayList<>(history);
        newHistory.add(record);

        // move piece on a copy, then publish the new board and history
        Board next = new Board(before);
        currentMove = new Move(startPos, endPos, next);
        next.doMove(currentMove);
        currentBoard = next;
        history = newHistory;

        Log.d("Game", "Move piece " + Piece.getNameByValue(piece) + " from " + startPos.toString() + " to " + endPos.toString());

        // clear startPos and endPos
        startPos = null;
        endPos = null;
        possibleToPositions = new ArrayList<>();
    }

    public HistoryRecord undoMove(){
        if(history.size() > 0){
            ArrayList<HistoryRecord> newHistory = new ArrayList<>(history);
            HistoryRecord record = newHistory.remove(newHistory.size()-1);
            currentBoard = new Board(record.move.board);
            history = newHistory;
            currentMove = null;
            resetGameOver();
            clearStartPos();
            endPos = null;
            clearSuggestedMoves();
            return record;
        }
        return null;
    }

    public void clearHistory() {
        history = new ArrayList<>();
    }

    private void resetGameOver() {
        isGameOver = false;
        isCheckMate = false;
        isStalemate = false;
        isResigned = false;
    }

    /** 认输：直接结束对局。 */
    public void resign() {
        isGameOver = true;
        isCheckMate = false;
        isStalemate = false;
        isResigned = true;
    }

    /** 复盘"从这步重下"：清掉终局/认输标记，让对局重新可以走子。 */
    public void clearGameOver() {
        resetGameOver();
    }

    public GameStatus updateGameStatus(){
        // 走完一步后 currentBoard.bRedGo 就是需要判断的一方，恢复存档时同样成立。
        // 原来依赖 currentMove（只有本次会话走过棋才有值），导致重开 App 后被将死的局面
        // 永远不会再判终局，界面依旧提示"等待红方走棋"。
        return evaluatePositionStatus();
    }

    /**
     * 用当前局面判断"轮到的一方"是否被将军 / 将死 / 困毙。
     * 残局摆子没有将帅时无法判断，返回 MOVE。
     */
    public GameStatus evaluatePositionStatus() {
        if (currentBoard == null) return GameStatus.MOVE;
        boolean redToMove = currentBoard.bRedGo;
        int king = redToMove ? Piece.WSHUAI : Piece.BJIANG;
        Position pos = Rule.findJiangShuaiPos(king, currentBoard);
        if (pos == null) {
            return GameStatus.MOVE;
        }
        boolean isCheck = Rule.isJiangShuaiInDanger(king, pos, currentBoard);
        boolean noLegalMove = !Rule.hasLegalMove(redToMove, currentBoard);

        if (noLegalMove) {
            isGameOver = true;
            isCheckMate = isCheck;
            isStalemate = !isCheck;
            return GameStatus.CHECKMATE;
        }
        return isCheck ? GameStatus.CHECK : GameStatus.MOVE;
    }

    public boolean generateSuggestedMoves(List<PvInfo> multiPVs) {
        // process multiPV infos
        List<Move> newMoves = new ArrayList<>();
        for(PvInfo pvinfo : multiPVs) {
            Move move = new Move(currentBoard);
            ArrayList<Move> moves = pvinfo.pv;
            if(moves.size() > 0) {
                Move firstMove = moves.get(0);
                move.fromPosition = firstMove.fromPosition;
                move.toPosition = firstMove.toPosition;
                newMoves.add(move);
            }
        }
        suggestedMoves = newMoves;
        return true;
    }

    public Move getSuggestedMove(int index){
        List<Move> moves = suggestedMoves;
        if(index >= 0 && index < moves.size()){
            return moves.get(index);
        }
        return null;
    }

    public void clearSuggestedMoves(){
        suggestedMoves = new ArrayList<>();
    }

    public ArrayList<Move> getMoveList(){
        ArrayList<Move> moveList = new ArrayList<>();
        for(HistoryRecord record : history){
            moveList.add(record.move);
        }
        return moveList;
    }

    public void setStartPos(Position pos) {
        this.startPos = pos;
        this.possibleToPositions = Rule.PossibleToPositions(currentBoard.getPieceByPosition(pos), pos.x, pos.y, currentBoard);
    }

    public void setEndPos(Position pos) {
        this.endPos = pos;
    }

    public String getLastMoveDesc(){
        if(history.size() == 0){
            return "";
        }
        HistoryRecord record = history.get(history.size()-1);
        return record.chsString;
    }

    public void clearStartPos(){
        this.startPos = null;
        this.possibleToPositions = new ArrayList<>();
    }

    public void saveToFile(Context context) throws IOException {
        saveToFile(context, SAVE_FILENAME);
    }

    public void saveToFile(Context context, String fileName) throws IOException {
        try (ObjectOutputStream oos = new ObjectOutputStream(context.openFileOutput(fileName, Context.MODE_PRIVATE))) {
            oos.writeObject(this);
        }
    }

    public static Game loadFromFile(Context context) throws IOException, ClassNotFoundException {
        return loadFromFile(context, SAVE_FILENAME);
    }

    public static Game loadFromFile(Context context, String fileName) throws IOException, ClassNotFoundException {
        try (ObjectInputStream ois = new ObjectInputStream(context.openFileInput(fileName))) {
            Game game =  (Game) ois.readObject();
            game.possibleToPositions = new ArrayList<>();
            game.suggestedMoves = new ArrayList<>();
            return game;
        }
    }
}
