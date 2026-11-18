#!/usr/bin/env python3
"""校验题库 solution 的每一步是否符合象棋走子规则（不只是"起点有子"）。

verify_bank.py 只检查了着法起点上有对应颜色的棋子，漏掉了走子规则本身。
若 PV 里某一步在规则上走不出来，App 播防守就会失败、用户之后的正确着法也就永远对不上正解。

用法: check_rules.py <puzzles.json>
退出码: 0 = 全部合法；1 = 存在非法着法
"""
import json
import sys

RED = set("RNBAKCP")
BLACK = set("rnbakcp")


def parse(fen):
    rows = fen.split()[0].split("/")
    b = {}
    for r, row in enumerate(rows):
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


def in_board(x, y):
    return 0 <= x <= 8 and 0 <= y <= 9


def in_palace(x, y, red):
    if not 3 <= x <= 5:
        return False
    return 7 <= y <= 9 if red else 0 <= y <= 2


def count_between(b, fx, fy, tx, ty):
    n = 0
    if fx == tx:
        step = 1 if ty > fy else -1
        for y in range(fy + step, ty, step):
            if (fx, y) in b:
                n += 1
    else:
        step = 1 if tx > fx else -1
        for x in range(fx + step, tx, step):
            if (x, fy) in b:
                n += 1
    return n


def legal(b, fx, fy, tx, ty):
    """棋盘 b 上从 (fx,fy) 走到 (tx,ty) 是否合法（含吃子判断）。"""
    piece = b.get((fx, fy))
    if piece is None or not in_board(tx, ty):
        return False
    target = b.get((tx, ty))
    if target is not None and is_red(target) == is_red(piece):
        return False
    dx, dy = tx - fx, ty - fy
    adx, ady = abs(dx), abs(dy)
    red = is_red(piece)
    kind = piece.upper()

    if kind == "R":  # 车
        if not (dx == 0 or dy == 0):
            return False
        return count_between(b, fx, fy, tx, ty) == 0
    if kind == "C":  # 炮
        if not (dx == 0 or dy == 0):
            return False
        n = count_between(b, fx, fy, tx, ty)
        return n == 1 if target is not None else n == 0
    if kind == "N":  # 马
        if not ((adx == 1 and ady == 2) or (adx == 2 and ady == 1)):
            return False
        if adx == 2:
            leg = (fx + (1 if dx > 0 else -1), fy)
        else:
            leg = (fx, fy + (1 if dy > 0 else -1))
        return leg not in b
    if kind == "B":  # 相/象
        if adx != 2 or ady != 2:
            return False
        if red and ty < 5:      # 相不过河
            return False
        if not red and ty > 4:
            return False
        return ((fx + tx) // 2, (fy + ty) // 2) not in b
    if kind == "A":  # 士/仕
        if adx != 1 or ady != 1:
            return False
        return in_palace(tx, ty, red)
    if kind == "K":  # 帅/将
        if adx + ady != 1:
            return False
        return in_palace(tx, ty, red)
    if kind == "P":  # 兵/卒
        if red:
            if dx == 0 and dy == -1:
                return True
            # 过河后可横走（红兵 y<=4 为已过河）
            return fy <= 4 and dy == 0 and adx == 1
        else:
            if dx == 0 and dy == 1:
                return True
            return fy >= 5 and dy == 0 and adx == 1
    return False


def main():
    path = sys.argv[1]
    puzzles = json.load(open(path))["puzzles"]
    bad = []
    for p in puzzles:
        b = parse(p["fen"])
        for i, mv in enumerate(p["solution"]):
            if len(mv) < 4:
                bad.append((p["id"], i, mv, "着法格式非法"))
                break
            fx, fy = ord(mv[0]) - 97, 9 - int(mv[1])
            tx, ty = ord(mv[2]) - 97, 9 - int(mv[3])
            piece = b.get((fx, fy))
            want_red = i % 2 == 0
            if piece is None or is_red(piece) != want_red:
                bad.append((p["id"], i, mv, "走子方不对/起点无子"))
                break
            if not legal(b, fx, fy, tx, ty):
                bad.append((p["id"], i, mv, "违反走子规则"))
                break
            del b[(fx, fy)]
            b[(tx, ty)] = piece
    print(f"题目 {len(puzzles)} 道，非法着法 {len(bad)} 道")
    for x in bad[:30]:
        print(f"  {x[0]} 第{x[1]}着 {x[2]} -> {x[3]}")
    json.dump([b[0] for b in bad], open("data/bad_rules.json", "w"))
    return 0 if not bad else 1


if __name__ == "__main__":
    sys.exit(main())
