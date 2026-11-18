#!/usr/bin/env python3
"""题库结构校验（CI 门禁）。

只做"结构性"检查，不重算棋：确保每道题的正解在它自己的局面上是**能走通的**。
历史教训：v1 题库最后 1/3 的题目正解与局面坐标错位（正解首着的起点是空格），
用户走对也会被判错并悔棋。这类数据一旦进包，训练模式直接不可用。

用法:
    python tools/pipe/verify_bank.py app/src/main/assets/study/puzzles_mate.json
退出码 0 = 通过，1 = 有结构性错误。
"""
import json
import sys

RED = set("RNBAKCP")
BLACK = set("rnbakcp")


def parse_board(fen: str) -> dict:
    rows = fen.split()[0].split("/")
    if len(rows) != 10:
        raise ValueError(f"FEN 行数不是 10: {fen}")
    board = {}
    for r, row in enumerate(rows):
        x = 0
        for ch in row:
            if ch.isdigit():
                x += int(ch)
            else:
                board[(x, r)] = ch
                x += 1
        if x != 9:
            raise ValueError(f"FEN 第 {r} 行宽度不是 9: {fen}")
    return board


def check(puzzle: dict) -> list:
    """返回该题的问题列表（空 = 通过）。"""
    problems = []
    fen = puzzle.get("fen", "")
    parts = fen.split()
    if len(parts) < 2 or parts[1] != "w":
        problems.append("先手不是红方（w）")
        return problems
    try:
        board = parse_board(fen)
    except ValueError as e:
        return [str(e)]

    sol = puzzle.get("solution") or []
    steps = puzzle.get("steps", 0)
    if not sol:
        problems.append("正解为空")
        return problems
    if len(sol) not in (2 * steps - 1, 2 * steps):
        problems.append(f"正解长度 {len(sol)} 与步数 {steps} 不匹配")

    for i, mv in enumerate(sol):
        if len(mv) != 4:
            problems.append(f"第 {i} 手格式非法: {mv}")
            return problems
        fx, fy = ord(mv[0]) - 97, 9 - int(mv[1])
        tx, ty = ord(mv[2]) - 97, 9 - int(mv[3])
        if not (0 <= fx <= 8 and 0 <= tx <= 8 and 0 <= fy <= 9 and 0 <= ty <= 9):
            problems.append(f"第 {i} 手越界: {mv}")
            return problems
        piece = board.get((fx, fy))
        want_red = i % 2 == 0
        if piece is None:
            problems.append(f"第 {i} 手起点 {mv[:2]} 是空格")
            return problems
        if (piece in RED) != want_red:
            problems.append(f"第 {i} 手起点 {mv[:2]} 棋子颜色不符: {piece}")
            return problems
        if board.get((tx, ty)) is not None and ((board[(tx, ty)] in RED) == want_red):
            problems.append(f"第 {i} 手吃自己的子: {mv}")
            return problems
        del board[(fx, fy)]
        board[(tx, ty)] = piece
    return problems


def main() -> int:
    if len(sys.argv) != 2:
        print("用法: verify_bank.py <puzzles.json>")
        return 2
    path = sys.argv[1]
    data = json.load(open(path))
    puzzles = data.get("puzzles", [])
    if not puzzles:
        print(f"[FAIL] {path} 里没有题目")
        return 1

    bad = []
    for p in puzzles:
        problems = check(p)
        if problems:
            bad.append((p.get("id", "?"), problems))

    print(f"题库 {len(puzzles)} 题，结构性错误 {len(bad)} 题")
    for pid, problems in bad[:10]:
        print(f"  - {pid}: {'; '.join(problems)}")
    if bad:
        print("[FAIL] 存在结构性错误，禁止打包")
        return 1
    print("[OK] 全部题目正解与局面自洽")
    return 0


if __name__ == "__main__":
    sys.exit(main())
