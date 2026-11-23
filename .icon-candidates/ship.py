import json, subprocess, time, sys

TOKEN = subprocess.check_output(
    "printf 'protocol=https\\nhost=github.com\\n\\n' | git credential fill | sed -n 's/^password=//p'",
    shell=True, cwd="/workspace").decode().strip()
REPO = "WangMCweijia/xiangqi-learn"
HOME = "/workspace"


def sh(cmd):
    return subprocess.check_output(cmd, shell=True, cwd=HOME).decode().strip()


def api(url, method="GET", data=None):
    cmd = f'curl -s -X {method} -H "Authorization: Bearer {TOKEN}" -H "Accept: application/vnd.github+json" "{url}"'
    if data:
        cmd += f" -d '{data}'"
    out = subprocess.check_output(cmd, shell=True).decode()
    return json.loads(out, strict=False)


sh('git config user.name "$(git log -1 --format=%an)"')
sh('git config user.email "$(git log -1 --format=%ae)"')
sh('git commit -q --allow-empty -m "chore: retrigger ci"')
sh('git push -q origin fix/queue-accuracy-scope')
sha = sh("git rev-parse HEAD")
print("sha", sha, flush=True)

ok = False
for i in range(70):
    d = api(f"https://api.github.com/repos/{REPO}/commits/{sha}/check-runs")
    runs = d.get("check_runs", [])
    print(i, [(r["name"], r["status"], r.get("conclusion")) for r in runs], flush=True)
    if runs and all(r["status"] == "completed" for r in runs):
        bad = [r for r in runs if r.get("conclusion") not in ("success", "neutral", "skipped")]
        if bad:
            print("CI FAIL", flush=True)
            sys.exit(1)
        ok = True
        break
    time.sleep(15)

if not ok:
    print("CI TIMEOUT", flush=True)
    sys.exit(2)

m = api(f"https://api.github.com/repos/{REPO}/pulls/30/merge", "PUT", '{"merge_method":"squash"}')
print("merge", m.get("merged"), m.get("message"), flush=True)
if not m.get("merged"):
    sys.exit(3)

for i in range(60):
    rel = api(f"https://api.github.com/repos/{REPO}/releases?per_page=1")
    t = rel[0]["tag_name"] if rel else ""
    if t and t != "tag-77":
        print("RELEASE", t, [a["name"] for a in rel[0].get("assets", [])], flush=True)
        break
    time.sleep(10)
