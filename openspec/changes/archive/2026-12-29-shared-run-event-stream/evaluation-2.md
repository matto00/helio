## Evaluation Report — EVAL_CYCLES=1 (evaluation-2.md)

Reviewed commit: d0011acce5494396e897750f11d2b8df3216a115. Not judged, as ruled: the load question (C4), the one full backend suite, the merge from main.
Raw output: `/home/matt/Development/helio/.concertino/runs/HEL-2276/evidence/.concertino/scratch/HEL-2276/` (`eval2-*.txt`, `eval-shots/`).

### Phase 1: Spec Review — FAIL
Issues:
- "A read refused by the cap never shows the user [...] old data without a hint" is broken in one case: change request 1.
- The three change requests of evaluation-1.md are resolved: a waiting run survives a phone/desktop resize (new value on screen after 1.7 s, the same as
  without a resize), the pipeline page opened just after a run loads with its own single request (0 joined reads, also with 300 ms added
  latency), and the words go when the user leaves. The run ids kept in memory are bounded.

### Phase 2: Code Review — PASS
- Gate records on this commit, read: lint, typecheck, format, test-rules, frontend jest all exit 0. The browser batch I ran once through
  gate-run on this commit: 193 passed, 104 skipped (opt-in specs), 0 failed, no retry needed.
- My backend spot check: 5 specs, 43 tests, 0 failed (no backend file changed since the affected-spec record of 506).
- The new explicit joining: `runReadGet` defaults to the single request. The context is provided by `PanelGrid` only, so the grid, phone stack, story,
  detail modal and fullscreen ask to join; the pipeline page, Home and the Output editor do not, and are never handed a card's joined read still
  in flight. The modal's own rows are read singly; its metadata is normally already held. No defect found there.
- Three deliberate faults in a throwaway worktree (context off; a joined read handed to others; successes and failures sharing one id list): each fails tests.

### Phase 3: UI Review — PASS, except change request 1
Real backend, dev server on 7708, own test users:
- Light and dark, 1280 and 390 px, plain cards and a story group (8 combinations): one stream; one joint read on opening for metadata and one for summary
  and history; one joint read after a run (summary, history, 3 rows); metric, chart and table show the new value after 0.15 to 0.21 s; no
  console error; no sideways overflow. No metadata was read again after the run.
- Live stream, two users: after the grant was removed (5.2 s), a run of that pipeline sent nothing and the user's own pipeline still arrived; its joint read was `404`.
  The stream ended 2.8 s after sign-out.
- Old route on the live server: `queued`, `running`, `node-progress`, `succeeded`, then the stream ends, as before.
- "Updates delayed" (429 from the browser route, both themes, both widths): shown 3.4 to 3.5 s after the run, old rows kept, role `status`, gone when
  the refresh succeeded with the newest row (11 to 12 s, two refusals of 5 s), gone after leaving. It fits at 1440, 1100, 900, 390.
- Opening 10 pipelines with 30 panels, every 5 s: first minute 91 requests (table) and 95 (metric/chart), 0 refused; slowest change on screen 7.5 s and
  4.7 s, none missed.

### Overall: FAIL

### Change Requests
1. **Crossing the phone/desktop width while a refresh is refused hides the refresh line and "Updates delayed" until the wait ends.**
   Measured, `Retry-After: 20`: before the resize the line and the words show; 2 s after it neither does, in both directions; the line comes back
   after 18.4 s and 15.9 s (it would be up to a minute at the general limit). Without a refusal it is there at once. In that time
   the cards show old rows with no hint. See `eval-shots/bp-768.png`.
   Cause: the new meta row or phone line mounts empty and reads the pipeline summary for the first time (`useDashboardMeta.ts`, `load`). That read equals the one
   in the refused batch, so `runReadGet` (`runReadBatch.ts`, `refused.items.has(key)`) puts it there to wait. No summary means no refresh fact,
   and `UpdatesDelayedNotice` lives inside `RefreshFact`, so it is not drawn either.
   Fix: a first read, made because something mounted, must not wait in a refused batch: only the re-read after a run may. For `useDashboardMeta` that
   means joining a refused batch only from the terminal-event call, not from the mount call; the mount read goes singly (or with the
   opening request). Also show the notice when there is no refresh fact, so the hint can't depend on a successful read (the same happens when
   the summary read itself fails).
   Tests: a mount read of a summary that waits in a refused batch is sent singly and answered; the notice is drawn with no refresh fact, in the meta row and the phone line.

### Non-blocking Suggestions
- none
