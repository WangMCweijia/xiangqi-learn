import json, subprocess, time, sys

TOKEN = subprocess.check_output(
    "printf 'protocol=https\\nhost=github.com\\n\\n' | git credential fill | sed -n 's/^password=//p'",
    shell=True, cwd="/workspace").decode().strip()
REPO = "WangMCweijia/xiangqi-learn"
BRANCH = "fix/copy-scope"
BASE_TAG = "tag-78"


def api(url, method="GET", data=None):
    cmd = f'curl -s -X {method} -H "Authorization: Bearer {TOKEN}" -H "Accept: application/vnd.github+json" "{url}"'
    if data:
        cmd += f" -d '{data}'"
    return json.loads(subprocess.check_output(cmd, shell=True).decode(), strict=False)


pulls = api(f"https://api.github.com/repos/{REPO}/pulls?head=WangMCweijia:{BRANCH}&state=open")
if not pulls:
    print("NO PR"); sys.exit(1)
num = pulls[0]["number"]
sha = pulls[0]["head"]["sha"]
print("pr", num, "sha", sha, "state", pulls[0].get("mergeable_state"), flush=True)

ok = False
for i in range(80):
    d = api(f"https://api.github.com/repos/{REPO}/commits/{sha}/check-runs")
    runs = d.get("check_runs", [])
    print(i, [(r["name"], r["status"], r.get("conclusion")) for r in runs], flush=True)
    if runs and all(r["status"] == "completed" for r in runs):
        bad = [r for r in runs if r.get("conclusion") not in ("success", "neutral", "skipped")]
        if bad:
            print("CI FAIL", [(r["name"], r.get("conclusion")) for r in bad], flush=True)
            sys.exit(1)
        ok = True
        break
    if not runs:
        wf = api(f"https://api.github.com/repos/{REPO}/actions/runs?head_sha={sha}")
        print("  no check-runs; workflow runs:", wf.get("total_count"), flush=True)
    time.sleep(15)

if not ok:
    print("CI TIMEOUT"); sys.exit(2)

m = api(f"https://api.github.com/repos/{REPO}/pulls/{num}/merge", "PUT", '{"merge_method":"squash"}')
print("merge", m.get("merged"), m.get("message"), flush=True)
if not m.get("merged"):
    sys.exit(3)

for i in range(90):
    rel = api(f"https://api.github.com/repos/{REPO}/releases?per_page=1")
    t = rel[0]["tag_name"] if rel else ""
    if t and t != BASE_TAG:
        print("RELEASE", t, [(a["name"], a["size"]) for a in rel[0].get("assets", [])], flush=True)
        sys.exit(0)
    print("wait release", i, t, flush=True)
    time.sleep(10)

print("RELEASE TIMEOUT"); sys.exit(4)
