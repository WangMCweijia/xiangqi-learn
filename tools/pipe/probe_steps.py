#!/usr/bin/env python3
"""用 Pikafish 复核题库里 1-2 步杀是否真的成立（只探低深度，成本极低）。

用法: probe_steps.py <puzzles.json> [最大步数]
输出: 每题引擎首选 mate 距离与题库 steps 的对比，列出不一致的题。
"""
import json, subprocess, sys, re, os

ENGINE = "tools/pikafish/Pikafish-Windows-x86-64-universal.exe"
NET = "tools/pikafish/pikafish.nnue"
DEPTH = 8

def main():
    path = sys.argv[1]
    max_steps = int(sys.argv[2]) if len(sys.argv) > 2 else 1
    ps = [p for p in json.load(open(path))["puzzles"] if p["steps"] <= max_steps]
    if not ps:
        print("没有符合条件的题"); return 0
    proc = subprocess.Popen([ENGINE], stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                            text=True, bufsize=1, cwd=".")
    def send(cmd):
        proc.stdin.write(cmd + "\n"); proc.stdin.flush()
    send("uci")
    while True:
        line = proc.stdout.readline()
        if not line: break
        if line.strip() == "uciok": break
    send(f"setoption name EvalFile value {NET}")
    send("setoption name Threads value 1")
    send("setoption name Hash value 64")
    send("setoption name MultiPV value 6")
    send("isready")
    while True:
        line = proc.stdout.readline()
        if not line: break
        if line.strip() == "readyok": break

    bad = []
    for p in ps:
        send("position fen " + p["fen"])
        send(f"go depth {DEPTH}")
        mates = {}
        while True:
            line = proc.stdout.readline()
            if not line: break
            m = re.search(r"multipv (\d+).*?score (mate|cp) (-?\d+)", line)
            if m:
                pv, kind, val = int(m.group(1)), m.group(2), int(m.group(3))
                if kind == "mate" and val > 0:
                    mates[pv] = val   # 引擎视角的 mate 距离(半步?)
            if line.startswith("bestmove"):
                break
        d = min(mates.values()) if mates else None
        # UCI 的 mate N 对于行棋方：N = 需要的回合数(我方走 N 步)
        ok = d is not None and d <= max(p["steps"], 1)
        if not ok:
            bad.append((p["id"], p["steps"], d))
    send("quit")
    print(f"复核 {len(ps)} 题（steps<={max_steps}, depth={DEPTH}），不成立 {len(bad)} 题")
    for b in bad[:20]:
        print(f"  {b[0]}: 题库标 {b[1]} 步杀，引擎 mate={b[2]}")
    for b in bad:
        print("DROP", b[0])
    return 0

if __name__ == "__main__":
    sys.exit(main())
