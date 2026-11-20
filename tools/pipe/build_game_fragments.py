#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""从真实对局 PGN 中提取"名局片段"杀题（7 级以上打谱模块用）。

数据源（不随仓库提交，体积太大）：
    https://github.com/zfdang/chinese-chess-fish-android/blob/master/棋谱/pgns/WXF-41743games.pgns.zip
解压出 WXF-41743games.pgns 后运行：

    python tools/pipe/build_game_fragments.py WXF-41743games.pgns \
        app/src/main/assets/study/puzzles_mate.json

只收"红方最后一步把黑方走死"的对局（App 题库统一红先），
然后从终局往前截 1~5 步，各取若干条：
- 局面 = 终局前 2k-1 着；
- 正解 = 这 2k-1 着（和实战完全一致）；
- 来源 = 赛事 / 棋手 / 日期，题面显示为"名局片段"。

片段不重新做杀法搜索：终局本身就是实战走出来的将死/困毙，
截出来的正解线一定以"黑方无着可走"结束，能直接过 check_mate。
"""
import json
import re
import sys

import check_mate as rules
import tag_motifs

HEADER = re.compile(r'^\[(\w+)\s+"(.*)"\]\s*$')
MOVE = re.compile(r'^(\d+)\.\s*([A-Ia-i][0-9]-?[A-Ia-i][0-9])(?:\s+([A-Ia-i][0-9]-?[A-Ia-i][0-9]))?')

K_MAX = 5
PER_STEP = 12
PRIORITY = ("champion", "championship", "master", "league", "grandmaster", "olympiad")


def parse_games(path):
    """流式读取多局 PGN，逐局 yield (headers, moves)。"""
    headers, moves = {}, []
    with open(path, encoding="utf-8", errors="replace") as f:
        for raw in f:
            line = raw.strip()
            if not line:
                continue
            m = HEADER.match(line)
            if m:
                if "Game" in headers or moves:
                    if moves:
                        yield headers, moves
                    headers, moves = {}, []
                headers[m.group(1)] = m.group(2)
                continue
            for token in MOVE.finditer(line):
                for mv in token.groups()[1:]:
                    if mv:
                        moves.append(mv.replace("-", "").lower())
        if moves:
            yield headers, moves


def build_fen(board, red_to_move=True):
    rows = []
    for y in range(10):
        empty = 0
        row = ""
        for x in range(9):
            piece = board.get((x, y))
            if piece is None:
                empty += 1
            else:
                if empty:
                    row += str(empty)
                    empty = 0
                row += piece
        if empty:
            row += str(empty)
        rows.append(row)
    return "/".join(rows) + (" w" if red_to_move else " b") + " - - 0 1"


def replay(fen, moves, until):
    """从初始局面走 until 着，返回 (棋盘, 是否全程合法)。"""
    board = rules.parse(fen)
    for i in range(until):
        mv = moves[i]
        fx, fy = ord(mv[0]) - 97, 9 - int(mv[1])
        tx, ty = ord(mv[2]) - 97, 9 - int(mv[3])
        piece = board.get((fx, fy))
        red = i % 2 == 0
        if piece is None or rules.is_red(piece) != red:
            return None
        if not rules.pseudo_ok(board, fx, fy, tx, ty):
            return None
        nb = dict(board)
        nb.pop((fx, fy))
        nb[(tx, ty)] = piece
        if rules.kings_face(nb) or rules.king_attacked(nb, by_red=not red):
            return None
        board = nb
    return board


def source_of(headers):
    event = headers.get("Event", "").strip()
    red = headers.get("Red", "").strip()
    black = headers.get("Black", "").strip()
    date = headers.get("Date", "").strip()
    parts = [p for p in (event, f"{red} vs {black}", date) if p and p != "-"]
    return " · ".join(parts)


def pick_diverse(candidates, limit):
    """按赛事轮转取样：避免某一个赛事包掉整个档位。"""
    by_event = {}
    for item in sorted(candidates, key=lambda c: (not c["priority"], c["fen"])):
        event = item["source"].split(" · ")[0]
        by_event.setdefault(event, []).append(item)
    picked = []
    while len(picked) < limit and by_event:
        for event in list(by_event):
            if by_event[event]:
                picked.append(by_event[event].pop(0))
                if len(picked) >= limit:
                    break
            if not by_event[event]:
                del by_event[event]
    return picked


def main():
    if len(sys.argv) != 3:
        print("用法: build_game_fragments.py <games.pgns> <puzzles_mate.json>")
        return 2
    pgn_path, bank_path = sys.argv[1], sys.argv[2]

    bank = json.load(open(bank_path, encoding="utf-8"))
    puzzles = bank["puzzles"]
    existing_ids = {p["id"] for p in puzzles}
    existing_fens = {p["fen"] for p in puzzles}

    candidates = {k: [] for k in range(1, K_MAX + 1)}
    games = 0
    mated = 0
    for headers, moves in parse_games(pgn_path):
        games += 1
        if headers.get("Result") != "1-0":
            continue
        if len(moves) < 3 or len(moves) % 2 == 0:
            continue
        fen = headers.get("FEN") or "rnbakabnr/9/1c5c1/p1p1p1p1p/9/9/P1P1P1P1P/1C5C1/9/RNBAKABNR w - - 0 1"
        if not fen.split()[0].count("k") or not fen.split()[0].count("K"):
            continue
        end_board = replay(fen, moves, len(moves))
        if end_board is None:
            continue
        # 终局必须是黑方无着可走（将死或困毙），且红方确实是攻方；
        # 先用"黑将正被攻击"快速筛掉绝大多数的认输局，再跑完整合法着法检查。
        if not rules.king_attacked(end_board, by_red=True):
            continue
        if rules.has_legal_move(end_board, red=False):
            continue
        mated += 1
        priority = any(word in headers.get("Event", "").lower() for word in PRIORITY)
        for k in range(1, K_MAX + 1):
            start = len(moves) - (2 * k - 1)
            if start < 0:
                continue
            board = replay(fen, moves, start) if start else rules.parse(fen)
            if board is None:
                continue
            fragment_fen = build_fen(board, red_to_move=True)
            if fragment_fen in existing_fens:
                continue
            candidates[k].append({
                "fen": fragment_fen,
                "solution": moves[start:],
                "steps": k,
                "source": source_of(headers),
                "priority": priority,
            })

    added = 0
    for k in range(1, K_MAX + 1):
        # 优先大赛对局，按赛事轮转取样；不足就少给，不硬凑
        picked = pick_diverse(candidates[k], PER_STEP)
        for item in picked:
            pid = f"game-{k}-{added:03d}"
            while pid in existing_ids:
                pid += "x"
            existing_ids.add(pid)
            existing_fens.add(item["fen"])
            puzzles.append({
                "id": pid,
                "fen": item["fen"],
                "solution": item["solution"],
                "uciMate": k,
                "steps": k,
                "theme": "名局片段",
                "source": item["source"],
                "motifs": tag_motifs.compute(item),
            })
            added += 1

    tmp = bank_path + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(bank, f, ensure_ascii=False, separators=(",", ":"))
    import os
    os.replace(tmp, bank_path)
    print(f"扫描 {games} 局，终局将死 {mated} 局，写入名局片段 {added} 条")
    return 0


if __name__ == "__main__":
    sys.exit(main())
