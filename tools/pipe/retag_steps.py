#!/usr/bin/env python3
"""用 Pikafish 重标题库的 steps（连杀步数）并剔除假题。

背景：v1 题库把 UCI 的 "score mate N" 当成 ply 又除以 2，导致步数系统性少标一半
（标"一步杀"其实是二步杀），训练时用户永远走不到。这里以引擎为准重标。

用法: retag_steps.py <in.json> <out.json> [depth]
"""
import json, re, subprocess, sys

ENGINE = "tools/pikafish/Pikafish-Windows-x86-64-universal.exe"
NET = "tools/pikafish/pikafish.nnue"


class Engine:
    def __init__(self):
        self.p = subprocess.Popen([ENGINE], stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                  text=True, bufsize=1)
        self.send("uci")
        self.wait("uciok")
        self.send(f"setoption name EvalFile value {NET}")
        self.send("setoption name Threads value 2")
        self.send("setoption name Hash value 128")
        self.send("isready")
        self.wait("readyok")

    def send(self, c):
        self.p.stdin.write(c + "\n")
        self.p.stdin.flush()

    def wait(self, token):
        while True:
            line = self.p.stdout.readline()
            if not line or line.strip() == token:
                return

    def mate_line(self, fen, depth):
        """返回 (mate 步数 N, 完整 PV)；无杀返回 (None, [])。

        UCI 的 score mate N 是"我方走 N 步将死"，完整 PV 应为 2N-1 着（攻守交替、以攻方收尾）。
        """
        self.send("position fen " + fen)
        self.send(f"go depth {depth}")
        mate, pv = None, []
        while True:
            line = self.p.stdout.readline()
            if not line:
                return None, []
            if "multipv 1" in line:
                m = re.search(r"\bscore mate (-?\d+)", line)
                if m and int(m.group(1)) > 0:
                    mate = int(m.group(1))
                mp = re.search(r"\bpv (.+)$", line.strip())
                if mp:
                    pv = mp.group(1).split()
            if line.startswith("bestmove"):
                return mate, pv

    def close(self):
        try:
            self.send("quit")
        except Exception:
            pass


def main():
    if len(sys.argv) < 3:
        print(__doc__)
        return 2
    src, dst = sys.argv[1], sys.argv[2]
    depth = int(sys.argv[3]) if len(sys.argv) > 3 else 12
    puzzles = json.load(open(src))["puzzles"]
    eng = Engine()

    kept, dropped, retagged = [], [], 0
    for i, p in enumerate(puzzles):
        n, pv = eng.mate_line(p["fen"], depth)
        if n is None:
            n, pv = eng.mate_line(p["fen"], depth + 6)  # 深一点再确认一次
        if n is None:
            dropped.append(p["id"])
            continue
        # 正解换成引擎完整 PV（旧数据的题解按旧步数被截断，只到一半）
        line_moves = pv[: 2 * n - 1]
        if len(line_moves) < 2 * n - 1:
            dropped.append(p["id"])  # PV 被截断，无法给出完整连杀
            continue
        if n != p["steps"] or line_moves != p["solution"]:
            retagged += 1
        p["steps"] = n
        p["solution"] = line_moves
        p["uciMate"] = n
        kept.append(p)
        if (i + 1) % 100 == 0:
            print(f"  已处理 {i + 1}/{len(puzzles)}，保留 {len(kept)} 重标 {retagged}", flush=True)
    eng.close()

    json.dump({"puzzles": kept}, open(dst, "w"), ensure_ascii=False, separators=(",", ":"))
    from collections import Counter
    print(f"输入 {len(puzzles)} 题 → 保留 {len(kept)}，剔除 {len(dropped)}，重标 {retagged}")
    print("步数分布:", sorted(Counter(p["steps"] for p in kept).items()))
    return 0


if __name__ == "__main__":
    sys.exit(main())
