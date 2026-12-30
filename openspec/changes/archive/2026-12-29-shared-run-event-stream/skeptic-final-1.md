## Skeptic Report — final gate (round 0, skeptic-final-1.md)

Reviewed commit: 11c606393b64087d69d4c456b3cfeabbed6e4e65, against base 74798d572 (resolved live; still the head of `origin/main`, V178 free).
Evidence folder (E): `/home/matt/Development/helio/.concertino/runs/HEL-2276/evidence/.concertino/scratch/HEL-2276/skeptic/`

I found no fault in how the product behaves. One rule that the ticket depends on (no run is lost while a stream opens) has no test that notices when it breaks.

### What I verified (with evidence)

**Acceptance criteria, on the running app (backend and dev server of this commit, HTTP/1.1 confirmed through the browser's protocol field)**
- *20 pipelines, every card in a few seconds:* new row in all 20 sources, all 20 run in 1.35 s. All 20 cards showed it 2.46 s after the first run call, with 2 joint requests, 1 stream, no refusal and no console error (`E/shots/twenty.png`).
- *Stream stays open; a reconnect catches up:* I stopped the real backend under an open dashboard and started it again. A run made before the page had reconnected was on screen after 15 s, without a reload; the
  next run took 0.18 s and one request (`E/restart.out`).
- *One request for the panels of a run; own filters and sort kept:* 3 panels, one `run-reads`. Sort and filter: read in code (`panelPageThunk.ts`, the `refresh` path) and byte-for-byte equality in `SharedRunApiSpec`.
- *1, 3 and 10 pipelines under 120 requests a minute:* read from `measurements.md` (91 and 94 for the worst case, opening included); not repeated.
- *Access while open and in joint reads:* `DashboardRunEventsAccessSpec` and `SharedRunApiSpec` on real roles, run by me: a removed grant, sign-out, expiry, a revoked token and a failed check. The re-check covers cookie and
  token in the same order as sign-in. Tokens limited to hooks are stopped before both routes. Prices weigh only accessible pipelines.

**Failures the user sees**
- The REAL limit of 120 (the evaluator had not reached it), in 4 combinations of theme and width: the words came after 3.1 to 4.4 s, old rows stayed, one refused request and none piled up, two more runs meanwhile. The new row came
  and the words went after 43.5 to 49.6 s, as the server's `Retry-After` said.
- 24 reloads: every stream was accepted, so closed pages give their places back. Leaving the dashboard closes the stream. Two tabs both updated in 0.15 s.
- After a sign-out elsewhere, the open tab retries with growing waits (5 requests in 25 s).

**Code and data**
- Backend part of the change, the page's stream, record, gate, batch and cache code, and V178 read in full. The mark reads one row per node (unique indexes on both node kinds). The version is raised after the pipeline-row guard, in the rows' transaction.
- The page's line reader on one 20 MB line: 45 ms of work, no slower in total than a plain JSON answer.
- My spot check: 49 backend tests in 6 specs and 137 page tests in 18 files, all pass.
- Gate logs read: full backend 16,954 passed, 1 failed (`WideRowRunSameHashSpec`'s control, as reported); after the merge 135 backend, 14,500 + 1,448 jest and 76 browser tests passed.

**Look of "Updates delayed"** (`E/shots/delayed-{light,dark}-{1280,390}.png`, looked at)
- It has the line's own mono type, size and muted colour, a dot separator like its neighbours, and moves nothing. It stays visible at 1280, 1100, 1000, 900, 860, 800, 769, 768, 600 and 390 px, also where the refresh time drops out. Role `status`.

### Verdict: REFUTE

### Change Requests
1. **No test notices when a run is lost while a stream opens.** `specs/dashboard-run-event-stream/spec.md` says "A run that finishes between registering and reading SHALL NOT be lost", and D3 rests on that order. In
   `DashboardRunEventsRoutes.open` I moved `registry.subscribeMany` to after `latestFinished`, which loses exactly those runs. All 40 tests of `SharedRunApiSpec`, `DashboardRunEventsAccessSpec`, `PipelineRunRegistrySpec`,
   `SharedRunSeamSpec` and `PipelineRunCrossInstanceSpec` stayed green (`E/order-fault-existing-specs.txt`). The browser tests hold the stream until the run has ended, so by their design they don't meet this window either.
   Such a loss is silent: the card stays old until the next run or the next stream, up to about 4 minutes. HEL-2258 edits this code next.
   Fix: add the test, no product change. A finished one is ready, without a database and with stubs for the two lookups: `E/DashboardRunEventsOrderSpec.scala.txt`. It fails on the fault (`E/order-red.txt`) and passes on this
   commit (`E/order-green.txt`). Take it as it is, or as a case in an existing spec. Also name it in `design.md`, "For HEL-2258", item 5. Only this spec needs to run again; no full suite.

### Non-blocking notes
- "Updates delayed" starts with a capital while the facts beside it ("refreshed ...", "source ...") don't. "View only" does too, so it is not off-pattern.
- `ReadBudget` keeps one small entry per account until the instance restarts. Harmless at today's size.
- Not done by me: the load figures, 1, 3 and 10 pipelines every 5 s, story groups, and an old page against the new server in a browser (the old route is unchanged and its specs are in the passed suite).
- The Edit tool was not available to me; I made the fault with Write, in a throwaway worktree that is removed. Servers and sbt are stopped. My test accounts are listed in
  `.concertino/scratch/HEL-2276/skeptic/users.txt` (lane database, dropped at delivery).
