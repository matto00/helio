## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `3a3cb7b6df86adcaa28692279c834eeaa3a675e9`. Base resolved live with `resolve-review-base.sh`:
`4f50199c2b88e85197c31e4825711aa8fe3b555a`. A fresh `git fetch origin main` gives the same SHA, so main has not moved. The
worktree is clean apart from the untracked `evaluation-1.md`.

### What I verified (with evidence)

- **Diff scope.** `git diff 4f50199c2...HEAD -- backend/` touches six test files only: `RequestCpu.scala`, which is now 72
  lines, and the five same-hash specs. `backend/src/main` has no diff. There is no migration. AC3 is met.
- **The helper (`RequestCpu.belowHashedMap`, RequestCpu.scala:45-62).** I read it in full.
  - It runs three back-to-back pairs: one immutable `HashMap` of `names`, consumed through a volatile write, then the request.
    Both sides use the same process-CPU meter.
  - It asserts `min(request) <= 0.8 * min(baseline)`.
  - It prints the ratio before it rethrows the request's own failure.
  - If the request throws on run 1, the loop stops and the throwable is rethrown. A failed refusal therefore cannot be
    swallowed into a green.
  - `math.max(base, 1.0)` only guards a division by zero.
- **No vacuous pass.** Every call site passes the probe's own 16,000 same-hash names:
  - `val probe = SameHashNames.sameHash(RequestCpu.Probe)` in DraftPreview:12, Step:15 and Source:21.
  - `ids` in DraftSave.
  - `SameHashNames.sameHash(RequestCpu.Probe)` in Proposal.

  No call site overrides `fraction`. The request bodies are real route calls that assert their status, and the measured request
  CPU is non-zero in every run (30 to 200 ms). A probe could only be loosened by inflating the baseline's `names`, and no call
  site does that.
- **AC1 (draft save).**
  - Red on c7a0af5c9: ratio 18.40 (`r1-blocked-DraftSaveSameHashSpec.txt`). The unmodified spec is red there too, at the warm-up,
    because that tree did not refuse the ids.
  - Red under MA: 2.83, with the helper's own failure text (`r2-MA.txt`).
  - Green: 0.23 to 0.26 locally, and 0.18 in my contended run below.
  - The D4 warm-up is present (`refusedAtProbeSize()` before the helper).
- **AC2 (the other 11 probes).** I read the raw `MEASURED` lines in every r1, r2 and green file myself. They match the
  mutations.md and measurements.md tables row for row.
  - R1 (pre-fix): 2.77 or more for the 11 probes where it applies.
  - R2: every probe is above 0.8. The weakest is analyze-proposal at 1.20, which is still 1.5x the bar.
  - The CPU-assertion failure text ("the request cost ... allowed 0.80 (RequestCpu.scala:60)") is present for every probe in at
    least one R2 file. Source headers shows it under MA; its M2 line is ratio-only because of the temporary `Try`, which
    mutations.md discloses.
- **Does the single MA mutation really reach each probe?** It is backed by both the call graph and the runs.
  - `git grep 'RequestNameLimits.problem' -- backend/src/main` lists the sites the D2 table needs:
    - `DraftCallerNames.scala:23`
    - `ProposalClientIds.scala:16`
    - `DraftPreviewRequestDecoder.scala:54` and `:112`
    - `PipelineCreatePreflight.scala:35`
    - `SourceConfigPayloads.scala:183` (headers and parameters)
    - `DataSourceService.scala:267` (static columns)
    - `DataSourceRowReadOps.scala:110` (schema edit)
  - Rename keys and targets reach `problem` through `rawProblem`/`jsonProblem`.
  - The runs agree. Every MA-claimed probe turns red with its own label at 1.2 to 2.8. The stored-config GET, which does not go
    through `problem`, stays at 0.08 under MA, and it is red under M3 at 2.67. So the mutation discriminates per probe: it does
    not turn every probe red at once.
- **Static dataset create (driver ruling `keep-with-r2-only`).** mutations.md has its own section, "R1 does not apply". It
  states plainly that the pre-fix code answers 201 at ratio 0.55, that the R1 red is the status assertion only, and that the CPU
  assertion is proved by R2 only (MA 1.43 and 1.36). The raw line is in `r1-blocked-SourceSameHashRequestRoutesSpec.txt`. The
  ruling's condition is met.
- **Can the bar pass reliably on CI? This is my own adversarial run, the check the executor's nice-loop test was too weak to
  make.**
  - Before starting I waited until only one other lane's JVM workload was running, so this made at most 2.
  - I ran the five specs with the whole sbt process tree pinned to 2 physical cores / 4 logical CPUs (`taskset -c 2,3,8,9`). That
    is a 4-vCPU runner with SMT siblings.
  - Two busy loops ran pinned on CPUs 8 and 9, the SMT siblings of 2 and 3, both at nice 19. Their exact PIDs were 356694 and
    356695, both stopped by PID and confirmed gone.
  - Command: `HELIO_TEST_JVM_XMX=2g taskset -c 2,3,8,9 nice -n 19 sbt -J-Xmx3g "testOnly <five specs>"`.
  - Result: 30 succeeded, 0 failed, exit 0, run completed in 73 s.
  - The contention showed up: the hashed-map baseline rose from about 600 ms idle to **930-1110 ms**, about 1.6x.
  - The ratios did not rise. They **fell slightly**, maximum **0.18** (draft save; the idle maximum was 0.33). Every probe:

    | Probe | Ratio |
    | -- | -- |
    | draft save | 0.18 |
    | rename keys | 0.06 |
    | rename targets | 0.07 |
    | pipeline create | 0.05 |
    | stored GET | 0.06 |
    | preview step config | 0.15 |
    | preview frame row | 0.15 |
    | source headers | 0.14 |
    | source parameters | 0.13 |
    | static columns | 0.11 |
    | schema edit | 0.12 |
    | analyze-proposal | 0.11 |

  - This is the self-authenticating version of D3's claim that runner inflation cancels in the ratio. It rests on content, not
    on mtimes.
  - Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-2248/evidence/.concertino/scratch/HEL-2248/skeptic-final/pinned-contended.txt`.
    Its first line is the HEAD SHA, printed by the same command. sha256 `7ded78b5...216569e3`.
  - The old fixed bar would have failed this same run's draft save at any absolute request CPU over 600 ms. The new bar would
    tolerate up to about 790 ms here.
- **Could the change hide a real regression?** Locally the effective ceiling is now about 0.8 x 600 = 480 ms, which is tighter
  than the old 600 ms. It scales with runner speed, but only through the baseline, which is a pure in-process CPU workload.
  - A quadratic structure over the names costs at least one baseline, so it fails on every probe. MA proves that.
  - A linear-but-heavier regression is caught once it passes 0.8 baselines, the same class of protection as before.
  - The one thing the ratio cannot catch is a regression that also makes the baseline equally slower in the same process (for
    example a JVM-wide slowdown). That is not a request-path regression.
- **HEL-2249.** `RequestCpu` has no shared mutable state that anything reads (the `consumed` volatile is write-only). The
  evaluator reproduced the `DataSourceRoutesRowsAppendSpec` failure on an `origin/main` detached tree, so this change did not
  cause it.
- **Iron laws.** This is not a bug fix in production code, so no root-cause probe is needed. Red-first holds: the R1 and R2
  commit `53b05b104` comes before the implementation commit `3a3cb7b6d`, and the red files are raw runner output that starts
  with the tree SHA.
- **UI.** No `frontend/**` change, so the design judgment step does not apply.

### Verdict: CONFIRM

### Non-blocking notes

- Task 2.13 (CI ratios of two attempts and the backend leg wall times, with an escalation on any ratio above 0.6) is still the
  binding post-PR check. My pinned run makes a CI breach unlikely, but it does not replace that check. Watch the leg wall time:
  the change adds about 20 s locally and up to about 60 s on CI, against ci-sbt's 720 s deadline.
- measurements.md, "Loaded" section: "Because the load runs at the lowest priority it takes only idle CPU" is inaccurate. sbt
  also ran at nice 19, so the loops competed at equal priority. The conclusion ("weak load test") still stands, because the
  loops were not pinned onto the JVM's SMT siblings.
- The D2 table's predicted R2 ratios (for example analyze-proposal >= 1.32) came from the old warm-up-less g. mutations.md
  reports the measured values honestly. The design's predicted column is now stale, but it is not load-bearing.
