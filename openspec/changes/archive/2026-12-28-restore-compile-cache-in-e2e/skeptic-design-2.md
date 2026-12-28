## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 6240aa146ab286a43be3b70954845f6253cf0d4c (the plan files are untracked). `prior-reports.sh`: READY count=1, read in full.

### What I verified (with evidence)

- **The figures reproduce.** `node wall.mjs` and `node rule.mjs counts.tsv` print output identical to `wall.txt` and `sensitivity.txt`. All four evidence files equal the scratch copies. Every number in the D2 table and the proposal matches them.
- **The evidence now uses the designed rule.** `wall.mjs` takes `allowed` from `counts.tsv` (`files <= 15 && build definition changes === 0`). The seconds guard is gone.
- **The counts are right.** I recounted all 60 pushes in `push-shas.tsv` with D2's `git diff --no-renames --name-only sha^1 sha`: 60 of 60 agree with `counts.tsv`, both for the file count and for whether a build definition changed.
- **The wiring in the plan fits the code.** `e2e-setup` already has the step id `backend-key` with the `compile` output. The three-line path list and prefix are at ci.yml 425 to 430. Jobs that use the action without `caches-only` are `e2e`, `e2e-prod-build` and `e2e-slow`, which are the three that task 2.3 names; `main-caches` passes `caches-only`.
- **The size claim holds.** The live cache listing shows two entries of this family on `main`, 429.7 MB and 428.3 MB (409 MiB).
- **The 60 s ready time** is supported by run 52244467527: 59.5, 45 and 56 s from backend start to healthy.
- **Precedent for the link check.** `ci-backend-compiled.sh unpack` already fails on any dangling link in the same tree, so "no dangling link" is a sound definition of a whole entry.
- `openspec validate --strict`: valid. No placeholder, no contradiction between proposal, design, tasks and spec, no work outside the ticket. Both "Done when" points have a task and an acceptance signal.

### Stated selection criterion
"The saving is at least 5 runner minutes per run and the whole run is not longer. Otherwise report the figures and stop." (ticket.md). For the rule: "Restore only when the change is small. Zinc's incremental compile of a wide change runs in two rounds and costs as much as a full compile, so the restore time is lost." (design.md D2)

### Prior change requests
- skeptic-design-1.md #1, "D4 cannot see an incomplete unpack.", by argument:
  - "pass the restore step's `cache-matched-key` (and its outcome) to `check`. If the key is empty and `backend/target/out` exists, that is an incomplete restore: delete, warn, compile everything." — RESOLVED (D4, second bullet and the closing paragraph; task 2.1)
  - "\"Nothing arrived\" is only an empty key and no `target/out`." — RESOLVED (D4, first bullet)
  - "Keep the missing-link check for the case where a key is reported." — RESOLVED (D4, third bullet)
  - "Update D4, task 2.1 and the spec scenario." — RESOLVED (spec scenario "incomplete cache": "reported no matched entry although files arrived")
  - "Add a self-test case with an empty key, a partial `target/out` and no dangling link, and make removing this check one of the deliberate faults in 3.1." — RESOLVED (Verification and task 3.1 name the fault; it can only turn the self-test red if that case exists)
- skeptic-design-1.md #2, "The figures must describe the rule that will be built.", by argument:
  - "Replace the seconds guard in the evidence with the file-count and build-definition rule, regenerate `evidence/wall.txt`, and correct D2 (\"7.8\", \"8.1\", \"19 of 62\") and the proposal's average." — RESOLVED (6.7, 7.2, 26 of 62; reproduced)
  - "Give the sensitivity (slower compile, slower restore) next to the mean." — RESOLVED (D2 table, evidence/sensitivity.txt)
  - "Disclose that in the design's own replay run 52368388159 becomes 8 s longer" — RESOLVED (D2, below the table)
- skeptic-design-1.md #3, "No pass condition for the first CI run.", by argument:
  - "State what must be true on the pull request's own run before merge" — RESOLVED (Verification, "Pass condition")
  - "State what happens otherwise: report and stop, as the ticket says." — RESOLVED (same bullet: "do not merge, report the figures and stop")
  - "Put it in design.md and in task 4.2." — RESOLVED (both)

### Criterion drift
Unchanged. The ticket's 5 minutes and "not longer", and D2's reason for the limit, read as they did in round 1. Only the figures under them changed.

### Verdict: CONFIRM

### Non-blocking notes
- **The build-definition rule is wider than it needs to be.** "A tracked file directly under `backend/project`" includes `test-suite-weights.tsv`, `test-suite-setup.tsv` and the Python helpers. These do not affect the compile, and `ci-backend-cache-key.sh` leaves them out of the key. Pushes 51866728757 and 51117575407 changed no main source and only `test-suite-weights.tsv` and `extract-fresh-junit.py`, yet would skip the restore. Using the key script's own set (`*.scala`, `*.sbt`, `build.properties`) is more consistent and saves slightly more. It cannot make a group run old code.
- **"No run costs more runner minutes" holds at factor 1 only.** At 2x one push loses 2.0 minutes (sensitivity.txt). Say so in that sentence.
- **"0 files compiled" can miss for a harmless reason.** The entry restored is the newest on `main`, which may not match the pull request's base if `main` moved or its compile job had not finished. Record the restored key beside the count, and compare it with the base before calling the run a failure. Do not loosen the condition in advance.
- **Reading the count.** With nothing to compile, sbt prints no "compiling" line. The script must tell 0 from `unknown` by another line it can rely on, such as `running (fork)`. Cover both cases in task 2.4.
