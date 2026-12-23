## Evaluation Report — Cycle 5 (evaluation-5.md)

Reviewed HEAD `0f4c6c52ad169c0b0e48eabe8049a8167ece99f4`: "HEL-564 Give the e2e backend's sbt build an explicit 2 GiB heap and print it". It sits on top of:

- 0f55c787a: the skeptic report;
- ba3439f46: the merge of origin/main 3d483a317 (HEL-2248);
- 5818200f9: the cycle-4 evaluator report.

This round's scope is the driver-approved narrow extra round, with no behaviour change. Its goal is to fix the CI e2e legs 2, 12 and 14, which hit `Java heap space`.

### Phase 1: Spec Review — PASS

- **(a) Scope.**
  - `git diff --name-only 0f55c787a 0f4c6c52a` lists only two files:
    - `scripts/e2e-backend.sh` (+8/-1, `start` case only);
    - `red-run/e2e-backend-sbt-heap-local.txt`.
  - No product source, schema, spec or test changed. This is no product behaviour change.
- **The merge ba3439f46 is clean.**
  - Each file it brought in matches origin/main 3d483a317 exactly (`git diff 3d483a317 ba3439f46 -- <merged files>` is empty).
  - origin/main is an ancestor of HEAD.
- **C1.** V168 is still free on origin/main, whose latest migration is V167. No other migration was added.
- **C2-C5.** Untouched by this round. They were verified in cycles 2-4, and the code is the same.

### Phase 2: Code Review — FAIL

I ran these myself on this HEAD (evidence in `.concertino/scratch/HEL-564/eval5/`).

**(f) Selftests**

| Check | Result |
| --- | --- |
| `npm run selftest:e2e-backend-lane` | exit 0, "all e2e-backend lane-start checks passed" |
| `npm run selftest:ci-sbt`, with `CI` unset and `CI=true` | exit 0 both times. It drives `e2e-backend.sh start`/`wait` with a stub sbt, including e2e-die and no-client-mode. |
| `npm run check:ci-sbt-guard` | exit 0 |
| `check:no-e2e-test-hooks-in-deploy` and its selftest | exit 0 |
| `npm run format:check` | exit 0 |
| `npm run lint` | exit 1. All 34 errors are in the gitignored rendered `scripts/concertino/**`; none is in a tracked file. That matches the commit's disclosure of the `-n` commit (CON-185 satisfied). |

**(b) The argv and `.jvmopts`, with a stub `SBT_CMD` that prints its argv**

Evidence ref: `/home/matt/Development/helio/.concertino/runs/HEL-564/evidence/.concertino/scratch/HEL-564/eval5/stub-argv.txt`.

- With `CI` unset: `[--server] [-J-Xmx2g] [eval java.lang.Runtime.getRuntime.maxMemory] [run]`, and no `.jvmopts` is written.
- With `E2E_SBT_XMX=3g`: `-J-Xmx3g`.
- With `CI=true`: the same argv, and `.jvmopts` holds `-Xmx2g` (or `-Xmx3g` with the override).

**(b) The eval measures the compiling JVM**

- `eval` runs in the sbt `--server` JVM, the same JVM that compiles. `Compile / run / fork := true` (`backend/build.sbt:95`) confirms that `run` itself is forked.
- `eval` is a separate command ahead of `run`, so it does not change what `run` does.
- The `wait` checks are untouched:
  - the PGID recorded by `setsid ... & echo $!`;
  - the `running (fork)` and `compiling|...` greps;
  - `die`'s log dump and thread capture.

**(c) `backend/.jvmopts`**

- `git check-ignore -v` gives `.gitignore:21:backend/.jvmopts`, and the file is untracked.
- No `.jvmopts` is left in the lane worktree.
- The CI-only write follows the ci.yml:355/534 precedent. The write cannot escape the runner.

**(d) Is 2 GiB enough?**

I ran a cold main compile of HEAD (985 Scala sources) in a throwaway worktree, with a fresh sbt 2 disk cache each time. Evidence ref: `/home/matt/Development/helio/.concertino/runs/HEL-564/evidence/.concertino/scratch/HEL-564/eval5/heap-probe-cold.out`.

| Heap | Printed `ans:` | Result |
| --- | --- | --- |
| `-J-Xmx1g` | `ans: Long = 1073741824` | success in 63 s |
| `-J-Xmx2g` | `ans: Long = 2147483648` | success in 49 s |

- So this machine does not reproduce the runner's OOM even when forced to 1 GiB. The slower 1 GiB compile is consistent with a heap near its limit, but that is not a red.
- 2 GiB doubles the failing ceiling. It fits the 16 GB runner beside:
  - the forked backend, at the JVM default of 1/4 of RAM, about 4 GB;
  - Vite;
  - two Chromium workers;
  - Postgres.
- The backend compile jobs use 3g on the same runner class, so 2g is the conservative side of the precedent but justified.
- Whether 2g is enough will only be shown by the runner's green legs. `e2e-prod-build` has already passed on 0f4c6c52a (job 158776325410, head_sha confirmed, backend healthy after 65 s, 22 passed). The 14 `e2e` legs were still pending when I checked.

**(e) CI callers**

- The only caller of `scripts/e2e-backend.sh start` is `.github/actions/e2e-setup/action.yml:65`.
- That action is used by:
  - ci.yml `e2e` (line 899);
  - ci.yml `e2e-prod-build` (line 1020);
  - e2e-slow.yml (line 62).
- GitHub Actions sets `CI=true`, so all three get `.jvmopts`.

**(h) Line counts:** `scripts/e2e-backend.sh` is 134 lines, and the red-run file is 39 lines.

**Issues**

1. **(g) The proof file has a mislabelled section.**
   - `red-run/e2e-backend-sbt-heap-local.txt`, section "## scripts/e2e-backend.sh lane-start (fixed script, default 2g): log line", shows `ans: Long = 3221225472`. That is 3 GiB, not 2 GiB.
   - This line is the later `CI=true E2E_SBT_XMX=3g` run's line. Both lane-starts write the same `<admin>/concertino-servers/e2e-backend.log`, and `start` truncates it. The live log still holds exactly that 3 GiB line.
   - So the file does not contain evidence that the script's default prints 2 GiB, though its heading says it does.
   - The bare-sbt sections ("-J-Xmx2g via --server", ".jvmopts -Xmx2g alone") are correct. The file is honestly labelled as not a red-on-runner.
2. **(g) The heap proof the comment promises never shows on a green CI run.**
   - The `ans: Long` line goes only to `$LOG` (`/tmp/backend.log`).
   - CI uploads that log only `if: failure()` (ci.yml:962 and 1075, e2e-slow.yml:88).
   - `wait` prints the log only from `die`.
   - The e2e-prod-build job log on 0f4c6c52a (2132 lines) contains no `ans:` line.
   - So the comment at `scripts/e2e-backend.sh:79-80` ("prints the JVM's real max heap into the log ... keep it, it is the heap proof") describes a proof that no one can read on a passing leg. The runner's own `ans:` line the brief is waiting for will not arrive.

### Phase 3: UI Review — N/A

No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` change since cycle 4. Cycle 4's UI review stands.

### Overall: FAIL

### Change Requests

1. Fix the default-2g section of `openspec/changes/archive/2026-12-23-gcs-source-connector/red-run/e2e-backend-sbt-heap-local.txt`. Either way works:
   - re-run `scripts/e2e-backend.sh lane-start` with `E2E_SBT_XMX` unset and `CI` unset, copy that run's `ans:` line before any other lane-start truncates the log, and confirm it reads `2147483648`; or
   - remove the section.

   Do not keep a 3 GiB line under a "default 2g" heading.
2. Make the heap proof visible on a passing run. In `scripts/e2e-backend.sh` `wait`'s success branch (line 90), also print the log's heap line, for example `grep -a 'ans: Long' "$LOG" | tail -1`, so every e2e job log carries the runner's measured heap. Alternatively, reword the comment at lines 79-80 to say the line is only visible in the failure artifact. The first option is preferred because it is what lets the runner's `ans:` line be confirmed at all.

   Re-run `npm run selftest:e2e-backend-lane` and `npm run selftest:ci-sbt` after either change. Their `wait` output assertions use `mode=server` and must still match.

### Non-blocking Suggestions

- Once the `e2e` legs are green, record the runner `ans:` line from CR 2 (expect `2147483648`) in the red-run file, as the green-on-runner counterpart.

### Critical Path

CYCLE 5 is past `EXECUTION_CYCLES: 3`; this is the driver-approved extra round.

- **What has to change:** both CRs are evidence and observability fixes in two files, with no product code. The heap change itself is correct, scoped, gitignore-safe, and inherited by every CI caller, and e2e-prod-build is already green on it.
- **Recommendation for the human:** apply CR 1 and CR 2 as a single tiny follow-on commit, then confirm the 14 `e2e` legs are green and show `ans: Long = 2147483648`. If the owner prefers not to spend another round, CR 2's reword option plus deleting the mislabelled section are both edits with no behaviour change.
