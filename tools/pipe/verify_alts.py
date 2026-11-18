#!/usr/bin/env python3
"""校验题库 alternatives（多解备选线）是否真能杀 —— 并给出可用作"另一条正解"的线。

为什么需要：
App 的解题判定原来只认 solution 这一条线。用户走了同样能杀的另一步，就被判错并悔棋
（"正确解法也提示错误"的主要来源之一）。要放宽判定，就必须先保证放进去的备选线是真的：
每条线自己走一遍，规则合法、走完黑方确实无着可走（将死或困毙），才算数。

判定标准（任何一条不满足即丢弃）：
  1. 红先，双方交替，步数为奇数（红方收尾）；
  2. 每步都符合同步规则，起点是轮到走的一方；
  3. 走完自己不被将军、不构成飞将（自将 / 送将的线不算杀法）；
  4. 最后一步之后黑方无任何合法着法；
  5. 不能提前杀死（提前出现黑方无着可走而线还没走完 → 数据截断，丢）。

用法:
  verify_alts.py <in.json>                 # 只体检，打印统计
  verify_alts.py <in.json> --clean <out>   # 体检并写出清洗后的题库
退出码: 0 = 没有非法备选线（清洗后仍为 0）；1 = 存在非法备选线（--clean 时写出的文件不含它们）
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
            n += (fx, y) in b
    else:
        step = 1 if tx > fx else -1
        for x in range(fx + step, tx, step):
            n += (x, fy) in b
    return n


def pseudo_ok(b, fx, fy, tx, ty):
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


def kings_face(b):
    rk = next((p for p, c in b.items() if c == "K"), None)
    bk = next((p for p, c in b.items() if c == "k"), None)
    if not rk or not bk or rk[0] != bk[0]:
        return False
    x = rk[0]
    lo, hi = min(rk[1], bk[1]), max(rk[1], bk[1])
    return all((x, y) not in b for y in range(lo + 1, hi))


def king_attacked(b, by_red):
    target = "k" if by_red else "K"
    pos = next((p for p, c in b.items() if c == target), None)
    if pos is None:
        return True
    for (fx, fy), c in b.items():
        if is_red(c) == by_red and pseudo_ok(b, fx, fy, pos[0], pos[1]):
            return True
    return False


def has_legal_move(b, red):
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
                if not king_attacked(nb, by_red=not red):
                    return True
    return False


def check_line(fen, moves):
    """走一条线，返回 (ok, 失败原因, 终结着数)。

    终结着数 = 黑方第一次无着可走时的着序号（从 0 计）；用于发现"提前杀死"。
    """
    if not moves:
        return False, "空线", None
    if len(moves) % 2 == 0:
        return False, "线长为偶数（不是红方收尾）", None
    b = parse(fen)
    mate_at = None
    for i, mv in enumerate(moves):
        if len(mv) < 4:
            return False, f"第{i}着格式非法:{mv}", mate_at
        fx, fy = ord(mv[0]) - 97, 9 - int(mv[1])
        tx, ty = ord(mv[2]) - 97, 9 - int(mv[3])
        piece = b.get((fx, fy))
        want_red = i % 2 == 0
        if piece is None or is_red(piece) != want_red:
            return False, f"第{i}着走子方不对/起点无子:{mv}", mate_at
        if not pseudo_ok(b, fx, fy, tx, ty):
            return False, f"第{i}着违反走子规则:{mv}", mate_at
        nb = dict(b)
        nb.pop((fx, fy))
        nb[(tx, ty)] = piece
        if kings_face(nb):
            return False, f"第{i}着造成飞将:{mv}", mate_at
        # 走完自己不被将军：by_red 是"被红方攻击"，所以查走子方的对家
        if king_attacked(nb, by_red=not want_red):
            return False, f"第{i}着送将/自将:{mv}", mate_at
        b = nb
        if not has_legal_move(b, red=not want_red) and mate_at is None:
            mate_at = i
    if mate_at is None:
        return False, "末步未终结", None
    if mate_at != len(moves) - 1:
        return False, f"第{mate_at}着已终结但线还有后着", mate_at
    return True, "", mate_at


def main():
    args = [a for a in sys.argv[1:]]
    clean_out = None
    if "--clean" in args:
        i = args.index("--clean")
        clean_out = args[i + 1]
        del args[i:i + 2]
    path = args[0]
    puzzles = json.load(open(path, encoding="utf-8"))["puzzles"]

    stats = {"puzzles": len(puzzles), "alt_total": 0, "alt_ok": 0, "alt_bad": 0,
             "dropped_puzzles": 0, "first_move_diff": 0, "slower": 0}
    bad_samples = []
    for p in puzzles:
        sol = p.get("solution") or []
        sol_first = sol[0] if sol else None
        kept = []
        for alt in p.get("alternatives") or []:
            stats["alt_total"] += 1
            ok, why, mate_at = check_line(p["fen"], alt)
            if not ok:
                stats["alt_bad"] += 1
                if len(bad_samples) < 15:
                    bad_samples.append((p["id"], why, alt[:4]))
                continue
            stats["alt_ok"] += 1
            if alt[0] != sol_first:
                stats["first_move_diff"] += 1
            # 比正解更长的杀法仍算赢，但记下来（提示"还能更快"的素材）
            if len(alt) > len(sol):
                stats["slower"] += 1
            kept.append(alt)
        if len(kept) != len(p.get("alternatives") or []):
            stats["dropped_puzzles"] += 1
        p["alternatives"] = kept
        # 首着可行集合：正解首着 + 所有备选首着（去重，App 用来放宽判定）
        p["firstMoves"] = sorted({sol_first} | {a[0] for a in kept}) if sol_first else []
        p["multi"] = len(kept) > 0

    print(json.dumps(stats, ensure_ascii=False))
    for s in bad_samples:
        print("  bad", s)
    if clean_out:
        if path.endswith(".json"):
            pass
        with open(clean_out, "w", encoding="utf-8") as f:
            json.dump({"version": 3, "puzzles": puzzles}, f, ensure_ascii=False, separators=(",", ":"))
        print("written:", clean_out, "puzzles:", len(puzzles))
    return 0 if stats["alt_bad"] == 0 else 1


if __name__ == "__main__":
    sys.exit(main())
