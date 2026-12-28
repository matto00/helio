## Context

`backend-compile` (HEL-2210) restores `backend-compile-v3-Linux-<key>`, compiles, and on a push to `main` saves the new entry. The
entry holds `backend/target/out` (sbt outputs, symlinks) and `~/.cache/sbt` (the store they point into). `e2e-setup` restores
the sbt dependency cache only and starts `sbt run` in the background beside npm, apt and the browser install.

Measured from finished runs, no CI run started (evidence/, scripts in the ticket's scratch folder):

| Figure | Value |
|---|---|
| Backend start to healthy today, per group | median 123 s (265 groups) |
| Other setup from the same moment | median 62 s |
| Blocking wait per run | 13.0 to 23.9 runner minutes |
| Start to healthy with nothing to compile (run 52244467527) | 45, 56, 60 s |
| Restore of the entry (90 compile jobs) | 8 to 20 s, median 14 s |
| Full main compile, group against compile job | factor 0.67, 0.97, 0.85 (evidence/factor.txt) |

## Decisions

**D1. Reuse the entry `main` already writes; write nothing.** Same three `path` lines in the same order and the same key and
prefix as the restore in `backend-compile` (the cache action hashes the path list into the entry's version, so another list
never matches). GitHub lets a pull request read `main`'s entries and its own only, and no step here saves, so a pull request
cannot feed another one. The repository's 10 GB (7.5 GB used) does not change.

**D2. Restore only when the change is small.** Zinc's incremental compile of a wide change runs in two rounds and costs as much
as a full compile, so the restore time is lost. Over 32 pushes to main: up to 15 changed files under `backend/src/main` meant a
compile of 28 s or less; 20 or more meant 29 to 66 s. Always restoring would have made 10 of 62 pull request runs slower (one by 12 runner minutes) and the whole run up to 55 s
longer. With this exact rule, over 62 pull request and 32 main runs (evidence/wall.txt, evidence/sensitivity.txt):

| | Pull requests | Main |
|---|---|---|
| Mean saving, runner minutes per run | 6.7 | 7.2 |
| Runs that restore nothing and work as today | 26 of 62 | 11 of 32 |
| Mean / smallest saving when it restores | 11.6 / 8.3 | 11.0 / 6.0 |
| Mean if a group compiles 1.5x / 2x slower than the compile job | 6.0 / 5.2 | 6.2 / 5.2 |
| Mean if the restore takes 6 s longer | 5.7 | 6.1 |
| Mean if ready takes 70 s, not 60, and the restore 3 s longer | 4.9 | 5.1 |

No run costs more runner minutes at the measured factor (at 2x, one push would lose 2.0). The replayed whole run is 19 s shorter on average over 15 runs, but not always: run 52368388159
(4 changed files, 28 s compile) saves 3.2 runner minutes and ends 8 s later.
The rule counts `git diff --no-renames --name-only HEAD^1 HEAD -- backend/src/main`: on a pull request HEAD is the merge commit
and HEAD^1 the base tip; on `main` HEAD^1 is the previous push. A changed build definition also skips: the
set that `scripts/ci-backend-cache-key.sh` keys on (`backend/build.sbt`, `backend/project/*.scala`, `*.sbt`, `build.properties`),
not the test weights and helpers beside it. When git cannot answer (a shallow checkout), skip and say so. The rule only decides speed: a
wrong answer can never make a group run old code.

**D3. sbt decides what to compile, by content.** Nothing here tells sbt that something is up to date. sbt 2 keys its cached
compile on the content of the sources and the classpath, not on file times, and zinc removes the classes of deleted sources.
`backend-compile` has relied on this since HEL-1287, and the backend suite runs on its output. It is proven once more on the
real backend (see Verification).

**D4. A bad restore is thrown away.** The restore step has `continue-on-error` and `SEGMENT_DOWNLOAD_TIMEOUT_MINS: 1` (the default is
10 minutes). The cache action hides a failed or cut-short unpack: it warns, the step succeeds with an empty `cache-matched-key`,
and the files already unpacked stay. sbt does not look again inside a class directory that exists, so these files must go. The
next step therefore gets the matched key and the step's outcome:

- empty key, or a failed step, and no `backend/target/out`: nothing arrived; say so.
- empty key, or a failed step, and `backend/target/out` exists: incomplete.
- a key, but `backend/target/out` or `~/.cache/sbt/v2/cas` is missing, or a link points nowhere: incomplete.

Incomplete means: delete `backend/target/out` and `~/.cache/sbt/v2`, write a `::warning::`, and the group compiles everything.

**D5. The restore runs in the foreground, before the backend starts.** An action step cannot run in the background, and sbt must
not start while its files are being unpacked. The figures above include this cost.

**D6. The log says what happened.** One line for the decision with its reason, one for the check with the restored key, and `e2e-backend.sh wait` prints
how many main source files the group compiled, or `unknown` when the log lacks the sbt lines it reads (never a false 0: sbt prints no
`compiling` line when nothing changed, so 0 needs `running (fork)` in the log; colour codes are stripped first). `/tmp/backend.log` is kept only for failed groups today, so without this line
nobody could see that the cache stopped working.

**D7. One script, one self-test.** `scripts/ci-e2e-compile-cache.sh decide|check`; self-test with a throwaway git repo and
home, run in the `frontend` job beside its siblings. It also checks the wiring: the restore's key, prefix and path list equal
those of `backend-compile`, nothing in the action saves that family, and every job that uses `e2e-setup` without `caches-only`
checks out with `fetch-depth: 2`.

## Verification

- Red first: the self-test fails without the script and wiring; then deliberate faults (count limit removed, dangling check
  removed, matched-key check removed, path order swapped, fetch-depth dropped) each make it fail.
- Never old code, on the real backend, with sbt's store in a private directory (never this desktop's shared `~/.cache/sbt`):
  build the entry's content from one commit, restore it over other sources with fresh file times, start sbt, and show
  (a) unchanged sources: 0 compiled; (b) one changed method body and one changed constant that another file inlines: both files and the dependent one are compiled
  and the new values are in the classes, with the old values shown in the restored classes first;
  (c) a deleted source: its class is gone; (d) an incomplete entry: the check throws it away and everything is compiled.
  This is recorded evidence, not a permanent test: the same mechanism runs in `backend-compile` on every run and the backend
  suite tests its output, so a permanent sbt test would only repeat that at 1 to 2 runner minutes per run.
- **Pass condition for the pull request's own CI run, before merge.** That run changes no backend file. All must hold: every group
  restored the entry and its log says 0 main source files compiled (if `main` moved, compare with the restored key first); the summed blocking time saved, measured as in
  evidence/measurements.md against the 15 runs fixed there, is at least 5 runner minutes; and the whole run is not longer, judged
  by the replay described there. Otherwise: do not merge, report the figures and stop.

## Risks / Trade-offs

- [setup-sbt saves its own disk cache from whichever job ends first on a new key (a new week or build definition)] -> if `backend-compile` failed, a group could save
  one with the restored content in it: larger once, not wrong.
- [The two images carry different JDK patch versions for a while] -> sbt may recompile everything after the restore: slow, not
  unsafe, and the count line shows it.
- [The entry was evicted] -> a miss: compile as today, one line in the log.
- [`e2e` runs on ubuntu-24.04 and `backend-compile` on ubuntu-latest] -> same checkout path, home, JDK distribution and
  `runner.os`; class files do not depend on the image. If sbt disagrees it compiles, which the count line shows.
- [Only CI can show the restore on the real runner] -> the pull request's run is that proof; no separate experiment is needed.

## Gate-Chain Implications Checklist

No file under `.husky/` and no script it runs is changed. The new script runs only in GitHub Actions.
- **What does it execute?** git, find, rm on two fixed paths.
- **What environment does it inherit, and from where?** The runner's step environment: HOME, GITHUB_OUTPUT, GITHUB_WORKSPACE.
- **Does it write anything outside its own sandbox?** `check` deletes `backend/target/out` and `~/.cache/sbt/v2`, only when the
  restore was incomplete, and refuses to run outside CI unless both roots are given explicitly.
- **Does it behave differently from a linked worktree than from a main checkout?** No; it uses `git -C <root>`.
- **What happens on its first run?** No state is needed.
