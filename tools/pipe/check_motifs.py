#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""CI 门禁：题库里的战术主题标签必须与打标规则一致。

防止两种退化：
1. 手工改题后忘了重跑 tag_motifs.py，标签与局面脱节；
2. 有人为了凑课程题量，直接往 JSON 里塞标签。
标签错了不会让 App 崩，但会让"这节课练什么"变成假话。

用法:
    python tools/pipe/check_motifs.py app/src/main/assets/study/puzzles_mate.json
退出码 0 = 一致；1 = 有标签缺失或不符。
"""
import json
import sys

import tag_motifs


def main():
    if len(sys.argv) != 2:
        print("用法: check_motifs.py <puzzles.json>")
        return 2
    path = sys.argv[1]
    puzzles = json.load(open(path, encoding="utf-8")).get("puzzles", [])
    bad = []
    for puzzle in puzzles:
        expected = tag_motifs.compute(puzzle)
        actual = puzzle.get("motifs")
        if actual != expected:
            bad.append((puzzle.get("id", "?"), actual, expected))
    print(f"题目 {len(puzzles)} 道，标签不一致 {len(bad)} 道")
    for pid, actual, expected in bad[:10]:
        print(f"  - {pid}: 存储 {actual} / 规则 {expected}")
    if bad:
        print("[FAIL] 战术主题标签与打标规则不一致，请重跑 tag_motifs.py")
        return 1
    print("[OK] 战术主题标签与局面一致")
    return 0


if __name__ == "__main__":
    sys.exit(main())
