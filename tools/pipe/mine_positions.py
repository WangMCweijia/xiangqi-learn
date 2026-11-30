#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""从 XQF / PGN 语料里挖杀题，扩充题库。

两种来源：

1. problem（习题谱）：XQF 的初始局面就是题面，取书上的主线（可多解）。
   只收"主线走到黑方无着可走"的题，不跑引擎；主线本身不终结的题直接丢掉。
   黑先的题会做 180° 转色，统一成红先（App 只支持红先）。

2. suffix（对局谱）：从一盘真实对局的终局往前截 2k-1 着。
   终局是将死/困毙时，截出来的线天然以杀收尾，不需要引擎复算。
   红胜取偶数起点，黑胜取奇数起点并整体转色，统一成红先。

两种来源都要过规则复核：每一着合法、终局黑方无着可走。
产出的 JSON 与 build_mate_puzzles.py 同构，后续照常跑
retag_steps / tag_motifs / verify_alts / 六道门禁。

用法示例：
  python tools/pipe/mine_positions.py \
      --xqf-root .upstream/src/app/src/main/assets/XQF \
      --problem-dirs 适情雅趣550局 5.杀法练习(四步七步杀800局) \
      --suffix-dirs 2.中国象棋大辞典-6655局 许银川对局全集2130局 \
      --pgn .upstream/src/棋谱/pgns/WXF-41743games.pgns \
      --out data/mined.json --per-bucket 30

  # 直接并入现有题库（按 FEN 去重）：
  python tools/pipe/mine_positions.py ... --append-to app/src/main/assets/study/puzzles_mate.json
"""
import argparse
import glob
import io
import json
import os
import re
import sys
from contextlib import redirect_stdout

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(os.path.dirname(HERE))
sys.path.insert(0, HERE)
sys.path.insert(0, os.path.join(REPO, "XQFParser"))

import check_mate as rules  # noqa: E402

RED = set("RNBAKCP")
MAX_STEPS_DEFAULT = 10


# ---------------------------------------------------------------- FEN / 转色

def normalize_fen(fen):
    """App / 引擎都按 6 段 FEN 解析；XQF 库的 to_fen() 只给两段，这里补齐。"""
    parts = fen.split()
    if len(parts) >= 6:
        return fen
    if len(parts) == 2:
        return fen + " - - 0 1"
    return fen


def board_of(fen):
    return rules.parse(fen)


def side_of(fen):
    parts = fen.split()
    return parts[1] if len(parts) > 1 else "w"


def to_fen(board, side="w"):
    rows = []
    for y in range(10):
        empty = 0
        row = ""
        for x in range(9):
            piece = board.get((x, y))
            if piece is None:
                empty += 1
            else:
                if empty:
                    row += str(empty)
                    empty = 0
                row += piece
        if empty:
            row += str(empty)
        rows.append(row)
    return "/".join(rows) + " %s - - 0 1" % side


def flip_iccs(mv):
    """180° 旋转 + 转色后的着法：a0 -> i9 之类。"""
    fx = 8 - (ord(mv[0]) - 97)
    fy = 9 - (9 - int(mv[1]))
    tx = 8 - (ord(mv[2]) - 97)
    ty = 9 - (9 - int(mv[3]))
    return "%s%d%s%d" % (chr(97 + fx), 9 - fy, chr(97 + tx), 9 - ty)


def swap_board(board):
    """颜色互换 + 180° 旋转（红黑双方视角对调）。"""
    out = {}
    for (x, y), piece in board.items():
        piece = piece.lower() if piece.isupper() else piece.upper()
        out[(8 - x, 9 - y)] = piece
    return out


def swap_fen(fen):
    return to_fen(swap_board(board_of(fen)), "w" if side_of(fen) == "b" else "b")


def apply(board, mv):
    fx, fy = ord(mv[0]) - 97, 9 - int(mv[1])
    tx, ty = ord(mv[2]) - 97, 9 - int(mv[3])
    return rules.apply_move(board, mv), board.get((fx, fy)), board.get((tx, ty))


def legal_line(start_board, moves):
    """逐着复核；全部合法返回 True。"""
    b = dict(start_board)
    for i, mv in enumerate(moves):
        fx, fy = ord(mv[0]) - 97, 9 - int(mv[1])
        tx, ty = ord(mv[2]) - 97, 9 - int(mv[3])
        piece = b.get((fx, fy))
        red = i % 2 == 0
        if piece is None or rules.is_red(piece) != red:
            return False
        if not rules.pseudo_ok(b, fx, fy, tx, ty):
            return False
        nb = dict(b)
        nb.pop((fx, fy))
        nb[(tx, ty)] = piece
        if rules.kings_face(nb) or rules.king_attacked(nb, by_red=not red):
            return False
        b = nb
    return True


def mate_after(line_board, moves):
    """走完这条线后，黑方无着可走 = 红方胜（将死或困毙）。"""
    b = dict(line_board)
    for mv in moves:
        b = rules.apply_move(b, mv)
    return not rules.has_legal_move(b, red=False)


def truncate_at_mate(start_board, moves):
    """在第一次"黑方无着可走"处截断；返回截断后的着法（可能为空）。

    绝大多数书上的主线本来就以杀收尾：先整条走一遍，终局已终结就直接返回，
    避免长谱每一着都跑一次全盘合法着法枚举（古谱几百着时这是主要开销）。
    """
    b = dict(start_board)
    for mv in moves:
        b = rules.apply_move(b, mv)
    if not rules.has_legal_move(b, red=False):
        return moves

    b = dict(start_board)
    out = []
    for i, mv in enumerate(moves):
        b = rules.apply_move(b, mv)
        out.append(mv)
        # 红方走完（奇数着）后检查黑方是否已经无着
        if i % 2 == 0 and not rules.has_legal_move(b, red=False):
            return out
    return out


# ---------------------------------------------------------------- 素材读取

def iter_xqf(path):
    from cchess.read_xqf import read_from_xqf
    try:
        with redirect_stdout(io.StringIO()):
            g = read_from_xqf(path, read_annotation=False)
            fen = g.init_board.to_fen()
            lines = g.dump_iccs_moves()
            info = dict(g.info)
        return fen, lines, info
    except Exception:
        return None


def parse_pgn(path):
    """流式读 PGN：yield (headers, moves)。格式与 build_game_fragments.py 一致。"""
    header = re.compile(r'^\[(\w+)\s+"(.*)"\]\s*$')
    move = re.compile(r'^(\d+)\.\s*([A-Ia-i][0-9]-?[A-Ia-i][0-9])(?:\s+([A-Ia-i][0-9]-?[A-Ia-i][0-9]))?')
    headers, moves = {}, []
    with open(path, encoding="utf-8", errors="replace") as f:
        for raw in f:
            line = raw.strip()
            if not line:
                continue
            m = header.match(line)
            if m:
                if "Game" in headers or moves:
                    if moves:
                        yield headers, moves
                    headers, moves = {}, []
                headers[m.group(1)] = m.group(2)
                continue
            for token in move.finditer(line):
                for mv in token.groups()[1:]:
                    if mv:
                        moves.append(mv.replace("-", "").lower())
        if moves:
            yield headers, moves


# ---------------------------------------------------------------- 产题器

class Miner:
    def __init__(self, args):
        self.args = args
        self.min_steps = args.steps_range[0]
        self.max_steps = args.steps_range[1]
        self.max_pieces = args.max_pieces
        self.pieces = set(args.pieces.upper()) if args.pieces else set()
        self.seen_fen = set()
        self.seen_canon = set()
        self.buckets = {}
        self.puzzles = []
        self.counter = 0
        self.stats = {k: 0 for k in (
            "files", "games", "lines", "candidates", "kept", "dup", "filter",
            "not_mate", "illegal", "empty",
        )}

    # -- 过滤 / 去重 --
    def red_pieces(self, fen):
        return {c for c in fen.split()[0] if c.isupper()}

    def piece_count(self, fen):
        return sum(1 for c in fen.split()[0] if c.isalpha())

    def accept(self, fen, steps):
        if not (self.min_steps <= steps <= self.max_steps):
            return False
        if self.max_pieces and self.piece_count(fen) > self.max_pieces:
            return False
        if self.pieces and not self.pieces.issubset(self.red_pieces(fen)):
            return False
        return True

    def canonical(self, fen):
        """原局与"转色+180°"视为同一题，取字典序较小者作去重键。"""
        a = fen.split()[0]
        b = swap_fen(fen).split()[0]
        return min(a, b)

    def add(self, fen, solution, steps, source, theme="", alternatives=None):
        fen = normalize_fen(fen)
        if not self.accept(fen, steps):
            self.stats["filter"] += 1
            return False
        if fen in self.seen_fen:
            self.stats["dup"] += 1
            return False
        canon = self.canonical(fen)
        if canon in self.seen_canon:
            self.stats["dup"] += 1
            return False
        # 分桶限流：按 (步数, 红方子力组合) 控制，避免某一大类淹没题库
        combo = "".join(sorted(c for c in self.red_pieces(fen) if c != "K"))
        bucket = (steps, combo)
        cap = self.args.per_bucket_low if steps <= self.args.low_steps else self.args.per_bucket
        if cap and self.buckets.get(bucket, 0) >= cap:
            self.stats["filter"] += 1
            return False
        self.seen_fen.add(fen)
        self.seen_canon.add(canon)
        self.buckets[bucket] = self.buckets.get(bucket, 0) + 1
        self.counter += 1
        self.puzzles.append({
            "id": "mine-%05d" % self.counter,
            "fen": fen,
            "solution": solution,
            "uciMate": steps,
            "steps": steps,
            "bookLine": [],
            "theme": theme,
            "source": source,
            "alternatives": alternatives or [],
            "altLines": [],
            "multi": bool(alternatives),
            "firstMoves": [solution[0]] if solution else [],
        })
        self.stats["kept"] += 1
        return True

    # -- 习题谱 --
    def mine_problem_file(self, path, rel):
        parsed = iter_xqf(path)
        if not parsed:
            self.stats["illegal"] += 1
            return
        fen, lines, info = parsed
        self.stats["files"] += 1
        board = board_of(fen)
        black_first = side_of(fen) == "b"
        if black_first:
            board = swap_board(board)
            fen = to_fen(board, "w")
            lines = [[flip_iccs(mv) for mv in line] for line in lines]
        if not lines:
            self.stats["empty"] += 1
            return
        self.stats["lines"] += len(lines)
        candidates = []
        for line in lines:
            if not line:
                continue
            # 古谱里有几百着的整局记录；远超本题库步数上限的直接跳过，
            # 避免对每一着都跑一次全盘合法着法枚举。
            if len(line) > 2 * self.max_steps + 20:
                self.stats["filter"] += 1
                continue
            line = truncate_at_mate(board, line)
            if not line or not mate_after(board, line):
                self.stats["not_mate"] += 1
                continue
            if not legal_line(board, line):
                self.stats["illegal"] += 1
                continue
            steps = (len(line) + 1) // 2
            if len(line) != 2 * steps - 1:
                self.stats["illegal"] += 1
                continue
            candidates.append((steps, line))
        if not candidates:
            return
        self.stats["candidates"] += len(candidates)
        # 最短的杀线当正解，其余同局面杀线当备选（verify_alts 会再筛）
        candidates.sort(key=lambda x: len(x[1]))
        steps, solution = candidates[0]
        alts = [line for s, line in candidates[1:] if line != solution]
        title = info.get("title") or info.get("event") or os.path.splitext(os.path.basename(path))[0]
        theme = info.get("event") or ""
        self.add(fen, solution, steps, rel, theme=theme, alternatives=alts)

    # -- 对局谱 --
    def mine_game(self, fen, moves, source, theme, snapshot=True):
        self.stats["games"] += 1
        if not moves:
            self.stats["empty"] += 1
            return
        start = board_of(fen)
        start_red = side_of(fen) == "w"
        # 逐着回放，保存每个局面（用于截后缀）
        positions = [start]
        b = start
        ok = True
        for i, mv in enumerate(moves):
            fx, fy = ord(mv[0]) - 97, 9 - int(mv[1])
            tx, ty = ord(mv[2]) - 97, 9 - int(mv[3])
            piece = b.get((fx, fy))
            red = (i % 2 == 0) if start_red else (i % 2 == 1)
            if piece is None or rules.is_red(piece) != red or not rules.pseudo_ok(b, fx, fy, tx, ty):
                ok = False
                break
            nb = dict(b)
            nb.pop((fx, fy))
            nb[(tx, ty)] = piece
            if rules.kings_face(nb) or rules.king_attacked(nb, by_red=not red):
                ok = False
                break
            b = nb
            positions.append(b)
        if not ok:
            self.stats["illegal"] += 1
            return
        end = positions[-1]
        final_red = (len(moves) % 2 == 0) if start_red else (len(moves) % 2 == 1)
        red_mate = (not final_red) and not rules.has_legal_move(end, red=False)
        black_mate = final_red and not rules.has_legal_move(end, red=True)
        if not red_mate and not black_mate:
            self.stats["not_mate"] += 1
            return

        for k in range(self.min_steps, self.max_steps + 1):
            plies = 2 * k - 1
            if plies > len(moves):
                continue
            s = len(moves) - plies
            side_red = (s % 2 == 0) if start_red else (s % 2 == 1)
            if red_mate:
                if not side_red:
                    continue
                pos = positions[s]
                line = moves[s:]
                fen_k = to_fen(pos, "w")
            else:
                # 黑胜：起点必须是黑方走，转色后红方走
                if side_red:
                    continue
                pos = swap_board(positions[s])
                line = [flip_iccs(mv) for mv in moves[s:]]
                fen_k = to_fen(pos, "w")
            if not self.accept(fen_k, k):
                continue
            # 线中间提前终结就截断（极少数对局在将死后还有记录）
            line = truncate_at_mate(pos, line)
            if not line or not mate_after(pos, line):
                self.stats["not_mate"] += 1
                continue
            if len(line) != 2 * k - 1 or not legal_line(pos, line):
                self.stats["illegal"] += 1
                continue
            self.stats["candidates"] += 1
            self.add(fen_k, line, k, source, theme=theme)

    def mine_xqf_suffix_dir(self, root, rel_dir):
        base = os.path.join(root, rel_dir)
        if not os.path.isdir(base):
            print("skip missing dir:", rel_dir)
            return
        files = []
        for dp, _, fs in os.walk(base):
            for f in fs:
                if f.lower().endswith(".xqf"):
                    files.append(os.path.join(dp, f))
        files.sort()
        for i, path in enumerate(files):
            parsed = iter_xqf(path)
            if not parsed:
                self.stats["illegal"] += 1
                continue
            fen, lines, info = parsed
            rel = os.path.relpath(path, root).replace("\\", "/")
            source = info.get("event") or info.get("title") or rel
            # 一本书里可能有多条分支，取最长的一条当主对局
            if not lines:
                self.stats["empty"] += 1
                continue
            line = max(lines, key=len)
            self.mine_game(fen, line, source, "名局片段")
            self.stats["files"] += 1
            if (i + 1) % 500 == 0:
                print("  %s: %d/%d kept=%d" % (rel_dir, i + 1, len(files), self.stats["kept"]), flush=True)

    def mine_pgn_path(self, path):
        n = 0
        for headers, moves in parse_pgn(path):
            source = " · ".join(
                x for x in (headers.get("Event", ""), headers.get("Red", ""), headers.get("Black", ""), headers.get("Date", ""))
                if x and x != "-"
            ) or os.path.basename(path)
            init = headers.get("FEN") or "rnbakabnr/9/1c5c1/p1p1p1p1p/9/9/P1P1P1P1P/1C5C1/9/RNBAKABNR w - - 0 1"
            self.mine_game(init, moves, source, "名局片段")
            n += 1
            if n % 2000 == 0:
                print("  pgn %s: %d games kept=%d" % (os.path.basename(path), n, self.stats["kept"]), flush=True)


# ---------------------------------------------------------------- 入口

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--xqf-root", default=os.path.join(REPO, ".upstream", "src", "app", "src", "main", "assets", "XQF"))
    ap.add_argument("--problem-dirs", nargs="*", default=[])
    ap.add_argument("--suffix-dirs", nargs="*", default=[])
    ap.add_argument("--pgn", nargs="*", default=[])
    ap.add_argument("--out", default="")
    ap.add_argument("--append-to", default="", help="直接并入已有题库（按 FEN 去重）")
    ap.add_argument("--steps-range", nargs=2, type=int, default=[1, MAX_STEPS_DEFAULT])
    ap.add_argument("--max-pieces", type=int, default=0, help="0 = 不限")
    ap.add_argument("--pieces", default="", help="红方必须具备的子力字母，如 RP / NC / RN")
    ap.add_argument("--per-bucket", type=int, default=30)
    ap.add_argument("--per-bucket-low", type=int, default=60)
    ap.add_argument("--low-steps", type=int, default=3)
    ap.add_argument("--existing", default=os.path.join(REPO, "app", "src", "main", "assets", "study", "puzzles_mate.json"))
    ap.add_argument("--report", default="")
    args = ap.parse_args()

    miner = Miner(args)

    # 与现有题库去重
    if args.existing and os.path.exists(args.existing):
        try:
            bank = json.load(open(args.existing, encoding="utf-8"))
            for p in bank.get("puzzles", []):
                miner.seen_fen.add(p["fen"])
                miner.seen_canon.add(miner.canonical(p["fen"]))
            print("existing bank:", len(bank.get("puzzles", [])), "puzzles")
        except Exception as e:
            print("warn: cannot read existing bank:", e)

    for d in args.problem_dirs:
        base = os.path.join(args.xqf_root, d)
        if not os.path.isdir(base):
            print("skip missing dir:", d)
            continue
        print("problem dir:", d, flush=True)
        files = []
        for dp, _, fs in os.walk(base):
            for f in fs:
                if f.lower().endswith(".xqf"):
                    files.append(os.path.join(dp, f))
        files.sort()
        for i, path in enumerate(files):
            rel = os.path.relpath(path, args.xqf_root).replace("\\", "/")
            miner.mine_problem_file(path, rel)
            if (i + 1) % 500 == 0:
                print("  %s: %d/%d kept=%d" % (d, i + 1, len(files), miner.stats["kept"]), flush=True)

    for d in args.suffix_dirs:
        print("suffix dir:", d, flush=True)
        miner.mine_xqf_suffix_dir(args.xqf_root, d)

    for p in args.pgn:
        if not os.path.exists(p):
            print("skip missing pgn:", p)
            continue
        print("pgn:", p, flush=True)
        miner.mine_pgn_path(p)

    print("stats:", miner.stats)
    print("puzzles:", len(miner.puzzles))

    if args.report:
        with open(args.report, "w", encoding="utf-8") as f:
            json.dump({"stats": miner.stats, "buckets": {str(k): v for k, v in miner.buckets.items()}}, f, ensure_ascii=False, indent=1)

    if args.append_to:
        path = args.append_to
        bank = json.load(open(path, encoding="utf-8")) if os.path.exists(path) else {"version": 3, "puzzles": []}
        existing = {p["fen"] for p in bank.get("puzzles", [])}
        existing_ids = {p["id"] for p in bank.get("puzzles", [])}
        next_id = 1
        for pid in existing_ids:
            if pid.startswith("mine-") and pid[5:].isdigit():
                next_id = max(next_id, int(pid[5:]) + 1)
        added = 0
        for p in miner.puzzles:
            if p["fen"] in existing:
                continue
            existing.add(p["fen"])
            # 多次运行都可能从 mine-00001 开始：并入时保证全局唯一。
            if p["id"] in existing_ids:
                while ("mine-%05d" % next_id) in existing_ids:
                    next_id += 1
                p["id"] = "mine-%05d" % next_id
                next_id += 1
            existing_ids.add(p["id"])
            bank["puzzles"].append(p)
            added += 1
        tmp = path + ".tmp"
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump(bank, f, ensure_ascii=False, separators=(",", ":"))
        os.replace(tmp, path)
        print("appended:", added, "->", path, "total:", len(bank["puzzles"]))
    elif args.out:
        os.makedirs(os.path.dirname(os.path.abspath(args.out)), exist_ok=True)
        tmp = args.out + ".tmp"
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump({"version": 3, "puzzles": miner.puzzles}, f, ensure_ascii=False, separators=(",", ":"))
        os.replace(tmp, args.out)
        print("written:", args.out)
    return 0


if __name__ == "__main__":
    sys.exit(main())
