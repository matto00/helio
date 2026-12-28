## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 6240aa146ab286a43be3b70954845f6253cf0d4c (the plan files are untracked). `prior-reports.sh`: READY count=0.

### What I verified (with evidence)

**The premise holds.** My re-computation still clears the ticket's 5 minutes, but with lower numbers than the design states.
- `node wall.mjs` reproduces `wall.txt` exactly, and the three evidence files equal the scratch copies.
- `wall.mjs` does not apply the designed rule. Its guard is `c.inc <= 30`: the compile time in seconds, known only afterwards. The designed rule counts changed files (`git diff`, limit 15) and looks for a build-definition change.
- I counted the files for all 94 compile jobs. Pushes use `sha^1..sha`. Pull requests use the merge commit's two parents from each log, merged with `git merge-tree`. I then ran the same per-group formula with the real rule. Script and data: `.concertino/scratch/HEL-2312/rule.mjs`, `counts.tsv`; run `node rule.mjs counts.tsv`.

| | design.md | the designed rule |
|---|---|---|
| mean saving, pull requests | 7.8 min | 6.7 min |
| mean saving, main | 8.1 min | 7.2 min |
| pull request runs that restore nothing | 19 of 62 | 26 of 62 |
| pushes that restore nothing | 8 of 32 (wall.txt) | 11 of 32 |
| worst run that does restore | not stated | saves 8.3 min (PR), 6.0 min (main) |

- Sensitivity of the mean (PR / main): compile 1.5x slower in a group 6.0 / 6.2; 2x slower 5.2 / 5.2; restore 6 s slower 5.7 / 6.1; ready time 70 s instead of 60 s plus 3 s of restore 4.9 / 5.1. The margin is real but not large.

**The 15-file rule** holds outside the 32 pushes.
- In the 62 pull request runs, every run with 15 or fewer files compiled in 29 s or less, and none at or below the limit compiled more than 42 main sources.
- There is no data between 16 and 19 files, and 15 is on the safe side of that gap.
- It costs some possible savings (43 files compiled in 26 to 45 s). That is a fair trade.

**The entry will match in a browser group.**
- The images differ: `backend-compile` runs on ubuntu-26.04, the groups on ubuntu-24.04 (46 and 281 logs). The JDK is the same (21.0.13-2, same path), as is the checkout path.
- `sbt-a8acd893...` is written only by `backend-compile` on main and is restored in the groups. So the cache version (path list and zstd) matches across the two images.
- Not proven before CI: that sbt accepts compile output made on the other image. The design says so.

**Restore time in a group.** I compared the 1 GB dependency cache restore in groups and compile job: median 8.4 s against 8.6 s, mean ratio 1.01 over 15 runs. Using the compile job's restore time is fair.

**The 60 s "nothing to compile" figure** is an upper bound. In one of the three groups the backend was already healthy when the wait began.

**The recorded proof instead of a permanent sbt test satisfies "a test proves it".** Cases (a) to (d) are a real run against the real build, and the owner's test rule asks for exactly this. The wiring, which can regress, gets the permanent self-test.

**sbt's own checks.** sbt 2.0.9 `DiskActionCacheStore` verifies a stored blob's digest before it links it. But for an already unpacked class directory (`afterFileUpToDate`) it only checks that the directory exists. This matters for change request 1.

### Stated selection criterion
"The ticket allows building only if": "The saving is at least 5 runner minutes per run and the whole run is not longer." (ticket.md). For the rule: "Restore only when the change is small. Zinc's incremental compile of a wide change runs in two rounds and costs as much as a full compile, so the restore time is lost." (design.md D2)

### Verdict: REFUTE

The idea, the saving and the safety argument for old code are sound. Three narrow corrections to the plan are needed.

### Change Requests

1. **D4 cannot see an incomplete unpack.**
   - The cache action swallows a failed or aborted `tar`. `restoreCache` catches the error, warns and returns undefined; `restoreImpl` then prints "Cache not found" and the step succeeds with no `cache-matched-key` (toolkit `cache.ts` lines 427 to 460). Files already unpacked stay on disk.
   - D4 looks only for missing links. It misses a last blob that was cut short. It also misses a class directory that was only partly unpacked while its links resolve into the store that setup-sbt's own disk cache already put in `~/.cache/sbt/v2`. sbt does not re-check a class directory that exists.
   - "target/out without the store" can almost never be seen either, because setup-sbt fills that store first.
   - Required: pass the restore step's `cache-matched-key` (and its outcome) to `check`. If the key is empty and `backend/target/out` exists, that is an incomplete restore: delete, warn, compile everything. "Nothing arrived" is only an empty key and no `target/out`. Keep the missing-link check for the case where a key is reported.
   - Update D4, task 2.1 and the spec scenario. Add a self-test case with an empty key, a partial `target/out` and no dangling link, and make removing this check one of the deliberate faults in 3.1.

2. **The figures must describe the rule that will be built.**
   - Replace the seconds guard in the evidence with the file-count and build-definition rule, regenerate `evidence/wall.txt`, and correct D2 ("7.8", "8.1", "19 of 62") and the proposal's average.
   - Give the sensitivity (slower compile, slower restore) next to the mean.
   - Disclose that in the design's own replay run 52368388159 becomes 8 s longer (4 changed files, 28 s compile), although it saves 3.2 runner minutes. The mean is 19 s shorter. Today D2 says only that no run costs more runner minutes.

3. **No pass condition for the first CI run.** The saving is a replay, and cross-image reuse is unproven until CI, but Verification only says "Compare it with the figures here".
   - State what must be true on the pull request's own run before merge: every group restored the entry and compiled 0 main files, and the summed saving against the recorded wait is at least 5 runner minutes, with the whole run not longer than comparable runs.
   - State what happens otherwise: report and stop, as the ticket says.
   - Put it in design.md and in task 4.2.

### Non-blocking notes
- Proof case (b) is stronger if it also changes something that other files inline (for example a `final val` constant) and shows that a dependent file was recompiled. Record the old behaviour in the restored class first, as the control.
- The count line must not print 0 when it could not read the log. Print "unknown" when the log lacks the expected sbt lines, and strip colour codes as `ci-backend-compiled.sh check-log` does.
- "No new cache entry is written" holds for this change. But setup-sbt's own disk cache is saved by whichever job finishes first on a new key. If `backend-compile` fails, a group could save it with the restored content inside, so it would be larger. This is rare. A sentence in Risks is enough.
- A segment timeout does nothing unless `SEGMENT_DOWNLOAD_TIMEOUT_MINS` is set on that step; the default is 10 minutes. Name the variable in D4.
- If the two runner images ever carry different JDK patch versions for a while, sbt may recompile everything after the restore. That is slow, not unsafe. The count line will show it.
