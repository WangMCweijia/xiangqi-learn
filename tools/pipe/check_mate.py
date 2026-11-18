#!/usr/bin/env python3
"""验证题库每一题的最后一步确实把黑方将死（不依赖引擎的独立复核）。

引擎重标只是"引擎说它是 mate"；这里用规则自己算一遍将死：
黑将被攻击 + 黑方没有任何合法着法能解除。

用法: check_mate.py <puzzles.json>
退出码: 0 = 全部将死；1 = 存在未将死的题
"""
import json
import sys

RED = set("RNBAKCP")
BLACK = set("rnbakcp")


def parse(fen):
    b = {}
    for r, row in enumerate(fen.split()[0].split("/")):
        x = 0
        for ch in row:
            if ch.isdigit():
                x += int(ch)
            else:
                b[(x, r)] = ch
                x += 1
    return b


def is_red(ch):
    return ch in RED


def count_between(b, fx, fy, tx, ty):
    n = 0
    if fx == tx:
        step = 1 if ty > fy else -1
        for y in range(fy + step, ty, step):
            n += (fx, y) in b
    else:
        step = 1 if tx > fx else -1
        for x in range(fx + step, tx, step):
            n += (x, fy) in b
    return n


def in_palace(x, y, red):
    if not 3 <= x <= 5:
        return False
    return 7 <= y <= 9 if red else 0 <= y <= 2


def kings_face(b):
    """飞将：两将在同一列且中间无子，对行棋方来说是非法局面。"""
    rk = next((p for p, c in b.items() if c == "K"), None)
    bk = next((p for p, c in b.items() if c == "k"), None)
    if not rk or not bk or rk[0] != bk[0]:
        return False
    x = rk[0]
    lo, hi = min(rk[1], bk[1]), max(rk[1], bk[1])
    return all((x, y) not in b for y in range(lo + 1, hi))


def pseudo_ok(b, fx, fy, tx, ty):
    piece = b.get((fx, fy))
    if piece is None or not (0 <= tx <= 8 and 0 <= ty <= 9):
        return False
    target = b.get((tx, ty))
    if target is not None and is_red(target) == is_red(piece):
        return False
    dx, dy = tx - fx, ty - fy
    adx, ady = abs(dx), abs(dy)
    red = is_red(piece)
    kind = piece.upper()

    if kind == "R":
        return (dx == 0 or dy == 0) and count_between(b, fx, fy, tx, ty) == 0
    if kind == "C":
        if not (dx == 0 or dy == 0):
            return False
        n = count_between(b, fx, fy, tx, ty)
        return n == 1 if target is not None else n == 0
    if kind == "N":
        if not ((adx == 1 and ady == 2) or (adx == 2 and ady == 1)):
            return False
        leg = (fx + (1 if dx > 0 else -1), fy) if adx == 2 else (fx, fy + (1 if dy > 0 else -1))
        return leg not in b
    if kind == "B":
        if adx != 2 or ady != 2:
            return False
        if (red and ty < 5) or (not red and ty > 4):
            return False
        return ((fx + tx) // 2, (fy + ty) // 2) not in b
    if kind == "A":
        return adx == 1 and ady == 1 and in_palace(tx, ty, red)
    if kind == "K":
        return adx + ady == 1 and in_palace(tx, ty, red)
    if kind == "P":
        if red:
            return (dx == 0 and dy == -1) or (fy <= 4 and dy == 0 and adx == 1)
        return (dx == 0 and dy == 1) or (fy >= 5 and dy == 0 and adx == 1)
    return False


def apply_move(b, mv):
    nb = dict(b)
    fx, fy = ord(mv[0]) - 97, 9 - int(mv[1])
    tx, ty = ord(mv[2]) - 97, 9 - int(mv[3])
    piece = nb.pop((fx, fy), None)
    nb[(tx, ty)] = piece
    return nb


def king_attacked(b, by_red):
    """by_red=True 检查黑将是否被红方攻击。"""
    target = "k" if by_red else "K"
    pos = next((p for p, c in b.items() if c == target), None)
    if pos is None:
        return True
    for (fx, fy), c in b.items():
        if is_red(c) == by_red and pseudo_ok(b, fx, fy, pos[0], pos[1]):
            return True
    return False


def has_legal_move(b, red):
    """red=True 表示轮到红方走。检查走完后自己不被将军、且不构成飞将。"""
    for (fx, fy), c in list(b.items()):
        if is_red(c) != red:
            continue
        for tx in range(9):
            for ty in range(10):
                if not pseudo_ok(b, fx, fy, tx, ty):
                    continue
                nb = dict(b)
                nb.pop((fx, fy))
                nb[(tx, ty)] = c
                if kings_face(nb):
                    continue
                # 走完后自己（red 方）不被攻击
                if not king_attacked(nb, by_red=not red):
                    return True
    return False


def main():
    path = sys.argv[1]
    puzzles = json.load(open(path))["puzzles"]
    bad = []
    for p in puzzles:
        b = parse(p["fen"])
        for mv in p["solution"]:
            b = apply_move(b, mv)
        # 最后一步是攻方收尾：黑方无着可走即为胜（将死或困毙都算，象棋两条都是赢）
        mated = not has_legal_move(b, red=False)
        if not mated:
            bad.append((p["id"], p["steps"], "末步未终结"))
    print(f"题目 {len(puzzles)} 道，末步未将死 {len(bad)} 道")
    for x in bad[:20]:
        print("  ", x)
    return 0 if not bad else 1


if __name__ == "__main__":
    sys.exit(main())
