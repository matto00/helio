#!/usr/bin/env python3
"""Per-shard backend step timings for CI runs, counted as DISTINCT job executions.

The attempts API returns carried-over job records (identical started_at/completed_at) for jobs an attempt did not
re-run, so rows are deduplicated by (run, job name, started_at, completed_at); the first attempt that shows an
execution is the one printed.

Usage: extract-backend-timings.py RUN_ID [RUN_ID ...]
pre = job start to "Compile and test" start; post = its end to job end; slow = other steps >= 15 s.
"""
import json
import subprocess
import sys
from datetime import datetime


def t(s):
    return datetime.fromisoformat(s.replace("Z", "+00:00")) if s else None


def secs(a, b):
    return int((t(b) - t(a)).total_seconds()) if a and b else None


def gh(path):
    return json.loads(subprocess.check_output(["gh", "api", path]))


repo = subprocess.check_output(["gh", "repo", "view", "--json", "nameWithOwner", "-q", ".nameWithOwner"]).decode().strip()
for rid in sys.argv[1:]:
    run = gh(f"repos/{repo}/actions/runs/{rid}")
    seen = set()
    for att in range(1, run["run_attempt"] + 1):
        jobs = gh(f"repos/{repo}/actions/runs/{rid}/attempts/{att}/jobs?per_page=100")["jobs"]
        for j in sorted(jobs, key=lambda j: j["name"]):
            if not j["name"].startswith("backend ("):
                continue
            key = (j["name"], j["started_at"], j["completed_at"])
            if key in seen:
                continue
            seen.add(key)
            steps = {s["name"]: s for s in j["steps"]}
            ct = steps.get("Compile and test", {})
            pre = secs(j["started_at"], ct.get("started_at"))
            test = secs(ct.get("started_at"), ct.get("completed_at"))
            post = secs(ct.get("completed_at"), j["completed_at"])
            total = secs(j["started_at"], j["completed_at"])
            slow = [f"{n}={secs(s['started_at'], s['completed_at'])}s({s['conclusion']})"
                    for n, s in steps.items()
                    if n != "Compile and test" and s.get("started_at") and s.get("completed_at")
                    and (secs(s["started_at"], s["completed_at"]) or 0) >= 15]
            print(f"run={rid} sha={run['head_sha'][:9]} ev={run['event']} att={att} {j['name']:12} "
                  f"concl={j['conclusion']} total={total}s pre={pre}s test={test}s post={post}s slow=[{'; '.join(slow)}]")
