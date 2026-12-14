## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD bd4fff4198f59098fc67044ff08a6b73b879df09 (planning artifacts untracked in the worktree).

### What I verified (with evidence)

- **Ticket matches Linear.** `mcp__linear__get_issue HEL-2138`: the four ACs are the same as in ticket.md.
- **CI failure is as the premise says.** From `gh api ... jobs/151383789165/logs`, lines 294, 504-511: the apt `sbt` 2.1.2 package is **23.1 kB**, so it holds only the runner script and no launcher. Then `entering thin client - BEEP WHIRR` at 0.520 s, and at 300.5 s `sbt server did not start within 300 seconds`, then `cat: .../sbt-launch-2.1.2.jar.sha1: No such file or directory`, then the shasum message. design.md's Context is accurate.
- **The hypothesis is plausible from the runner source.** I read the runner at `sbt/bin/sbt` in the official 2.0.9 tarball; the apt 2.1.2 runner is the same family and task 1.1 must read it. Its `download_url` (lines 139-152) runs `curl --silent -L "$url" --output "$jar"`, with no `--fail`, no `--connect-timeout` and no `--max-time`. `acquire_sbt_jar` (154-189) downloads the jar, then the `.sha1`, then `cat`s the `.sha1` into `shasum -c`. So a stalled first curl is unbounded, and a `.sha1` that never arrives gives exactly the CI message. Task 1 still has to prove it; the planned probe can do that.
- **D1 is feasible: the tarball ships the launcher.** I downloaded `sbt-2.0.9.tgz` (58,461,072 bytes) from the GitHub release. Its SHA-256, `351087fb5ad0d8b271f21b4c6f8e4912c8f6dbf81e1d06fe215bb165f14668b3`, equals the published `.sha256`. `tar tzv` lists `sbt/bin/sbt-launch.jar` (3,827,119 bytes) and `sbt/bin/sbtn-x86_64-pc-linux`. Runner line 574 is `[[ -f "$sbt_jar" ]] || acquire_sbt_jar` and `jar_file` is `${sbt_home}/bin/sbt-launch.jar`, so with the tarball install the launcher download path is not reached. The 2.0.9 runner documents `--server` ("run sbt server in the foreground, instead of using sbtn", line 647). D3 is valid for the pinned runner.
- **Live tree.** The Dockerfile builder stage is as design.md describes. `.dockerignore` excludes only `backend/.env`. build.properties is `sbt.version=2.0.9`. In ci.yml the `docker-image` job has `timeout-minutes: 8` and is in `ci-complete.needs`. `ci-sbt.sh` always adds `--server`, which is the precedent D3 cites. `cd-backend.yml:46` builds the same Dockerfile. The existing spec `openspec/specs/ci-production-image-build/spec.md` has no apt/sbt requirement to MODIFY, so ADDED is correct. `selftest:e2e-apt-deps` gives a CI-wired bash selftest precedent (ci.yml:192).
- **Hygiene.** `openspec validate pin-docker-sbt-launcher --type change` prints "valid". There are no TODO/TBD/"later" placeholders in proposal, design, tasks or spec.
- **AC coverage.**
  - AC1 (probe first) is covered by tasks 1.1-1.3.
  - AC2 (reliable, retrying, named failure) is covered by D1/D2 and tasks 3.2 and 4.3.
  - AC3 (nothing unverified) is covered by D1/D2 and the spec.
  - AC4 (builds and runs as before) is covered by 4.1 and 4.2.
  - Scope: the `.dockerignore` hardening (D5) goes beyond the ACs. It is justified by the binding driver constraint C1, which requires a local full-context build to be env-file-free. I accept it.

### Verdict: REFUTE

The design direction is sound and I verified it works: the official tarball ships `sbt-launch.jar`, its runner skips the download when the jar is present, and `--server` exists. Three planning defects would still let the work "pass" without proving what it claims. Each is a small revision to the artifacts.

### Change Requests

1. **Add a falsifiable acceptance signal for "no launcher download"** (spec scenario "dependency resolution after install"; tasks 4.1 and 4.3).
   - Task 4.1 proposes to show "no sbt-launch download" from the build log. That is evidence-shaped non-evidence. The runner logs the download only through `dlog`, which prints only under `$sbt_debug` (runner lines 123-125, 169). Today's *successful* apt-based builds therefore produce exactly the same log: no download line, although they do download.
   - Replace this with a measurement that would go red on the old path. For example, run the dependency-resolution step with `SBT_LAUNCH_REPO` pointed at an unroutable or refusing URL (e.g. `http://127.0.0.1:9`), or assert after `sbt update` that `~/.cache/sbt/boot/sbt-launch/` does not exist in the builder. Then show the same check fails (or hangs and is bounded) against the current apt runner.
   - State the chosen signal in tasks.md 4.1/4.3.
2. **Make the red evidence meaningful** (tasks 2.1 and C12).
   - Running the self-test "against the not-yet-existing ... install path" is red only because the file is missing, which proves nothing about the defect.
   - Name the committed red explicitly. It should be task 1.3's deterministic reproduction against the *current* runner: a stub or blocked curl, showing the 300 s stall and the misleading `shasum mismatch` message, committed as e.g. `evidence/red-repro.txt` before implementation. task 4.3's after-run is then its green counterpart.
   - Keep the 3.3 mutations as the proof that the self-test is failable. Say in 2.1 that a "command not found" red does not count.
3. **Fix the single source of truth for the pinned version and SHA-256** (design D1, Risks; task 2.1).
   - D1 currently reads "pinned in the script (or a build ARG with a pinned default, both in the Dockerfile)". That allows two layouts, and it is internally garbled ("in the script ... both in the Dockerfile").
   - The self-test's version-vs-`build.properties` check and its checksum cases must exercise the same pin the Dockerfile actually uses. Otherwise a Dockerfile ARG can drift from a script default while the self-test stays green.
   - Pick one location, e.g. the script's defaults with the Dockerfile passing nothing, or Dockerfile ARGs that the self-test parses. State it in D1, and remove "executor decides" from the Risks bullet, because task 2.1 already commits to the check.

### Non-blocking notes

- **D2 time bounds.** "Bounds chosen so the worst case stays well inside the job's 8-minute `timeout-minutes`" is a constraint, not numbers. The build already measures ~195 s and the tarball is 58 MB, against ~3.8 MB for the old launcher jar. Something like 3 attempts with a 120 s max-time would blow the budget. Suggest that design.md state concrete values, e.g. connect-timeout 15 s, max-time 90 s, 3 attempts with a short backoff, and their worst-case total.
- **Residual stall outside scope.** After the change, the launcher still resolves sbt 2.0.9 core and library jars from Maven Central inside `sbt update`. That is coursier, with its own retry behaviour, and is listed as a non-goal. In the foreground it is now bounded only by the 8-minute job timeout. Record this residual in design.md so a future stall there is not mistaken for a regression of this fix.
- **Probe hygiene (task 1.3, C1).** When running the current runner on "the repo's backend/project files", copy only `build.properties`, `plugins.sbt`, `project/*.scala` and `build.sbt` into scratch. Do not bind-mount `backend/`, which contains the local `.env`.
- **Version coupling.** A Dependabot or Scala Steward bump of `sbt.version` will turn the version-check self-test red in CI until the tarball pin and SHA are bumped. That is intended; mention it in the script header so the failure message names both edits.
- **Optional consistency.** The tarball's published `.sha256` for 2.0.9 is `351087fb5ad0d8b271f21b4c6f8e4912c8f6dbf81e1d06fe215bb165f14668b3`. The executor should derive and record the pin independently, not copy it from this report.
