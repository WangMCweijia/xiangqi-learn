#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""给题库写入中局战术主题标签（只读正解线，不重算棋）。

标签规则只看正解**第一着**，做到"标签说的是这道题第一手在干什么"，
避免把整条长杀里偶然出现的动作算成主题：

- discovery 闪击：第一着形成将军，但将军的子不是刚走的这个子（让开一条线）。
- sacrifice 先弃后取：第一着把车/马/炮送到对方能吃的位置，对方下一着真吃了。
  （后续用连杀收局；部分题会在杀前把子力吃回来。）
- exchange 兑子：第一着吃掉一个黑子，对方下一着就在这格吃回刚走的红子（兑掉防守子）。
- tempo 顿挫：第一着不将军也不吃子，是强制杀里的一手"等"，且这步本身不参与后面的杀线。
- pin 牵制：走完第一着，黑方有子被绝对牵制（动一步就露王），且刚走的子正攻击它。
- maneuver 腾挪：第一着不将军也不吃子，但这步挪出的起点或落点参与了后面的杀势
  （之后有红子走到这两格，或杀线正好穿过这两格）。
  挪了位置且用得上 → 腾挪；挪了位置只是等对方走 → 顿挫。两标签互斥。

标签是"这道题里确实发生了这个战术动作"，不是"这道题只考这个战术"，
所以一道题可以同时带多个标签。打标结果写进 JSON 的 motifs 字段，
check_motifs.py 会在 CI 里按同一套规则复算并比对，防止手改题库造成标签漂移。

用法:
    python tools/pipe/tag_motifs.py app/src/main/assets/study/puzzles_mate.json
"""
import importlib.util
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))

MOTIFS = ["discovery", "sacrifice", "exchange", "tempo", "pin", "maneuver"]

RED = set("RNBAKCP")
VALUE = {"R": 9, "N": 4, "C": 4, "A": 2, "B": 2, "P": 1, "K": 100}


def _load_check_mate():
    spec = importlib.util.spec_from_file_location("check_mate", os.path.join(HERE, "check_mate.py"))
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


cm = _load_check_mate()


def is_red(piece):
    return piece in RED


def apply_move(board, ucci):
    """走一步，返回 (新棋盘, 走的子, 被吃的子, 起点, 终点)。"""
    fx, fy = ord(ucci[0]) - 97, 9 - int(ucci[1])
    tx, ty = ord(ucci[2]) - 97, 9 - int(ucci[3])
    nb = dict(board)
    piece = nb.pop((fx, fy))
    captured = nb.get((tx, ty))
    nb[(tx, ty)] = piece
    return nb, piece, captured, (fx, fy), (tx, ty)


def king_pos(board, color):
    for pos, piece in board.items():
        if piece == color:
            return pos
    return None


def checkers(board):
    """当前给黑将将军的红子位置。"""
    king = king_pos(board, "k")
    if king is None:
        return []
    return [
        pos for pos, piece in board.items()
        if is_red(piece) and cm.pseudo_ok(board, pos[0], pos[1], king[0], king[1])
    ]


def pinned_black(board):
    """黑方被绝对牵制的子：拿掉它黑将就被红方攻击。"""
    out = []
    for pos, piece in list(board.items()):
        if is_red(piece):
            continue
        nb = dict(board)
        nb.pop(pos)
        if cm.king_attacked(nb, by_red=True):
            out.append((pos, piece))
    return out


def on_line_between(square, a, b):
    """square 是否严格落在 a、b 之间的横线或竖线上。"""
    x, y = square
    if a[0] == b[0] == x and min(a[1], b[1]) < y < max(a[1], b[1]):
        return True
    if a[1] == b[1] == y and min(a[0], b[0]) < x < max(a[0], b[0]):
        return True
    return False


def compute(puzzle):
    """返回这道题的中局战术标签（稳定排序）。"""
    board = cm.parse(puzzle["fen"])
    solution = puzzle.get("solution") or []
    tags = set()
    if not solution:
        return []

    board, piece, captured, origin, dest = apply_move(board, solution[0])
    giving_check = bool(checkers(board))
    quiet = (not giving_check) and captured is None

    # 闪击：将军的子不是刚走的子
    if giving_check and not any(pos == dest for pos in checkers(board)):
        tags.add("discovery")

    # 牵制：刚走的子攻击被绝对牵制的黑子
    if any(cm.pseudo_ok(board, dest[0], dest[1], pos[0], pos[1]) for pos, _ in pinned_black(board)):
        tags.add("pin")

    # 腾挪：安静的一手，但起点/落点参与了后面的杀势
    maneuver = False
    if quiet and len(solution) > 2:
        cur = board
        for j in range(1, len(solution)):
            cur, later_piece, _, _, later_dest = apply_move(cur, solution[j])
            if j % 2 != 0:
                continue
            king = king_pos(cur, "k")
            if king is None:
                continue
            checks = checkers(cur)
            if not checks:
                continue
            if later_dest in (origin, dest):
                maneuver = True
                break
            if any(on_line_between(dest, c, king) or on_line_between(origin, c, king) for c in checks):
                maneuver = True
                break
    if maneuver:
        tags.add("maneuver")
    elif quiet:
        tags.add("tempo")

    # 先弃后取 / 兑子：看对方下一着吃了什么
    if len(solution) > 1:
        nxt = solution[1]
        captured_square = (ord(nxt[2]) - 97, 9 - int(nxt[3]))
        victim = board.get(captured_square)
        if victim is not None and is_red(victim) and captured_square == dest:
            if VALUE.get(piece.upper(), 0) >= 4:
                tags.add("sacrifice")
            if captured is not None:
                tags.add("exchange")

    return [tag for tag in MOTIFS if tag in tags]


def main():
    if len(sys.argv) != 2:
        print("用法: tag_motifs.py <puzzles.json>")
        return 2
    path = sys.argv[1]
    with open(path, encoding="utf-8") as f:
        data = json.load(f)
    puzzles = data.get("puzzles", [])
    changed = 0
    for puzzle in puzzles:
        motifs = compute(puzzle)
        if puzzle.get("motifs") != motifs:
            puzzle["motifs"] = motifs
            changed += 1
    tmp = path + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        # 与题库流水线其它脚本一致：压缩成一行，避免整库格式漂移
        json.dump(data, f, ensure_ascii=False, separators=(",", ":"))
    os.replace(tmp, path)
    print(f"题库 {len(puzzles)} 题，更新标签 {changed} 题")
    return 0


if __name__ == "__main__":
    sys.exit(main())
