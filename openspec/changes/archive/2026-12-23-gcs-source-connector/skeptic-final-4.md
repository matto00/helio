## Skeptic Report — final gate (round 4, skeptic-final-4.md)

Reviewed HEAD `9d2ee2a4db468c571ffaba8207f87b520affb4d4`. The base was resolved live with `resolve-review-base.sh <worktree> main origin`: exit 0, `3d483a317c88075cdbaf85956f30953c76f4b27e`.

### What I verified (with evidence)

**Scope since skeptic-final-3 (head 0f55c787a).** `git diff 0f55c787a..HEAD --stat` lists four files: `scripts/e2e-backend.sh` (+9/-2), `red-run/e2e-backend-sbt-heap-local.txt`, `evaluation-5.md` and `evaluation-6.md`. No product code, schema, spec, migration or test changed. The ticket-AC tracing in skeptic-final-1..3 is therefore about the same product tree. I spot-checked it cold:
- AC2 and AC4: the GCS path builds `ServiceAccountCredentials` only from the user's key (`GoogleServiceAccountToken.scala:24-25`). It requests only the `devstorage.read_only` scope (`GcsConnectorDriver.scala:39`). `git grep` over the GCS and object-storage files finds no `getApplicationDefault`, `getDefaultInstance` or `GOOGLE_APPLICATION_CREDENTIALS`.
- Migration: the PR adds only `V168__add_gcs_source_type.sql`, and `git ls-tree origin/main .../db/migration/` shows no V168.

**1. Does the heap reach the compiling JVM under `--server` on the runner? Yes, measured on the runner.**
- `scripts/e2e-backend.sh:82` runs `setsid $SBT --server "-J-Xmx$xmx" "eval java.lang.Runtime.getRuntime.maxMemory" run`. When `CI` is set, it also writes `backend/.jvmopts` with `-Xmx$xmx`, which is the HEL-1273 belt-and-braces seen at `ci.yml:349-356` and `:529-535`.
- `.gitignore:21` ignores `backend/.jvmopts`, so the CI-only write cannot dirty the tree.
- On this head's CI run 51392896849, every job I read prints `[info] ans: Long = 2147483648` right after `backend healthy`. That covers e2e-prod-build and e2e legs 2, 5, 6, 12 and 14, including the three legs that failed before.
- Each of those jobs also prints `exe=/usr/lib/jvm/temurin-21-jdk-amd64/bin/java` for the recorded PGID. So the setsid process is the sbt JVM itself, the same JVM that ran `eval` and compiles in-process. The number measures the compiler's heap, not a thin client's.
- Evidence (filtered lines only, no env sections): `/home/matt/Development/helio/.concertino/runs/HEL-564/evidence/.concertino/scratch/HEL-564/skeptic-final-4-ci-heap-lines.txt`. It contains 6 `ans: Long = 2147483648` lines and no `Heap space`.
- Local cold probe: `nice -n 19 sbt --server -J-Xmx2g "eval java.lang.Runtime.getRuntime.maxMemory"` in `backend/` printed `ans: Long = 2147483648`, against a 15.5 GiB default here.

**The failure the round fixes is real and fixed.**
- On the pre-fix head 0f55c787a (run 51378262572), e2e (12) job 158770596196 shows `[error] Java heap space` in e2e-setup.
- On 0f4c6c52a (run 51388415586), all 15 e2e jobs reached `backend healthy` (24-101 s) with zero `Heap space` lines. e2e-setup restores no compile output, so each of those was a full cold compile at the new heap.
- On this head, the e2e-prod-build, backend, backend-compile, frontend and frontend-jest jobs, and e2e legs 1-3, 5-7 and 9-12, have all completed with success. Legs 4, 8 and 13 were still in progress when I wrote this.
- `ObjectFormat.scala`, where the OOM hit, predates this PR. The PR adds about 1k lines of main-source Scala, which tipped an already marginal ~1 GiB sbt-launcher default. The heap was not masking a pathological file.

**2. Is 2 GiB sound on the 16 GB runner? Yes.**
- The e2e jobs run on `ubuntu-24.04`, the standard 4 vCPU / 16 GB runner.
- The budget is sbt at 2 GiB, plus the forked backend (`Compile / run / fork := true`, `build.sbt:95`; JVM ergonomic default of at most ~4 GiB, since `LocalJvmHeap` is local-only), plus Postgres, Vite and two Chromium workers. That stays well under 16 GB.
- The backend-compile job already compiles the same tree at 3g.
- The local effect is that a lane's `lane-start` sbt drops from about 15.5 GiB to 2 GiB. Lanes are meant to cap heaps anyway, and `E2E_SBT_XMX` overrides it.

**3. Could the eval break `run`, the PGID record or the diagnostics? No.**
- `eval` is a separate batch command ahead of `run`. It evaluates a constant expression in the build JVM, and `run` follows on success: all 15 jobs above reached `/health`.
- `$!` still names the `setsid` child. The `printf > .jvmopts` runs earlier in the same subshell, in the foreground, so it does not change `$!`. `mode=server pgid=… exe=…java` matches before and after.
- `die` and its thread-dump capture are unchanged.
- The STAGE_TIMEOUT regex (`compiling|done compiling|running \(fork\)|Nothing to compile`) is unaffected: `eval` prints none of those strings and adds only a few seconds before compile.
- The new success-branch `grep -a 'ans: Long' "$LOG" | tail -1` cannot change the exit status. There is no `set -e` or pipefail, and an `echo` and then `exit 0` follow it. evaluation-6 tested the no-line case with a stub. Its pasted result agrees with the script text I read.

**4. Is the proof honest? Yes, with one labelling nit.**
- `red-run/e2e-backend-sbt-heap-local.txt` states plainly that the runner's 1 GiB default cannot be reproduced on a 62 GB machine. It claims only that the setting reaches the `--server` JVM. My local probe and the runner's own lines confirm that claim.
- Nit: the header says "runner-written logs, copied whole". The `CI=true E2E_SBT_XMX=3g` section's last line and the selftest sections are summaries, not raw output. The `(and grep …)` line is an annotation. None of them is load-bearing, because the on-runner `ans:` lines now prove the claim.
- No mtime or positional evidence is relied on anywhere in this gate.

### Verdict: CONFIRM

### Non-blocking notes
- The header of `red-run/e2e-backend-sbt-heap-local.txt` overstates "copied whole" for its summarised sections. The CI lines supersede it.
- e2e legs 4, 8 and 13 on run 51392896849 were still running at report time. The usual merge-readiness check still has to see them green.
- No UI changed since the last design review, so the visual pass was not re-run (skeptic-final-1..3 covered it).
