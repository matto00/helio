## Skeptic Report — final gate (round 5, skeptic-final-6.md)

Reviewed commit: c13b3405f4aa5e40bbf82662bc91796c3460c8a5, against main 74798d572 (fetched now; still the head of `origin/main`, and V178 is still free there).
Scope: what changed since a75285889, the commit `skeptic-final-5.md` confirmed.
Evidence (E): `/home/matt/Development/helio/.concertino/runs/HEL-2276/evidence/.concertino/scratch/HEL-2276/skeptic6/`

### What I verified (with evidence)

**1. Squash, archive and notes**
- `git diff a75285889 35e4c8998 -- . ':!openspec'` is empty. c13b3405f touches only the browser test and `e2e/support/runRecords.ts`.
- The gap's new wording matches the code: `reconcile` in `pipelineRunRecord.ts` ignores a latest run that is not finished, and treats a failed or dry one as the news. The figures (0 of 30, 0 of 60, 0.4 s) are those of final review 5. The living spec carries the same sentence.
- `changed-files.md` names every file outside `openspec/` that differs from main, and its last list names none that doesn't.

**2. The cause**
- The CI log shows the error in the second round of runs (`runAll`, line 180), right after the write through the API: "Pipeline-run rate limit exceeded".
- I ran the twenty-pipeline test in a throwaway worktree, with a 6.5 s pause after the first run of the second round, to stand for a slow machine:

| Probe | Write | Result |
| --- | --- | --- |
| D | through the API, as before | the same error as CI, red |
| C | straight into the database, as now | 20 of 20 cards show "North", 28 requests, none refused, green |

So the cause is proven, and the new write removes it. It is a fault of the test, not of the product.

**3. The test still shows what it promises**

| Probe | Deliberate fault | Result |
| --- | --- | --- |
| A | pipeline 13 is not run in the second round | card 13 keeps "East", the other 19 show "North"; red |
| B | the page's joint reads fail after the write | no card shows "North"; red |

The row in the database alone therefore never reaches a card. It takes that pipeline's own run and the page's read after it.

**4. The helper is safe**
- It is tied to the user the backend registered, changes one row of that user's own source, and throws unless exactly one row was written.
- It uses the same `psql` path as `clearRunRateWindow`, which worked in the failed CI run. CI itself has not run it yet; the push will show that.

**5. Gate records on this commit, read:** lint, format, e2e types, test rules and the three `hel2269` tests, all exit 0. No suite repeated.

**6. The other CI failures, read in the logs:** one test each in `OAuthTokenClientSpec`, `S3ObjectSourceConfigEditSpec` and `GcsObjectSourceConfigEditSpec`. No file of theirs is in this change. All other jobs passed.

### Verdict: CONFIRM

### Non-blocking notes
- PR #1630 still points at 35e4c8998. c13b3405f has to be pushed and CI has to be green before the merge.
- `writeSourceRow` puts `value` into the SQL unescaped. The only caller passes a fixed word; escape it when somebody needs other text.
- `measurements.md` says the owner accepted the gap as "a failed or dry run follows". According to my brief they have now accepted the wider wording; the line can be brought up to date with HEL-2333.
- My first two probe runs timed out because `start-servers.sh` starts a backend without the hook that resets the request limit. I restarted it with `lane-start`; the four results above are from that backend.
- Servers stopped, throwaway worktree removed, test users deleted by the runner.
