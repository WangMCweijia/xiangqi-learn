# -*- coding: utf-8 -*-
"""Build mate-puzzle bank from XQF manuals + Pikafish verification.

Usage:
  python tools/pipe/build_mate_puzzles.py --engine tools/pikafish/Pikafish-Windows-x86-64-universal.exe \
      --net tools/pikafish/pikafish.nnue --out data/puzzles_mate.json [--dirs dir1 dir2 ...]

Parses XQF files, verifies mate line with Pikafish (MultiPV), emits JSON:
  {id, fen, side, steps (attacker moves), uciMate, solution [iccs], theme, source, alternatives}
"""
import argparse
import json
import math
import os
import re
import subprocess
import sys
import time

REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
sys.path.insert(0, os.path.join(REPO, "XQFParser"))

from cchess.read_xqf import read_from_xqf  # noqa: E402

ASSETS_XQF = os.path.join(REPO, "app", "src", "main", "assets", "XQF")

DEFAULT_DIRS = [
    "6.基本杀法17种",
    "5.杀法练习(四步七步杀800局)",
    "7.杀着大全",
    "7.象棋绝杀108招-翔宇",
]

MATE_THEMES = re.compile(r"(卧槽马|挂角马|侧面虎|双车错|双马饮泉|大胆摘心|夹车炮|十字炮|铁门栓|闷宫|天地炮|海底捞月|马后炮|重炮|闪将|送佛归殿|白脸将)")


class Engine:
    def __init__(self, exe, net_path, multipv=4, threads=8, hash_mb=1024):
        self.proc = subprocess.Popen(
            [exe],
            stdin=subprocess.PIPE,
            stdout=subprocess.PIPE,
            stderr=subprocess.DEVNULL,
            text=True,
            encoding="utf-8",
            errors="replace",
            bufsize=1,
        )
        self.send("setoption name EvalFile value %s" % net_path)
        self.send("setoption name Threads value %d" % threads)
        self.send("setoption name Hash value %d" % hash_mb)
        self.send("setoption name MultiPV value %d" % multipv)
        self.send("uci")
        self.wait_for("uciok")
        self.send("isready")
        self.wait_for("readyok")

    def send(self, cmd):
        self.proc.stdin.write(cmd + "\n")
        self.proc.stdin.flush()

    def wait_for(self, token, timeout=30):
        end = time.time() + timeout
        lines = []
        while time.time() < end:
            line = self.proc.stdout.readline()
            if not line:
                break
            line = line.strip()
            lines.append(line)
            if line.startswith(token):
                return lines
        raise TimeoutError("engine did not emit %s" % token)

    def analyse(self, fen, depth):
        """Return (bestmove, pv_lines) where pv_lines = [(multipv, score_uci, pv_first)]."""
        self.send("position fen %s" % fen)
        self.send("go depth %d" % depth)
        lines = self.wait_for("bestmove")
        bestmove = lines[-1].split()[1]
        results = {}
        score_re = re.compile(r"score (mate|cp) (-?\d+)")
        pv_re = re.compile(r" pv ([a-i][0-9][a-i][0-9].*)")
        for line in lines:
            if " multipv " not in line or "info depth" not in line:
                continue
            try:
                mpv = int(line.split("multipv ")[1].split()[0])
            except (IndexError, ValueError):
                continue
            m = score_re.search(line)
            pv = pv_re.search(line)
            if m and pv:
                results[mpv] = ("%s %s" % (m.group(1), m.group(2)), pv.group(1).split())
        ranked = [results[k] for k in sorted(results)]
        return bestmove, ranked

    def quit(self):
        self.send("quit")
        try:
            self.proc.wait(timeout=5)
        except subprocess.TimeoutExpired:
            self.proc.kill()


def attacker_steps_from_uci_mate(uci_mate):
    """Pikafish reports mate in N plies for the side to move; attacker moves = ceil((N+1)/2)? No: red mates in k red moves => plies = 2k-1 => k = (plies+1)/2."""
    return (uci_mate + 1) // 2


def collect_xqf(dirs):
    out = []
    for d in dirs:
        root = os.path.join(ASSETS_XQF, d)
        if not os.path.isdir(root):
            print("skip missing dir:", d)
            continue
        for dirpath, _, files in os.walk(root):
            for fn in files:
                if fn.lower().endswith((".xqf", ".XQF")):
                    out.append(os.path.join(dirpath, fn))
    return out


def parse_one(path):
    try:
        g = read_from_xqf(path, read_annotation=False)
        fen = g.init_board.to_fen()
        # App / 引擎统一按 6 段 FEN；XQF 解析器只给"局面 + 行棋方"两段。
        if len(fen.split()) == 2:
            fen = fen + " - - 0 1"
        lines = g.dump_iccs_moves()
        if not lines:
            return None
        main = lines[0]
        return fen, main
    except Exception as e:  # noqa: BLE001
        return ("__error__", "%s: %s" % (os.path.basename(path), e))


def save_checkpoint(path, puzzles):
    """原子写断点（先写 .tmp 再 replace，避免写一半被打断留下坏文件）。"""
    tmp = path + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump({"version": 1, "puzzles": puzzles}, f, ensure_ascii=False, indent=1)
    os.replace(tmp, path)


def load_checkpoint(path):
    try:
        with open(path, encoding="utf-8") as f:
            return json.load(f).get("puzzles", [])
    except Exception:
        return []


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--engine", required=True)
    ap.add_argument("--net", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--dirs", nargs="*", default=DEFAULT_DIRS)
    ap.add_argument("--limit", type=int, default=0, help="max puzzles per dir (0 = all)")
    ap.add_argument("--depth-margin", type=int, default=4)
    ap.add_argument("--resume", action="store_true",
                    help="从 <out>.partial 续跑（按 FEN 去重，已处理的题不会重算引擎）")
    args = ap.parse_args()

    files = collect_xqf(args.dirs)
    if args.limit:
        files = files[: args.limit]
    print("XQF files to process:", len(files))

    eng = Engine(args.engine, args.net)
    puzzles = []
    seen_fens = set()
    stats = {"parsed": 0, "verify_ok": 0, "engine_line": 0, "dup": 0, "multi": 0,
             "parse_fail": 0, "no_mate": 0, "unstable": 0, "skip_black": 0}
    ckpt_path = args.out + ".partial"
    last_ckpt = 0
    if args.resume:
        puzzles = load_checkpoint(ckpt_path)
        for p in puzzles:
            seen_fens.add(p["fen"])
        last_ckpt = len(puzzles)
        print("resume from checkpoint, already have", len(puzzles), "puzzles")

    for i, path in enumerate(files):
        rel = os.path.relpath(path, ASSETS_XQF).replace("\\", "/")
        parsed = parse_one(path)
        if not parsed:
            stats["parse_fail"] += 1
            continue
        if parsed[0] == "__error__":
            stats["parse_fail"] += 1
            continue
        fen, book_line = parsed
        stats["parsed"] += 1
        # App 题库统一红先；黑先局面直接跳过（转色在 mine_positions.py 里做）。
        if fen.split()[1] != "w":
            stats["skip_black"] += 1
            continue
        # 去重：同一局面跨书重复（精确 FEN）
        if fen in seen_fens:
            stats["dup"] += 1
            continue
        seen_fens.add(fen)
        # 双深度稳定性验证：浅深度下引擎会误报 mate（horizon effect），
        # 必须在两个深度得到相同的 mate 距离与相同首选，才认定为强制杀。
        probe_depth = 20
        try:
            best1, ranked1 = eng.analyse(fen, probe_depth)
        except TimeoutError:
            stats["no_mate"] += 1
            continue
        if not ranked1:
            stats["no_mate"] += 1
            continue
        score1, pv1 = ranked1[0]
        if not score1.startswith("mate"):
            stats["no_mate"] += 1
            continue
        m1 = int(score1.split()[1])
        if m1 <= 0 or m1 % 2 == 0:
            # 偶数正 mate 距离不可能是攻方将死（攻方杀必为奇数），是浅层误报特征
            stats["no_mate"] += 1
            continue
        confirm_depth = min(30, probe_depth + 6)
        try:
            best2, ranked2 = eng.analyse(fen, confirm_depth)
        except TimeoutError:
            stats["no_mate"] += 1
            continue
        if not ranked2:
            stats["no_mate"] += 1
            continue
        score2, top_pv = ranked2[0]
        if not score2.startswith("mate"):
            stats["no_mate"] += 1
            continue
        m2 = int(score2.split()[1])
        if m2 != m1 or best2 != best1:
            # 两个深度结论不一致 → 非强制杀，弃
            stats["unstable"] += 1
            continue
        if len(top_pv) < m2:
            stats["no_mate"] += 1
            continue
        uci_mate = m2
        if book_line and best2 == book_line[0]:
            stats["verify_ok"] += 1
        else:
            # 整局记录型棋谱：主线长/分支多，引擎给出另一条同样成立的杀路。
            stats["engine_line"] += 1
        # MultiPV 同长度杀 = 多解题（训练时可作为"存在另一杀路"提示）
        alt_mates = []
        for score, pv in ranked2[1:]:
            if score.startswith("mate") and int(score.split()[1]) == uci_mate:
                alt_mates.append(pv[0])
        multi = bool(alt_mates)
        if multi:
            stats["multi"] += 1
        fname = os.path.basename(path)
        theme_m = MATE_THEMES.search(rel)
        # 多解题：同长度的其它杀路，既存首着（给训练时"另一种杀法"提示），
        # 也存完整 PV（用户真走了另一条杀路时，后续防守/进攻按这条线继续走）。
        alt_lines = [pv[:uci_mate] for score, pv in ranked2[1:]
                     if score.startswith("mate") and int(score.split()[1]) == uci_mate
                     and len(pv) >= uci_mate]
        puzzles.append({
            "id": "mate-%04d" % len(puzzles),
            "fen": fen,
            "solution": top_pv[:uci_mate],
            "uciMate": uci_mate,
            "steps": attacker_steps_from_uci_mate(uci_mate),
            "bookLine": book_line,
            "theme": theme_m.group(1) if theme_m else "",
            "source": rel,
            "alternatives": [mv for _, mv in ranked2[1:]],
            "altLines": alt_lines,
            "multi": multi,
        })
        if (i + 1) % 50 == 0:
            print("progress %d/%d ok=%d" % (i + 1, len(files), stats["verify_ok"]), flush=True)
        # 断点：每 25 题落一次盘。脚本只在结束时写文件的话，跑到一半被杀就全丢
        # （本项目已经因此白跑过一次）。续跑时按 FEN 去重，已处理的题会被 dup 分支跳过。
        if len(puzzles) % 25 == 0 and len(puzzles) > 0 and len(puzzles) != last_ckpt:
            last_ckpt = len(puzzles)
            save_checkpoint(ckpt_path, puzzles)

    eng.quit()
    os.makedirs(os.path.dirname(os.path.abspath(args.out)), exist_ok=True)
    save_checkpoint(args.out, puzzles)
    try:
        os.remove(ckpt_path)
    except OSError:
        pass
    print("stats:", stats)
    print("written:", args.out, "puzzles:", len(puzzles))


if __name__ == "__main__":
    main()
