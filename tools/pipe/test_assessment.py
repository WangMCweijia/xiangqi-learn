#!/usr/bin/env python3
"""真机自动化：走完一轮教材测评（7 道杀法题），验证"走对即通过"。

依赖：adb 在 D:/Android/Sdk/platform-tools/adb.exe，App 已安装并停在学习中心。

流程：
1. pm clear（清等级，使测评入口可见）
2. 启动 App → 学习 → 能力测评
3. 每题：从 PuzzleDebug 日志读出 sol，逐着点击攻方着法（防守由 App 自动播）
4. 点"下一题"直到第 7 题结束
"""
import subprocess
import sys
import time
import re

ADB = "D:/Android/Sdk/platform-tools/adb.exe"
PKG = "com.zfdang.chess"

# 棋盘网格（1272x2800 实测）：9 条竖线 77..1195，10 条横线 427..1684
X0, DX = 77.0, 139.75
Y0, DY = 427.0, 139.67


def adb(*args, timeout=30):
    return subprocess.run([ADB, *args], capture_output=True, text=True, timeout=timeout)


def tap(px, py):
    adb("shell", "input", "tap", str(int(px)), str(int(py)))
    time.sleep(0.35)


def ucci_to_xy(ucci):
    fx = ord(ucci[0]) - 97
    fy = 9 - int(ucci[1])
    tx = ord(ucci[2]) - 97
    ty = 9 - int(ucci[3])
    return (X0 + fx * DX, Y0 + fy * DY), (X0 + tx * DX, Y0 + ty * DY)


def logs():
    out = adb("logcat", "-d", "-s", "PuzzleDebug:D", "-t", "400").stdout
    return out


def ui_texts():
    adb("shell", "uiautomator dump /sdcard/ui.xml")
    xml = adb("shell", "cat /sdcard/ui.xml").stdout
    return re.findall(r'text="([^"]*)"', xml)


def find_bounds(label):
    adb("shell", "uiautomator dump /sdcard/ui.xml")
    xml = adb("shell", "cat /sdcard/ui.xml").stdout
    m = re.search(r'text="%s"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"' % re.escape(label), xml)
    if not m:
        return None
    a, b, c, d = map(int, m.groups())
    return ((a + c) // 2, (b + d) // 2)


def latest_load():
    """返回最近一次 load 的 (id, sol list)。"""
    ids = re.findall(r"load id=(\S+) steps=\d+ fen=\S+ sol=\[([^\]]*)\]", logs())
    if not ids:
        return None
    pid, sol = ids[-1]
    moves = [m.strip().strip("'\"") for m in sol.split(",") if m.strip()]
    return pid, moves


def engine_verdicts():
    """本场里引擎核验出现过几次（题库正解之外另有他解时才会有）。"""
    text = logs()
    return len(re.findall(r"(engine confirmed mating|engine denied mating|engine verdict timeout)", text))


def wait_for(*needles, timeout=8.0):
    """轮询界面文字直到出现任一关键词。

    不能再用固定 sleep：题库正解之外的着法现在要先让引擎核验（movetime 1500），
    慢的时候要 2 秒才出结果，固定等待会把界面读到一半就断言。
    """
    end = time.time() + timeout
    while time.time() < end:
        joined = " ".join(ui_texts())
        for needle in needles:
            if needle in joined:
                return needle
        time.sleep(0.6)
    return None


def play_puzzle(idx, total):
    got = latest_load()
    if not got:
        print(f"[{idx}] 没读到题目数据")
        return False
    pid, sol = got
    print(f"[{idx}/{total}] {pid} 正解 {sol}")
    # 攻方着法在偶数位
    attacker = [m for i, m in enumerate(sol) if i % 2 == 0]
    for step, mv in enumerate(attacker, 1):
        (fx, fy), (tx, ty) = ucci_to_xy(mv)
        tap(fx, fy)
        tap(tx, ty)
        hit = wait_for("解题成功", "这条防守线走不出来", "异常", "不对", timeout=8.0)
        joined = " ".join(ui_texts())
        if hit == "解题成功":
            print(f"    第{step}着 {mv} -> 解题成功")
            return True
        if hit in ("异常", "不对", "这条防守线走不出来"):
            print(f"    第{step}着 {mv} -> 失败[{hit}]: {[t for t in joined.split() if t][:12]}")
            return False
        print(f"    第{step}着 {mv} -> {[t for t in ui_texts() if t and len(t) < 30]}")
    return True


def main():
    adb("shell", "pm", "clear", PKG)
    time.sleep(1)
    adb("shell", "monkey", "-p", PKG, "-c", "android.intent.category.LAUNCHER", "1")
    time.sleep(4)
    pos = find_bounds("学习")
    if not pos:
        print("找不到『学习』按钮", ui_texts()[:20])
        return 1
    tap(*pos)
    time.sleep(2)
    pos = find_bounds("能力测评")
    if not pos:
        print("找不到『能力测评』", [t for t in ui_texts() if t][:20])
        return 1
    tap(*pos)
    time.sleep(3)
    # 不清 logcat：latest_load() 取最后一条 load，正好是当前题
    for i in range(1, 8):
        ok = play_puzzle(i, 7)
        nxt = find_bounds("下一题") or find_bounds("完成")
        if not nxt:
            print(f"[{i}] 没有下一题按钮")
            return 1
        tap(*nxt)
        time.sleep(2)
    print("=== 7 题走完 ===")
    verdicts = engine_verdicts()
    if verdicts:
        print(f"引擎核验触发 {verdicts} 次（正常走题库正解时不该有；有说明正解被判为另解，需查日志）")
    print([t for t in ui_texts() if t][:20])
    return 0


if __name__ == "__main__":
    sys.exit(main())
