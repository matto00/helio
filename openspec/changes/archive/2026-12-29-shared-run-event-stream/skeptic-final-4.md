## Skeptic Report — final gate (round 3, skeptic-final-4.md)

Reviewed commit: aec801423e3f34b08ee81b549aa01fa784a42ccc, against base 74798d572 (resolved live; still the head of `origin/main`).
Evidence folder (E): `/home/matt/Development/helio/.concertino/runs/HEL-2276/evidence/.concertino/scratch/HEL-2276/skeptic4/`

Without a proxy in the way the change works, and the fix for held-back streams starts the fallback as described. But that fallback loses a run: one that
ends in the first 80 seconds or so after the dashboard is opened never reaches the cards, and nothing says so. The fix is two lines of code in one file.

### What I verified (with evidence)

**Earlier final reports**
- *Final 1, request 1; final 2, requests 1 and 2:* met. The specs are in the diff, and only tests, `runEventStream.ts` and `openspec/` changed since 8292767bb.
- *Final 3, request 1* (held-back stream): built as proposed, and the fallback starts. Its aim, that the dashboard does not stay old without a word, is not fully met: see the change request.

**`runEventStream.ts` read in full:** timers are cleared on every path, a replaced or signed-out connection does nothing more, the old stream stays until the next one speaks, and a 429 during the fallback keeps the fallback on.

**In the app** (servers of this commit, lane database, a loopback proxy that holds back only the run stream; `E/hold.out`, `E/hold-20.out`)

| Stream | Pipelines | Run 10 s after opening | Run at 100 s | Run at 200 s |
| --- | --- | --- | --- | --- |
| not held (runs at 10 and 20 s) | 20 | 0.2 s | 0.2 s (at 20 s) | - |
| body held until complete | 1 | **not shown** before the next run | 15.2 s | 5.4 s |
| only full 4 KB blocks passed on | 5 | **not shown** before the next run | 14.6 s | 4.7 s |
| only full 4 KB blocks passed on | 20 | **not shown** before the next run | 12.9 s | 3.0 s |

**Gate records:** on 947a9058c lint, typecheck, format, test rules, the affected page tests (158 passed) and `e2e/hel2269` (3 passed) exit 0; the full backend log has 16,954 passed and the one known failure. After 947a9058c only two documents changed. No full suite repeated.

### Verdict: REFUTE

### Change Requests
1. **Must be fixed before the merge: a run that ends before the fallback's first read is lost for good.** (`frontend/src/features/panels/services/pipelineRunRecord.ts`, `reconcile`, last line)

   One run, 10 s after the dashboard was opened, no further run, stream body held back (`E/early.out`, `E/shots/early-*.png`):

   | Page | New row on screen |
   | --- | --- |
   | main (74798d572) | after 0.1 s |
   | this change | **never** (watched for 180 s; four reads of `runs/latest` in that time) |
   | this change with the patch below | after 75 s, at the fallback's first read |

   *Cause:* on the first sight of a pipeline `reconcile` adopts the latest run silently, "the cards' own first fetch covers it". That held while this read came right after opening. Now three failed streams come
   first, so it runs about 80 s after the cards read their rows. The run is noted as known and never told, not even when a stream works again. The stream's own snapshot has a rule for this (`ageMs` against
   `watchedSince`); the fallback has none.

   *Why it blocks:* it is the fault of round 2 again, for a shorter window: old rows, no words, until another run or a reload. A pipeline that runs once a day or by hand gets no other run soon. The owner was told that cards
   start updating again after about 80 seconds. It breaks `panel-run-refresh`: "A run that finished meanwhile SHALL be announced". From the code, three quick failures while a dashboard opens (a short server outage) do the same.
   `measurements.md` missed it because its single change came 100 s after opening, when the first read was already done.

   *Fix, tried and proven* (`E/early.patch`): when that first look comes more than `FIRST_SIGHT_MARGIN_MS` (3 s) after the page began to watch the pipeline, the run counts as news.
   Cost: at most one extra refresh per pipeline when a fallback begins. With an old server the same applies to the pipelines read later than 3 s, during a rollout only.
   *Test:* `E/pipelineRunFanout.early.test.ts.txt` (1 test, may go into `pipelineRunFanout.held.test.ts`): fails on this commit (`E/early-red.txt`). With the patch it passes, as do all 275 tests of the 40 affected files
   (`E/early-green.txt`); eslint, prettier and tsc are clean.
   Add half a sentence to D8 ("Old server or no stream"), a row to `test-map.md`, and correct "Held-back streams" in `measurements.md`. To run again: the affected page tests, lint, typecheck, format. No full suite, no browser batch.

### Non-blocking notes
- **A scanner that lets single bytes through while it holds the answer** (one byte every 10 s) counts as a working stream. A run at 200 s was shown after 74.5 s, when the server ended the stream at 270 s; the worst case is
  about 4.5 minutes, without words (`E/hold.out`, "trickle"). It heals itself, so it can wait. If it is ever reported: accept a stream at its complete `latest-runs` frame instead of its first byte.
- From the code, not measured: a proxy that passes on only full blocks, with a snapshot larger than one block (well over 20 pipelines at 4 KB), would deliver the first part each time and count as accepted, so the fallback would
  not start. Rare; the same change would cover it.
- Not done by me: load figures, story groups, deploy skew, the look of "Updates delayed". Earlier rounds cover them and no file they rest on has changed.
- Two cases of my first probe stopped on the request limit while seeding; `hold-20.out` is the valid repeat.
- Servers are stopped, the three throwaway worktrees removed. My test accounts are in the lane database (`E/users.txt`), which is dropped at delivery.
