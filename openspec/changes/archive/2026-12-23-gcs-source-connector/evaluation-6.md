## Evaluation Report — Cycle 5 re-evaluation (evaluation-6.md)

Reviewed HEAD `641f6334c62268f64160783cccd6c17897125654`, which is the same commit as origin. This report re-checks the two change requests from evaluation-5. They were addressed in 213fd078b and 641f6334c.

### Phase 1: Spec Review — PASS

`git diff --stat 0f4c6c52a HEAD` lists exactly three files:

- `scripts/e2e-backend.sh` (+2/-2);
- `red-run/e2e-backend-sbt-heap-local.txt`;
- `evaluation-5.md`, now committed.

Nothing else has changed since 0f4c6c52a: no product code, schema, spec or test. The evaluation-5 findings on scope, the merge, C1-C5, the CI callers, the gitignore of `.jvmopts` and the 2 GiB sizing all still hold.

### Phase 2: Code Review — PASS

- **CR2 is closed.**
  - `scripts/e2e-backend.sh:90`: after "backend healthy after Ns", `wait`'s success branch now runs `grep -a 'ans: Long' "$LOG" | tail -1`. The comment at line 80 says so.
  - No `set -e` is in effect, so a log without a heap line still ends in `exit 0`.
  - I checked both cases with a stub sbt and a throwaway local health endpoint, which I stopped by its exact PID. With a heap line in the log, `wait` printed `[info] ans: Long = 2147483648` and exited 0. Without one, it printed nothing extra and exited 0. Evidence ref: `/home/matt/Development/helio/.concertino/runs/HEL-564/evidence/.concertino/scratch/HEL-564/eval6/wait-success.txt`.
  - The `mode=server` lines that the selftests assert on are unchanged.
- **CR1 is closed.**
  - The default-run section now carries its own run (pid 2549965). It shows `[info] ans: Long = 2147483648` from `wait`'s new output, plus a note of the matching grep result from that run's log.
  - The heading now states that `CI` and `E2E_SBT_XMX` were unset.
  - The 3g section now says it ran before the `wait` change.
  - The re-captured line has no ANSI colour codes, unlike the raw log line in the earlier capture. That is consistent with how it was copied, and the value is what the stub and my own evaluation-5 cold probe (`-J-Xmx2g`, `ans: Long = 2147483648`) predict.
- **Selftests, run fresh: all four exit 0.**

  | Selftest | `CI` unset | `CI=true` |
  | --- | --- | --- |
  | `npm run selftest:e2e-backend-lane` | exit 0, "all e2e-backend lane-start checks passed" | exit 0, same message |
  | `npm run selftest:ci-sbt` | exit 0, "all ci-sbt checks passed" | exit 0, same message |

  Evidence refs:
  - `/home/matt/Development/helio/.concertino/runs/HEL-564/evidence/.concertino/scratch/HEL-564/eval6/selftest:e2e-backend-lane-CIunset.txt`
  - `/home/matt/Development/helio/.concertino/runs/HEL-564/evidence/.concertino/scratch/HEL-564/eval6/selftest:ci-sbt-CItrue.txt`

  No `backend/.jvmopts` was left in the worktree, and `git status` is clean.
- **File size:** `scripts/e2e-backend.sh` is still 134 lines.
- **CI supporting evidence (not required for this verdict):**
  - On 641f6334c (run 51392011265), every e2e leg and e2e-prod-build was still pending when I checked, so the runner's own `ans:` line is not yet visible.
  - On the previous head 0f4c6c52a, which has the same heap settings (run 51388415586), the formerly failing legs reached "backend healthy" with no `Java heap space`: leg 2 after 40 s, leg 12 after 53 s and leg 14 after 101 s. Those legs were then cancelled by the new push, and e2e-prod-build passed.

### Phase 3: UI Review — N/A

No UI-trigger files changed.

### Overall: PASS

### Non-blocking Suggestions

- Once the 14 legs on 641f6334c are green, check that their logs show `ans: Long = 2147483648` after "backend healthy". That is the first measurement taken on the runner itself.
