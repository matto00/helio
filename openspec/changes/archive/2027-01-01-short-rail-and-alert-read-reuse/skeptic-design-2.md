## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD `e91dc6f98261eebf01cf19d0471b787034a3cb3a` plus the untracked change directory. `prior-reports.sh`
answered `READY count=1`; I read `skeptic-design-1.md` in full. D2 (list collapsed, window under 440 px) is with the
owner and is NOT covered by this verdict. I found no escalation event or answer for it in the run's `events.jsonl`.

### What I verified (with evidence)

- **Cause and budget.** In `probe1/requests.txt`, rows 1-5 are not charged to the user and rows 66, 80 and 126 are
  `/sample` calls the test answers itself. So row 128 is charged request 120, and rows 129-139 are the 11 answers of
  429. 114 without inbox reads, plus at most 3, is 117.
- **The new rule works in the failing test.** Home reads at +3.4 s and the first pipeline page opens at +7.9 s. All 8
  page opens up to +29.5 s then fall inside 30 s of that read, so they send none. `ProtectedRoute` mounts the shell only
  after the session is known, so the user id is there when the monitor starts.
- **StrictMode, traced against `useAlertInboxMonitor.ts`.** The wait comes from the entry, not from `documentSince`, so
  the second start waits too. `documentSince` is set only when null, so the look back is applied once. Without an entry,
  the 0 ms timer of the first start is cancelled, which leaves one read.
- **Existing jest cases.** `pass(0)` runs a 0 ms timer, so their expectations can stay with the named `mount()` and
  `localStorage` changes.
- **Rail sums** from `AppRail.css`, the tokens (4, 8, 12, 40 px) and `rail-before.txt`: normal 460 (508), compact 400
  (440). The failing browser test runs with the list open, so 400 fits exactly.
- **Sign-out.** Only `clearAuth` runs the resets (`store.ts:62-67`). `sessionResetGuard.test.ts` seeds and checks every
  listed key at run time, so the new key is really covered.
- **Other browser tests.** The only mention of the inbox in `e2e/` is `support/backgroundReads.ts`, a filter. No browser
  test depends on a status read at page open.
- `openspec validate short-rail-and-alert-read-reuse --strict` answered "is valid". Main is one commit ahead (HEL-2346)
  and touches neither the alerts feature nor the rail.

### Stated selection criterion

Rail: "Not taken: a fluid `calc()` from `100dvh` (sub-pixel positions, arithmetic in place of tokens); `:has()` for the
button (the class is explicit and testable); scrolling inside the rail (the owner chose spacing)."

Inbox check: "So one read per open is still too many for this test: 114 + 9 = 123."

### Prior change requests

- skeptic-design-1.md #1: "**D3 and D4 contradict each other, and D3 as written leaves the release blocker red.**" Its
  arguments:
  - "State the rule so a second effect run in the same document keeps the wait. For example: decide the wait from the
    kept entry whenever it is usable, and set `documentSince` only when it is null." — RESOLVED (D3, both bullets: the
    wait "does NOT depend on `documentSince`"; "Only if `documentSince` is null is it set". I traced it, see above.)
  - "Also say what a real in-app remount of the shell does." — RESOLVED (D3: "a second start in the same document
    (StrictMode, or a remount of the shell) finds the same entry and keeps the same wait").
  - "Require the case "StrictMode with a usable entry sends no read before the 30 s mark", for a normal open and for a
    reload (where the one-minute look back must be applied exactly once)." — RESOLVED (design "Tests": "with a usable
    entry no read before the 30 s mark, for a normal open and for a reload, whose look back is applied exactly once").
- skeptic-design-1.md #2: "**The spec promises a read the design does not build.** [...] Choose one and make design,
  spec and tests agree: limit the sentence to a page load on `/alerts` (today's behaviour for in-app moves), or also
  read on an in-app move to `/alerts`, with a task and a test." — RESOLVED (first option. Spec: "A page loaded at
  `/alerts` SHALL always read at once". D3: "An in-app move to `/alerts` sends no status read, as today". Tests: "a
  document loaded on `/alerts` [...] read as today").
- skeptic-design-1.md #3: "**One acceptance criterion has no task.** [...] Add a task that names the run
  (`e2e-slow.yml` has `workflow_dispatch`), who starts it, at which point (after the push and the merge of main, before
  the PR is merged), and where its result is recorded." — RESOLVED (task 2.5 and design "Nightly run": the orchestrator,
  after the merge of main, the final gate and the push, green before the auditor, result in the PR body).

### Criterion drift

Unchanged. Both quoted criteria are word for word those recorded in round 1.

### Verdict: CONFIRM

### Non-blocking notes

1. **D3, second bullet.** Read alone, "Only if `documentSince` is null is it set from the entry's `asOf`" could also be
   applied to a page loaded on `/alerts` or opened hidden. The text around it says those stay as today. The executor
   must take `since` from the entry only when the first bullet's wait applies. A case for it: a hidden tab with a usable
   entry makes its first read with `null`.
2. **Own actions: no file is named** for the write of their answer into the entry. It must not go into a reducer (the
   slice handles the three answers today). A store listener or the thunks fit; `epoch` must be taken before the request.
3. **D2.** Record the question and its answer as events. If the answer changes the collapsed state, the 440 px
   requirement, its scenario, D1's 508 px rule and the 440/509 test heights change with it, and that part needs a new
   look. If the owner accepts the limit, record it against the ticket line "Count the optional "Expand list" button too".
4. **D5** makes an alert that fires near a reload appear up to 30 s later than today. Tell the owner plainly, in the PR
   and in the report; the owner was asked to rule on the live message without this fact.
5. **Task 2.2.** Record the span from the first charged request. A read cut off by the next page open leaves no entry,
   so the next page reads again. The count should show that this did not use up the margin of 3.
