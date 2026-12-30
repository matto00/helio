## Skeptic Report — final gate (round 4, skeptic-final-5.md)

Reviewed commit: a75285889665ae7110ee6f83cd785368b6e3beca, against base 74798d572 (resolved live; still the head of `origin/main`, V178 free there).
Evidence folder (E): `/home/matt/Development/helio/.concertino/runs/HEL-2276/evidence/.concertino/scratch/HEL-2276/skeptic5/`

The change can merge. One thing must reach the owner and HEL-2333: **the accepted gap is wider than it was described.** A run that is still RUNNING hides a finished success just as a failed or dry run does.
For a pipeline that is busy for most of its interval, the cards can stay old although every run succeeds. Details below.

### What I verified (with evidence)

**The four earlier final reports: every request is met**

| Report | Request | Now |
| --- | --- | --- |
| 1 | a test for a run that ends while the stream opens | `DashboardRunEventsOrderSpec` |
| 2 (1) | the large-read price and the remembered check on steps | `NodeSnapshotStepVersionsSpec` |
| 2 (2) | a failed opening gives its place back; heartbeat | `DashboardRunEventsOpeningSpec` |
| 3 | a held-back stream must not freeze the page | limits on the opening and the first message; `pipelineRunFanout.held.test.ts` |
| 4 | a run that ends before the fallback's first read | `late` in `reconcile`; its test, and my cell: shown after 75.5 s |

**The two files changed since report 4, read in full.** A stream is accepted only at a whole `latest-runs`; bytes before it do not restart the limit; every wait has a timer; a replaced or signed-out connection does nothing more. Both changes are right.

**The rest, read again cold:** the backend part, V178, and the page's stream, gate, batch, opening and metadata code. Access is asked per pipeline at opening, before an event when the last check is over 5 s old, and every 12 s.
Joint reads go through the real single routes. Places, subscribers and timers are given back on the paths I followed. I found nothing new here.

**Measured on this commit** (`matrix.mjs`, 1 pipeline; `E/cells.txt`)

| Cell | Table in `measurements.md` | Mine |
| --- | --- | --- |
| nothing held, run at 40 s | 0.5 s | 0.5 s |
| body held, run at 5 s | 75.5 s | 75.5 s |
| one byte every 10 s, run at 40 s | 41 s | 40.5 s |

The slower case is therefore as described to the owner, not worse.

**Tests and gate records:** I ran the held-stream file again: 13 of 13 pass (21 with my 8 probe cases). Read on 8e30de34f: lint, typecheck, test rules, 162 page tests, 3 browser tests, all exit 0; after it only `openspec/` changed.
Full backend log on e0ff54f62: 16,954 passed, 1 failed, `WideRowRunSameHashSpec`'s "control", as reported. After the merge, 135 affected backend tests passed. No full suite repeated.

**Look:** the dashboard in the app, and round 0's four pictures of "Updates delayed" (no UI file changed since). The words sit in the line's own type and colour and move nothing.
My own light pictures were made by switching the theme attribute by hand, which leaves the panel title in the dark theme's colour. That comes from my shortcut; I don't use those pictures as evidence.

### Finding: a run in progress hides a finished one too (note, not a blocker)

*What happens:* `runs/latest` names the most recently STARTED run, whatever its state, and `reconcile` ignores one that is queued or running. If the next run has started by the time the page looks, the success before it is not seen.

*Measured in the app* (`E/cells.txt`): a succeeded run 5 s after opening, then a row for a run in progress (put in by SQL).

| Stream | New row on the card |
| --- | --- |
| nothing held | 0.4 s |
| body held | **never** (watched 200 s, 5 looks) |

*With the page's code and a simulated clock, 30 minutes, every run successful* (`E/mask.txt`, one phase each):

| Runs every | Busy for | Refreshes / successful runs |
| --- | --- | --- |
| 60 s | 10 s or 35 s | 29 / 30 |
| 60 s | 50 s | **0 / 30** |
| 30 s | 5 s | 58 / 60 |
| 30 s | 20 s | **0 / 60** |
| 300 s | 200 s | 6 / 6 |

*Why this is worse than what the owner accepted:* they were told that a FAILED or DRY run has to follow, and that the cards recover at the next successful run. Here no run fails, and the next successful run can be hidden the same way.
The page looks every 30 s, so a pipeline that runs every 30 or 60 s is met at the same point of its cycle each time. In reality the clocks drift a little, so it can recover after some time; I did not measure how long.
Evaluation 9 mentions a "milder form" that is told at a later look. For such schedules that is too mild.
From the code, the same holds for two overlapping runs of which the one started first ends last. Main should not have this fault behind most of these proxies, because its stream ends with every run; I did not measure it.

*Why it does not block the merge:*
- It is the same cause, the same users (only behind a proxy that holds the stream back) and the same repair as the gap that goes to HEL-2333: the fallback needs a server answer that names the newest SUCCEEDED run.
- No release goes out before HEL-2333, so no user of a release meets it.
- With a working stream it does not exist, and one whole first message heals it.

*What is needed, without code here:*
1. Tell the owner, and add this case to HEL-2333. Its test must include a run in progress and overlapping runs. **The small repair in evaluation 9 (`option.patch`) does not cover them**: it acts only on failed and dry runs.
2. HEL-2258 brings schedules of seconds, where a pipeline is more often busy when the page looks. So HEL-2333 belongs before that release too.
3. Correct one line in `specs/panel-run-refresh/spec.md` and the "Known gap" in `measurements.md`: "a failed, dry or still running run". This can go in with this report or with HEL-2333.

### Verdict: CONFIRM

### Non-blocking notes
- `ReadBudget` keeps one small entry per account until the instance restarts, and a joint read that fails on the network is not tried again before the next run. Both are known from earlier rounds and harmless today.
- Before the merge, check once more that V178 is still free on `origin/main`.
- Not done by me: load figures, 10 pipelines every 5 s, story groups, deploy skew, main's cells. Rounds 0 and 1 and `measurements.md` cover them, and no file they rest on has changed.
- Servers are stopped and the throwaway worktree is removed. My 5 test accounts and 2 invented run rows are in the lane database, which is dropped at delivery.
