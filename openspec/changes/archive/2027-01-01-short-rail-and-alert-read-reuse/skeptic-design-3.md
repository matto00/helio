## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD `d2a4d3c75b77a04e380c31a0e3859e4bc94b721f` plus the uncommitted edits of `design.md`, `proposal.md`,
`tasks.md` and the `app-shell-rail` spec. `prior-reports.sh` answered `READY count=2`; I read both reports in full.

The owner's choice is planned correctly and the sums hold. One defect follows from the planned rule itself: after the
focused logo goes, the rail marks the wrong item as active. One sentence in the plan and one assertion settle it.

### What I verified (with evidence)

I put D2's rule word for word into the running app (dev 7780, a new user, list collapsed) and measured the rail.
Output: `/home/matt/Development/helio/.concertino/runs/HEL-2348/evidence/.concertino/scratch/HEL-2348/skeptic-d3/probe.txt`.

- **It fits.** At 400 the page scroll is 0, the logo is `display: none` and the avatar ends at 396, as D2 says. At 440 the
  logo is hidden; at 441 it is shown, the avatar ends at 437 and nothing scrolls.
- **Tab order.** At 400, Shift+Tab from Home skips the logo.
- **Focus.** With the logo focused by keyboard at 900 px, shrinking to 400, 420 and 440 keeps the focus on it. The page
  scrolls meanwhile (36 px at 400), which the spec scenario allows. Tab then moves to Home and the logo goes.
- **The active wash is then wrong, at all three heights.** See change request 1.
- **Test heights.** 400 and 461 (open) and 400, 441, 461 and 509 (collapsed) cover each side of the limits 440, 460 and
  508 that matters. The existing 440 step with 10 items must become 441, as planned.
- **Task 1.8** names both places that still say the page scrolls: `DESIGN.md:1167`, and two comments in `AppRail.css`.
- `openspec validate short-rail-and-alert-read-reuse --strict` answered "is valid".

**Does the plan agree with answer (2), "opening the alerts page always checks at once"?** In substance, yes.

- The question was about a page loaded within 30 s, and a document loaded on `/alerts` does read the status at once.
- On an in-app move, `AlertsPage` loads its list on every mount (`loadAlerts` in the effect), so the alerts are fresh.
- Not checked at once on an in-app move: the count, and so "Mark all as read", which shows only while `unread > 0`, and
  the message. They follow the 30 s check, as before this change.
- So the plan does not contradict the answer, but the relayed sentence is wider than what is built. See note 1.

### Stated selection criterion

Rail: "Not taken: a fluid `calc()` from `100dvh` (sub-pixel positions, arithmetic in place of tokens); `:has()` for the
button (the class is explicit and testable); scrolling inside the rail (the owner chose spacing)."

Inbox check: "So one read per open is still too many for this test: 114 + 9 = 123."

### Prior change requests

- skeptic-design-1.md #1: "**D3 and D4 contradict each other, and D3 as written leaves the release blocker red.**"
  - "State the rule so a second effect run in the same document keeps the wait. For example: decide the wait from the
    kept entry whenever it is usable, and set `documentSince` only when it is null." — RESOLVED (D3, both bullets; the
    monitor computes `kept` from the entry alone and calls `startSince` only when `documentSince === null`)
  - "Also say what a real in-app remount of the shell does." — RESOLVED (D3: "a second start in the same document
    (StrictMode, or a remount of the shell) finds the same entry and keeps the same wait")
  - "Require the case "StrictMode with a usable entry sends no read before the 30 s mark", for a normal open and for a
    reload (where the one-minute look back must be applied exactly once)." — RESOLVED (design "Tests" names both)
- skeptic-design-1.md #2: "**The spec promises a read the design does not build.** [...] Choose one and make design, spec
  and tests agree: limit the sentence to a page load on `/alerts` (today's behaviour for in-app moves), or also read on
  an in-app move to `/alerts`, with a task and a test." — RESOLVED (first option, still in spec and D3. Answer (2) does
  not reopen it, as judged above.)
- skeptic-design-1.md #3: "**One acceptance criterion has no task.** [...] Add a task that names the run (`e2e-slow.yml`
  has `workflow_dispatch`), who starts it, at which point (after the push and the merge of main, before the PR is
  merged), and where its result is recorded." — RESOLVED (task 2.5 and design "Nightly run")
- skeptic-design-2.md: no change requests (CONFIRM). Its notes 1 and 2 are now in D3.

### Criterion drift

Unchanged. Both quoted criteria are word for word those of rounds 1 and 2.

### Verdict: REFUTE

### Change Requests

1. **D2's focus exception leaves the active highlight on the wrong item.** On `/dashboards`, list collapsed, logo focused
   by keyboard, window made 400, 420 or 440 px high, then Tab: the logo goes and every nav item moves up by 44 px. The
   wash stays where it was: active item 44-84, wash 88-128, still so 800 ms later. Dashboards has the accent glyph while
   Data Sources carries the accent wash. Screenshot:
   `/home/matt/Development/helio/.concertino/runs/HEL-2348/evidence/.concertino/scratch/HEL-2348/skeptic-d3/after-focus-moves-440.png`.
   Cause: `useIndicatorSlide` measures after a React commit and when the container resizes. Here CSS alone moves the
   items, with no commit, and the rail keeps its height. A plain resize is fine, because the rail's height changes.
   - Say in D2 how the wash is measured again when the logo goes, and name the file. For example, the rail observes the
     logo's size as well, or measures when the focus leaves the logo. If the shared hook changes, `MobilePipelineTabs`
     and `SegmentedRadioGroup` use it too, and the Impact list needs the file.
   - Extend the planned "a focused logo keeps the focus" step by one Tab: the logo is gone, the page does not scroll, and
     the wash lies on the active item. It costs no extra page load.

### Non-blocking notes

1. Tell the owner the exact behaviour: opening the alerts page from inside the app loads the list at once; the count
   follows within 30 s, as today. Put it in the PR too.
2. The run's `events.jsonl` has `escalation.raised` for D2 but no `escalation.answered`, and `workflow-state.md` says
   `PENDING_ESCALATION: null`. I know both answers only as relayed. Record them before the final gate.
3. `:focus-visible` does not match a logo focused by a mouse click, so a later resize can still drop that focus. It is not
   keyboard focus, so it meets the request; `:not(:focus)` would cover both. I did not test what happens when the whole
   browser window loses focus while the logo is focused.
4. Give the D2 rule the same mutation check as the others in task 2.3: without it, the step at 400 collapsed is red.
5. In the test helper, `boxes[0]` is the logo. With the logo hidden its box is 0 x 0, so the 400 collapsed step must leave
   it out and measure the edge from Home.
6. The probe's user is recorded as a fixture: `helio_hel2348/a712b8d2-8727-4d47-8ad0-7f9f663683ba`.
