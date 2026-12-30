## Skeptic Report — final gate (round 2, skeptic-final-3.md)

Reviewed commit: 9a19284f10679b36461ddc11e75b2f54419a447f, against base 74798d572 (resolved live; still the head of `origin/main`, V178 free there).
Evidence folder (E): `/home/matt/Development/helio/.concertino/runs/HEL-2276/evidence/.concertino/scratch/HEL-2276/skeptic3/`

The two earlier requests are met, and none of the 21 breaks left without a test matters. I found one fault in the product, small to fix: when something between
the browser and the server holds the run stream back, the dashboard stops updating for good and says nothing. The old page kept updating there.

### What I verified (with evidence)

**Earlier final reports**
- *skeptic-final-1, request 1* (test for a run that ends while the stream opens): met. `DashboardRunEventsOrderSpec` is in the diff, named in `design.md` item 5.
- *skeptic-final-2, request 1* (large-read price and remembered check for Outputs on a step): met. `NodeSnapshotStepVersionsSpec`, named in item 4.
- *skeptic-final-2, request 2* (failed opening gives its place back; heartbeat): met. `DashboardRunEventsOpeningSpec`.

**The 21 breaks left without a test:** read one by one against the code. Agreed for all: each costs at most a needless read, or needs a state that cannot occur.
One reason is not quite right. A4 says no path gives a place back twice. `RunSharingHttp.releasedWhenDone` can: once when its 10 s timer expires, again if the empty answer is
then read after all. The guard in `AccountSlots` makes that harmless today. Not needed for the merge.

**Code, read in full:** the backend part, V178, all new page modules, and the changes to existing files. The version is raised in the rows' transaction after the pipeline lock, so two
writers queue and a delete cannot deadlock with them. `Retry-After` is exposed to the page's origin. The access predicate equals `findByIdShared`.

**On the running app (servers of this commit, lane database)**
- A viewer's own sort survives a run: the joint read carried `sort: viewers:asc`, the new row came 0.17 s after the run, in its sorted place (`E/shots/sorted.png`).
- Leaving for Pipelines, a run meanwhile, and back: new row after 0.26 s. Leaving while the refresh is under way and back at once: 0.04 s.
- All connections cut for 12 s with a run meanwhile: the row came 2.7 s after the network was back, without a reload.
- A share removed while the stream is open: no event of that pipeline, the other one's event arrives; after sign-out the stream ended in 4.0 s. Unknown id: absent.
- After the removal, joint reads of that pipeline's rows, metadata and history still answered 200. That is not a leak of this change: the single requests answer the same to a complete stranger here, because the
  local database role is a superuser and skips row-level security (`MISTAKES.md`). `SharedRunApiSpec` checks access on real roles.
- "Updates delayed": looked at again in round 0's screenshots (light 1280, dark 390). It fits the line. No product file changed since.

**Gate records:** read in `gate-run.sh list`: on 342eae899 lint, typecheck, format, test rules, Scala quality and the two new test files exit 0. Since 8292767bb only tests and `openspec/` changed (`git diff --stat`). No full suite repeated.

### Verdict: REFUTE

### Change Requests
1. **Must be fixed before the merge: a run stream that is held back freezes the dashboard without a word.** (`frontend/src/features/panels/services/runEventStream.ts`)

   Some company proxies and virus scanners pass an answer on only when they have all of it. The ticket names people behind a proxy as those affected. I put such a proxy in front of the page, holding back only the
   run streams (`E/buf.mjs`, `E/buf.out`; three runs of one pipeline, waiting 25, 60 and 60 s for the card):

   | Page | Nothing held | Headers pass, body held | Whole answer held |
   | --- | --- | --- | --- |
   | main (74798d572) | - | 0.2 s, 2.4 s, 0.1 s | 0.2 s, not within 60 s, 0.1 s |
   | this change | 0.2 s, 1.8 s, 1.9 s | **never, never, never** | **never, never, never** |

   The old page worked because its stream ended with every run, which released the answer. The new stream stays open, so nothing comes through. "Updates delayed" does not appear, and `runs/latest` is never read.
   There are two causes:
   - `open()` resets `attempt` and `failing` when the HEADERS arrive. A stream that never says anything is dropped after 40 s, counts as a first failure each time, and the fallback never starts (4 streams in a row, 0 reads).
     That breaks `specs/panel-run-refresh/spec.md`: "is silent for longer than its keep-alive allows ... after 3 failures in a row, the page SHALL also check the pipelines' latest runs".
   - The silence timer starts only after the headers. A stream request that is never answered is waited on without end (1 request in over 140 s). This also happens when a single opening gets lost while the network is otherwise
     fine, and the page opens one every 4 minutes.

   This is not the settled "dead connection" case: the connection and all other requests work, and the page does not recover, it stays frozen until a reload.

   *Fix, tried and proven:* count a stream as accepted from its first byte (the server sends `:` at once), and give the opening its own time limit (25 s, above the server's 20 s). `E/first-byte.patch`, about 20 lines in this one file. With it, in the
   same proxy, the fallback starts after about 80 s and cards update from then on (12 s after the third run); with nothing held, the times are unchanged (`E/buf-fix.out`).
   *Tests:* `E/pipelineRunFanout.held.test.ts.txt`, 2 tests: both fail on this commit (`E/held-red.txt`), both pass with the patch.
   One existing test needs a shorter wait: `pipelineRunFanout.fallback.test.ts`, "falls back only after 3 failures", waits 120 s without a heartbeat, in which the streams it leaves unanswered now rightly count as failures;
   39 s still covers the 30 s period it checks. With that, all 107 fan-out tests pass (`E/held-green.txt`); before it, 493 of 494 tests in the 77 affected files passed. Lint, format and type check of the patch are clean.
   Add one line to D8 and one row to `test-map.md`. To run again: the affected page tests, lint, typecheck, format, and `hel2269-run-while-stream-opens.spec.ts`. No full suite.

### Non-blocking notes
- A joint read that fails on the network or with a 5xx is not tried again: the cards keep their old rows until the next run. Single reads did the same before; now one failure covers all cards of the refresh.
- `e2e/hel1744-insight-panel-author-and-public-viewer.spec.ts` went from 400 to 403 lines.
- In `test-map.md` two tables are broken by an empty line, as the evaluator noted.
- Not done by me: the load figures, 10 pipelines every 5 s, story groups and the deploy-skew cases. Rounds 0 and 1 and `measurements.md` cover them; no product file changed since.
- The first runs of two of my probes were wrong (my proxy sent a wrong `Origin`, which the server refused). They are not used; the figures above are from the corrected ones, with a clean control.
- Servers are stopped and both throwaway worktrees removed. My test accounts are in the lane database (`E/users.txt`), which is dropped at delivery.
