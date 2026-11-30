#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""题库覆盖报表 + 门禁。

按 Curriculum.kt 的技能标签（步数区间 / 题材 / 战术主题 / 进攻方子力）
统计每个技能的可练题量，并给出缺口。

用法:
  python tools/pipe/coverage.py app/src/main/assets/study/puzzles_mate.json
  python tools/pipe/coverage.py ... --json data/coverage.json
  python tools/pipe/coverage.py ... --fail   # 低于阈值时退出码 1
"""
import argparse
import collections
import json
import sys

MAX_STEPS = 10
MIN_LEVEL, MAX_LEVEL = 1, 9

# 与 app/src/main/java/com/zfdang/chess/study/Curriculum.kt 的 TABLE 保持同步。
# 字段: id, domain, min_steps, max_steps, category, motif, theme, pieces
SKILLS = [
    # L1
    ("mate-1", "MATE", 1, 1, None, None, None, ""),
    ("endgame-1", "ENDGAME", 3, 4, "ENDGAME", None, None, ""),
    # L2
    ("mate-2", "MATE", 2, 2, None, None, None, ""),
    ("endgame-2", "ENDGAME", 3, 4, "ENDGAME", None, None, "RP"),
    # L3
    ("mate-3", "MATE", 2, 3, None, None, None, ""),
    ("endgame-3", "ENDGAME", 4, 5, "ENDGAME", None, None, "RC"),
    ("tactics-1", "TACTICS", 2, 4, None, "pin", None, ""),
    # L4
    ("mate-4", "MATE", 3, 3, None, None, None, ""),
    ("endgame-4", "ENDGAME", 5, 6, "ENDGAME", None, None, "CN"),
    ("tactics-2", "TACTICS", 3, 4, None, "discovery", None, ""),
    # L5
    ("mate-5", "MATE", 3, 4, None, None, None, ""),
    ("endgame-5", "ENDGAME", 5, 6, "ENDGAME", None, None, "RP"),
    ("tactics-3", "TACTICS", 4, 5, None, "exchange", None, ""),
    ("replay-1", "REPLAY", 1, 2, None, None, "名局片段", ""),
    # L6
    ("mate-6", "MATE", 4, 4, None, None, None, ""),
    ("endgame-6", "ENDGAME", 6, 8, "ENDGAME", None, None, "CN"),
    ("tactics-4", "TACTICS", 4, 7, None, "sacrifice", None, ""),
    ("replay-2", "REPLAY", 2, 3, None, None, "名局片段", ""),
    # L7
    ("mate-7", "MATE", 4, 5, None, None, None, ""),
    ("endgame-7", "ENDGAME", 7, 9, "ENDGAME", None, None, "RN"),
    ("tactics-5", "TACTICS", 5, 7, None, "tempo", None, ""),
    ("replay-3", "REPLAY", 3, 3, None, None, "名局片段", ""),
    # L8
    ("mate-8", "MATE", 5, 5, None, None, None, ""),
    ("endgame-8", "ENDGAME", 8, 10, "ENDGAME", None, None, ""),
    ("tactics-6", "TACTICS", 6, 10, None, "maneuver", None, ""),
    ("replay-4", "REPLAY", 4, 4, None, None, "名局片段", ""),
    # L9
    ("mate-9", "MATE", 6, 10, "MIDDLEGAME", None, None, ""),
    ("endgame-9", "ENDGAME", 8, 10, "ENDGAME", None, None, ""),
    ("tactics-7", "TACTICS", 7, 10, None, None, None, ""),
    ("replay-5", "REPLAY", 5, 5, None, None, "名局片段", ""),
]

# 目标题量：达到即视为"不再天天重复"（7 天窗口 × 每天 8 题 = 56，取 2 倍冗余）。
THRESHOLDS = {
    "MATE": 120,
    "ENDGAME": 40,
    "TACTICS": 80,
    "REPLAY": 60,
}
THRESHOLDS_OVERRIDE = {
    "mate-1": 60, "mate-2": 60, "mate-3": 90, "mate-4": 90,
    "endgame-7": 20, "endgame-8": 20, "endgame-9": 20,
    "tactics-1": 200,
}


def parse_board(fen):
    board = {}
    for r, row in enumerate(fen.split()[0].split("/")):
        x = 0
        for ch in row:
            if ch.isdigit():
                x += int(ch)
            else:
                board[(x, r)] = ch
                x += 1
    return board


def piece_count(fen):
    return sum(1 for c in fen.split()[0] if c.isalpha())


def is_endgame(fen, steps):
    return piece_count(fen) <= 10 and steps >= 3


def is_middlegame(fen, steps):
    return piece_count(fen) >= 16 and steps >= 4


def matches(p, skill):
    sid, domain, lo, hi, category, motif, theme, pieces = skill
    if p.get("steps", 0) > MAX_STEPS:
        return False
    if not (lo <= p.get("steps", 0) <= hi):
        return False
    fen = p.get("fen", "")
    if category == "ENDGAME" and not is_endgame(fen, p.get("steps", 0)):
        return False
    if category == "MIDDLEGAME" and not is_middlegame(fen, p.get("steps", 0)):
        return False
    if motif and motif not in (p.get("motifs") or []):
        return False
    if theme and p.get("theme", "") != theme:
        return False
    if pieces:
        red = set(c for c in fen.split()[0] if c.isupper())
        if not set(pieces).issubset(red):
            return False
    return True


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("bank")
    ap.add_argument("--json", default="")
    ap.add_argument("--fail", action="store_true")
    ap.add_argument("--min", type=int, default=0, help="全局最低题量（覆盖默认阈值）")
    args = ap.parse_args()

    data = json.load(open(args.bank, encoding="utf-8"))
    puzzles = data.get("puzzles", [])
    usable = [p for p in puzzles if p.get("steps", 0) <= MAX_STEPS]
    print("题库 %d 题，可用(≤%d 步) %d 题" % (len(puzzles), MAX_STEPS, len(usable)))

    rows = []
    gaps = []
    for skill in SKILLS:
        sid, domain = skill[0], skill[1]
        n = sum(1 for p in usable if matches(p, skill))
        target = args.min or THRESHOLDS_OVERRIDE.get(sid, THRESHOLDS.get(domain, 0))
        gap = max(0, target - n)
        rows.append({
            "id": sid, "domain": domain, "available": n,
            "target": target, "gap": gap,
            "ready": gap == 0,
        })
        if gap:
            gaps.append((sid, n, target, gap))

    print("\n%-12s %-9s %6s %7s %6s" % ("技能", "领域", "可练", "目标", "缺口"))
    for r in rows:
        print("%-12s %-9s %6d %7d %6d %s" % (
            r["id"], r["domain"], r["available"], r["target"], r["gap"],
            "" if r["ready"] else "←",
        ))

    steps = collections.Counter(p.get("steps", 0) for p in usable)
    motifs = collections.Counter(m for p in usable for m in (p.get("motifs") or []))
    print("\n步数分布:", dict(sorted(steps.items())))
    print("战术主题:", dict(sorted(motifs.items())))

    combos = collections.Counter()
    for p in usable:
        if piece_count(p["fen"]) <= 10 and p.get("steps", 0) >= 3:
            red = "".join(sorted(c for c in p["fen"].split()[0] if c.isupper() and c != "K"))
            combos[red] += 1
    print("残局子力组合 Top15:", combos.most_common(15))

    if args.json:
        with open(args.json, "w", encoding="utf-8") as f:
            json.dump({
                "total": len(puzzles), "usable": len(usable),
                "skills": rows, "steps": dict(steps), "motifs": dict(motifs),
                "endgame_combos": dict(combos),
            }, f, ensure_ascii=False, indent=1)
        print("json:", args.json)

    if gaps:
        print("\n未达标技能 %d 项：" % len(gaps))
        for sid, n, target, gap in gaps:
            print("  %-12s %d/%d（缺 %d）" % (sid, n, target, gap))
        if args.fail:
            return 1
    else:
        print("\n全部技能达到目标题量。")
    return 0


if __name__ == "__main__":
    sys.exit(main())
