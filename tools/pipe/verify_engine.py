#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""用 Pikafish 复核"书谱来源"的新增题：确认是强制杀，或终局为困毙。

对局截取（theme=名局片段）的题不在这里复核：它们来自真实对局，
终局确实是以杀收尾，且已被 check_rules / check_mate 校验。

书谱主线有时只是"演示一条胜法"，并非最短强制杀；这里用引擎确认
存库步数内确实能杀。确认不了的题直接剔除，宁可少题也不留假难度。

用法:
  python tools/pipe/verify_engine.py bank.json \
      --engine /tmp/pikafish/pikafish \
      --net .upstream/src/app/src/main/assets/pikafish/pikafish-2026-09-06.nnue \
      --out bank_verified.json --workers 2 --movetime 1200
"""
import argparse
import json
import multiprocessing as mp
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import check_mate as rules  # noqa: E402


def is_stalemate_win(puzzle):
    board = rules.parse(puzzle["fen"])
    for mv in puzzle["solution"]:
        board = rules.apply_move(board, mv)
    if rules.has_legal_move(board, red=False):
        return False
    return not rules.king_attacked(board, by_red=True)


class Engine:
    def __init__(self, exe, net):
        import subprocess
        self.proc = subprocess.Popen(
            [exe], stdin=subprocess.PIPE, stdout=subprocess.PIPE,
            text=True, bufsize=1,
        )
        self.send("uci")
        self.wait("uciok")
        if net:
            self.send("setoption name EvalFile value " + net)
        self.send("setoption name Threads value 1")
        self.send("setoption name Hash value 64")
        self.send("isready")
        self.wait("readyok")

    def send(self, cmd):
        self.proc.stdin.write(cmd + "\n")
        self.proc.stdin.flush()

    def wait(self, token):
        while True:
            line = self.proc.stdout.readline()
            if not line:
                raise RuntimeError("engine exited")
            if line.strip() == token:
                return

    def mate_in(self, fen, limit_steps, movetime_ms):
        self.send("position fen " + fen)
        self.send("go mate %d movetime %d" % (2 * limit_steps - 1, movetime_ms))
        mate = None
        while True:
            line = self.proc.stdout.readline()
            if not line:
                return None
            m = re.search(r"score mate (-?\d+)", line)
            if m:
                mate = int(m.group(1))
            if line.startswith("bestmove"):
                return mate

    def quit(self):
        try:
            self.send("quit")
            self.proc.wait(timeout=2)
        except Exception:
            self.proc.kill()


STATE = {}


def _init(exe, net, movetime):
    STATE["engine"] = Engine(exe, net)
    STATE["movetime"] = movetime


def check_one(p):
    eng = STATE["engine"]
    if is_stalemate_win(p):
        return p["id"], "stalemate", None
    # 步数越长给的时间越多；不设成固定 1 秒，避免长杀被误判成"没有杀"。
    movetime = min(STATE["movetime"], 500 + 200 * p["steps"])
    mate = eng.mate_in(p["fen"], p["steps"], movetime)
    if mate is not None and 0 < mate <= p["steps"]:
        return p["id"], "ok", mate
    if mate is not None and mate > p["steps"]:
        return p["id"], "slower", mate
    return p["id"], "unverified", mate


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("bank")
    ap.add_argument("--engine", required=True)
    ap.add_argument("--net", default="")
    ap.add_argument("--out", default="")
    ap.add_argument("--report", default="")
    ap.add_argument("--workers", type=int, default=2)
    ap.add_argument("--movetime", type=int, default=1200)
    ap.add_argument("--keep-unverified", action="store_true")
    ap.add_argument("--limit", type=int, default=0)
    args = ap.parse_args()

    data = json.load(open(args.bank, encoding="utf-8"))
    puzzles = data.get("puzzles", [])
    targets = [
        p for p in puzzles
        if p.get("theme") != "名局片段" and p["id"].startswith("mine-")
    ]
    if args.limit:
        targets = targets[:args.limit]
    print("待复核书谱题:", len(targets))

    with mp.Pool(
        args.workers,
        initializer=_init,
        initargs=(args.engine, args.net, args.movetime),
    ) as pool:
        results = []
        for i, r in enumerate(pool.imap_unordered(check_one, targets, chunksize=8), 1):
            results.append(r)
            if i % 200 == 0:
                print("  checked %d/%d" % (i, len(targets)), flush=True)

    status = {}
    for pid, st, mate in results:
        status[pid] = (st, mate)
    counts = {}
    for pid, (st, mate) in status.items():
        counts[st] = counts.get(st, 0) + 1
    print("结果:", counts)

    kept = []
    dropped = []
    for p in puzzles:
        st = status.get(p["id"])
        if st is None:
            kept.append(p)
            continue
        if st[0] in ("ok", "stalemate"):
            kept.append(p)
        elif args.keep_unverified:
            kept.append(p)
        else:
            dropped.append({"id": p["id"], "status": st[0], "mate": st[1],
                            "steps": p["steps"], "source": p.get("source", "")[:80]})
    if args.out:
        tmp = args.out + ".tmp"
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump({"version": data.get("version", 3), "puzzles": kept},
                      f, ensure_ascii=False, separators=(",", ":"))
        os.replace(tmp, args.out)
        print("kept %d -> %s (dropped %d)" % (len(kept), args.out, len(dropped)))
    if args.report:
        with open(args.report, "w", encoding="utf-8") as f:
            json.dump({"counts": counts, "dropped": dropped}, f, ensure_ascii=False, indent=1)
        print("report:", args.report)
    return 0


if __name__ == "__main__":
    sys.exit(main())
