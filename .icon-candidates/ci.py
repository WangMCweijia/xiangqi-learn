import json, subprocess, time, sys

TOKEN = subprocess.check_output(
    "printf 'protocol=https\\nhost=github.com\\n\\n' | git credential fill | sed -n 's/^password=//p'",
    shell=True, cwd="/workspace").decode().strip()
SHA = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd="/workspace").decode().strip()
REPO = "WangMCweijia/xiangqi-learn"
print("sha", SHA)

for i in range(60):
    out = subprocess.check_output([
        "curl", "-s", "-H", f"Authorization: Bearer {TOKEN}",
        "-H", "Accept: application/vnd.github+json",
        f"https://api.github.com/repos/{REPO}/commits/{SHA}/check-runs"
    ]).decode()
    try:
        d = json.loads(out, strict=False)
    except Exception:
        print("parse fail", out[:200]); time.sleep(20); continue
    runs = d.get("check_runs", [])
    brief = [(r.get("name"), r.get("status"), r.get("conclusion")) for r in runs]
    print(f"[{i}] {brief}", flush=True)
    if runs and all(r.get("status") == "completed" for r in runs):
        bad = [r for r in runs if r.get("conclusion") not in ("success", "neutral", "skipped")]
        print("FINAL", "FAIL" if bad else "PASS")
        sys.exit(1 if bad else 0)
    time.sleep(20)
print("TIMEOUT")
sys.exit(2)
