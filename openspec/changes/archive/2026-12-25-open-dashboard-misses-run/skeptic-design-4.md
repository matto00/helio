## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at d398d6561446ca3c7d00fd19c2314d32dede6811 (artifacts uncommitted). Everything below comes from reading code and tracing the
planned rules against it. I ran no jest probe and started no server. `openspec validate --strict` passes.

### What I verified (with evidence)

- **G1-G5 match the code**: `pipelineRunFanout.ts` (`connect`, `reconcile`), `useRefreshQueue.ts` (`refresh`),
  `PipelineRunRegistry.scala` (`subscribe`, `broadcastLocal`), `RunSucceededWritesChain.scala` (`materializedWrites` and `updateRun`
  are both started eagerly).
- **D0 and D5** hold: `gatedWrites` already waits for the fold and then for `updateRun`; the registry change is atomic per key.
- **D1's new discard rule** is complete. An answer from an older connect, or one that crosses a terminal event of the entry, is
  dropped, and a newer read follows. An answer that arrives during the backoff still belongs to the newest connect, so it is used.
- **Held-run definition (D3)**: an invalidated window from an earlier visit is not judged, so the insight and two-dashboard orders
  from round 3 no longer fire. Rows that were requested before a run and settle after it are still judged ("in flight during this mount").
- **`announce` (D3)**: the announced set applies to every path. No path announces the SAME run twice through the fan-out.
- **Requests**: one `runs/latest` and one `run-events` per connect. A first page load with no run sends nothing extra.
- **No endless loop** inside one mount.
- **Size**: the parts are each tied to a gap. Change request 1 can replace a rule instead of adding one.

### Stated selection criterion
"close G1-G5; keep every HEL-1094/1174/1207/1392 rule; no extra request in the normal case."

### Prior change requests
- skeptic-design-1.md #1: "**`lastSucceededRunId` can name a run whose rows are not written yet, so the original bug remains.**" —
  RESOLVED (D0, probe 1.5, mutation "old write order").
- skeptic-design-1.md #2: "**Overlapping runs: `completed_at` order is not write order, and "last announced id" does not give "at most
  once".**"
  - Write order: RESOLVED (stated as "Accepted limit", which the request allowed).
  - Announced ids: RESOLVED (D3 keeps the set and checks it inside `announce`).
- skeptic-design-1.md #3: "**A card that subscribes after its rows settled, and after the run was handled, is never checked.**" —
  RESOLVED (D4 also checks when the pipeline id becomes known; spec scenario, test and mutation exist).
- skeptic-design-1.md #4: "**D3 contradicts the spec on cards that are already current.**" — RESOLVED for the order raised (one card
  behind, one current): `announce` skips equal cards.
- skeptic-design-1.md #5: "**"Absent" has two meanings.**" — RESOLVED (explicit `null` in D2, the spec, tasks 2.2/2.3).
- skeptic-design-2.md #1: "**D4's refresh is dropped in the exact case it exists for (G3), so the card still stays out of date.**" —
  RESOLVED (D4 requires `queueRefresh`; probe 1.3 uses the real `usePanelData`).
- skeptic-design-2.md #2: "**A reconnect still re-reads and announces to current cards, and D1 makes that more common.**"
  - `reconcile` skips equal cards: RESOLVED (D3, inside `announce`).
  - The order it gave ("the page knows R1, the user leaves the dashboard, R2 finishes, the user returns. The card reads R2's rows. Then
    `runs/latest` answers R2") must not re-read or announce: UNRESOLVED. The card's own check (D4) now does both. See change request 1.
    Rounds 2 and 3 did not trace D4 through this order; I am correcting round 3's RESOLVED.
- skeptic-design-2.md #3: "**One run can be announced twice: by the comparison, then by its live event.**" — RESOLVED (set checked
  inside `announce`; test and mutation).
- skeptic-design-3.md #1: "**D4's check on mount judges an old rows window, so it announces an update on a plain return to a
  dashboard.**"
  - Insight card on every return: RESOLVED (its window is invalidated by the run, so its held run is `undefined`).
  - The same Output on dashboards X and Y: RESOLVED (same rule; test 4.2 and mutation "an invalidated old window judged").
- skeptic-design-3.md #2: "**The new concurrency of `reconcile` needs two guards that D1 and D3 do not state.**"
  - (a) late answer: RESOLVED (D1's discard rule names the newest connect and the ENTRY; test and mutation).
  - (b) announced set on the reconnect path: RESOLVED (inside `announce`; test 4.2 uses the B-then-A order).

### Criterion drift
Unchanged from rounds 2 and 3.

### Verdict: REFUTE

### Change Requests

1. **D4 treats "different" as "behind", but the last known run can be OLDER than the card's rows. A normal return to a dashboard then
   re-reads current rows and can announce an old run.** D3 keeps the last succeeded run per pipeline for the life of the page. D4
   compares as soon as the rows settle, and a new mount has no previous check, so any known run "counts as changed".
   - *Return visit*: the page knows R1. The user leaves for longer than the 30-second grace period and R2 finishes. The user returns,
     and the card reads R2's rows. `runs/latest` is a second round trip after the stream opens (D1), so the rows normally settle first.
     The check compares R2 with R1. They differ. If R1 was only adopted silently, R1 is announced now, to every card of the pipeline,
     with `invalidatePipeline`. If R1 was announced earlier, the card re-reads. Either way the spec scenario "Returning to a dashboard
     after a run" fails, and so does the criterion "no extra notification when the cards' data is already current".
     D3 handles this visit correctly in `reconcile`, but D4 fires before it. Risks lists only the "double race", not this common order.
   - *Poll or manual refresh just before the event*: on a plain load the rows settle before `runs/latest` answers, so the card makes no
     check and has no "previous check". A later poll that reads R2 between R2's record and its event is then compared with R1 and fires.
     D4 says this causes no second read. That is true only when an earlier check happened.
   - *Retention*: rows that say `null`, with S still remembered from earlier, make each new mount check again.

   Required: the card's check may fire only when the known run can be newer than the rows. One rule covers all three: compare only if
   the last succeeded run was learned AFTER the window's page-0 request started. With D0, a request started after R1 was learned
   returns R1 or something newer, so it is never behind R1. The needed cases stay covered: a run during loading, late metadata, a
   request still pending across a remount, and a reused window behind a run adopted silently on another dashboard. This can replace
   "changed since this card's previous check", if a repeat after a failed or repeated effect run is still prevented. Another rule is
   fine if it passes these orders. Do not simply forget the last run when the entry closes without checking the pending-across-remount case.

   Tests: in 4.2, the return visit must have R1 known before the user leaves, more than 30 seconds away, and the rows settling before
   `runs/latest` answers. Do it for R1 adopted silently and for R1 announced. Add the poll order on a page that has made no check yet.
   Add a mutation that removes the new rule.

2. **D4 does not say whether the "already announced" branch speaks, and one reading announces a run twice in G3 itself.** Order: the
   first rows are loading, R1's live event arrives, and the card's listener runs. `handleFanoutRefresh` (`PanelCardBody.tsx:196`) calls
   `refresh`, which does nothing, and raises `refreshAnnouncement`, which speaks "... updated (refresh 1)". The rows settle with R0, and
   the check finds R1 "already announced: only this card refreshes". That callback is the only refresh `usePanelRunRefresh` receives
   today. If the check goes through it, the card speaks "(refresh 2)" for the same run. D4's "this card's listener uses the queued refresh
   too" points towards that reading. The criterion says "none twice for one run". State that this branch calls `queueRefresh` alone, with
   no spoken update (or that a card speaks at most once per run). Assert the spoken text in the G3 test, not only the second rows request.

### Non-blocking notes
- `announce` must read every card's held run BEFORE it calls `invalidatePipeline`. A reused window's held run depends on its
  generation being current, so after the call it reads `undefined` and an equal card is told anyway. The live path invalidates first today.
- The held-run callback should read the store, not a value captured at render. `usePanelSortFilter` can dispatch in the same commit,
  before the check's effect.
- D3 says a window from an earlier visit is judged only if "the mount reuses it", but it tests only the generation. A window past the
  grace period, or under another query, is current by generation and still re-read. The rule in change request 1 does not cover a
  silent adoption on another dashboard in that case: the result is one redundant read and a spoken update, and it is rare. Mention it
  under Risks or test `isReusable`.
