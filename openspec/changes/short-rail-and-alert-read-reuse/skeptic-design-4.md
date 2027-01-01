## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at HEAD `d2a4d3c75b77a04e380c31a0e3859e4bc94b721f` plus the uncommitted edits of `design.md`, `proposal.md`,
`tasks.md` and the `app-shell-rail` spec. `prior-reports.sh` answered `READY count=3`; I read all three reports in full.

The new D2 works in the running app, and the two mutations its test names can really fail. Nothing blocks.

### What I verified (with evidence)

I ran D2 as written in the running app (dev 7780, a new user, list collapsed): the `:not(:focus)` rule as an added style,
and the counter on `onBlur` patched into the served `AppRail.tsx`. No file in the tree was changed. I ran it a second
time without the commit on blur. Outputs:
`/home/matt/Development/helio/.concertino/runs/HEL-2348/evidence/.concertino/scratch/HEL-2348/skeptic-d4/r4-blur.txt` and
`r4-noblur.txt` beside it.

| Step (px)                         | with the commit on blur | without it              |
| --------------------------------- | ----------------------- | ----------------------- |
| Tab away from the logo, 400 / 440 | item 44-84, wash 44-84  | item 44-84, wash 88-128 |
| Shift+Tab away, 400               | 44-84, 44-84            | 44-84, 88-128           |
| Click in the page, 400            | 44-84, 44-84            | 44-84, 88-128           |

- **The commit on blur measures the right layout.** When it runs, the logo is already gone from the layout.
- **It fits.** At 400 the page scroll is 0 and the avatar ends at 396. At 440 the logo is hidden; at 441 it is shown, the
  avatar ends at 437 and nothing scrolls. A focused logo keeps the focus at 400 and 440.
- **The design's cause is right.** `useIndicatorSlide` measures in a layout effect after each commit of the component that
  calls it (`AppRail`), and on a resize of the rail. The shared hook can stay unchanged.
- **The artifacts agree.** D2, the proposal, the spec scenarios, the test paragraph and task 1.8 say the same. Task 1.8
  names the stale sentences (`DESIGN.md`, two comments in `AppRail.css`).
- `openspec validate short-rail-and-alert-read-reuse --strict` answered "is valid". D1, D3 to D6 and the `alert-inbox`
  spec are unchanged since round 3 (`git diff`).

### Stated selection criterion

Rail: "Not taken: a fluid `calc()` from `100dvh` (sub-pixel positions, arithmetic in place of tokens); `:has()` for the
button (the class is explicit and testable); scrolling inside the rail (the owner chose spacing)."

Inbox check: "So one read per open is still too many for this test: 114 + 9 = 123."

### Prior change requests

- skeptic-design-1.md #1: "**D3 and D4 contradict each other, and D3 as written leaves the release blocker red.**"
  - "State the rule so a second effect run in the same document keeps the wait. For example: decide the wait from the
    kept entry whenever it is usable, and set `documentSince` only when it is null." — RESOLVED (D3, both bullets)
  - "Also say what a real in-app remount of the shell does." — RESOLVED (D3: "a second start in the same document
    (StrictMode, or a remount of the shell) finds the same entry and keeps the same wait")
  - "Require the case "StrictMode with a usable entry sends no read before the 30 s mark", for a normal open and for a
    reload (where the one-minute look back must be applied exactly once)." — RESOLVED (design "Tests" names both)
- skeptic-design-1.md #2: "**The spec promises a read the design does not build.** [...] Choose one and make design, spec
  and tests agree: limit the sentence to a page load on `/alerts` (today's behaviour for in-app moves), or also read on
  an in-app move to `/alerts`, with a task and a test." — RESOLVED (first option; spec: "A page loaded at `/alerts` SHALL
  always read at once"; D3: "An in-app move to `/alerts` sends no status read, as today")
- skeptic-design-1.md #3: "**One acceptance criterion has no task.** [...] Add a task that names the run (`e2e-slow.yml`
  has `workflow_dispatch`), who starts it, at which point (after the push and the merge of main, before the PR is
  merged), and where its result is recorded." — RESOLVED (task 2.5 and design "Nightly run")
- skeptic-design-2.md: no change requests (CONFIRM).
- skeptic-design-3.md #1: "**D2's focus exception leaves the active highlight on the wrong item.**"
  - "Say in D2 how the wash is measured again when the logo goes, and name the file. For example, the rail observes the
    logo's size as well, or measures when the focus leaves the logo. If the shared hook changes, `MobilePipelineTabs` and
    `SegmentedRadioGroup` use it too, and the Impact list needs the file." — RESOLVED (D2: "`AppRail.tsx` commits once on
    the logo's `onBlur` (a counter in `useReducer`) [...] the shared hook is not changed"; measured, table above)
  - "Extend the planned "a focused logo keeps the focus" step by one Tab: the logo is gone, the page does not scroll, and
    the wash lies on the active item." — RESOLVED (design "Tests": "after one Tab it is gone, nothing scrolls and the wash
    lies on the active item", with the mutation "without the commit on blur")

### Criterion drift

Unchanged. Both quoted criteria are word for word those of rounds 1 to 3.

### Verdict: CONFIRM

### Non-blocking notes

1. **The owner's answer on the logo is known to me only as relayed.** `events.jsonl` has `escalation.raised`
   (`HEL-2348-1798834839983-59369e`) and no `escalation.answered`. This verdict says the plan builds the relayed answer
   correctly; it does not certify the answer. `workflow-state.md` says `PENDING_ESCALATION: null` while the event is open.
   Record the answer before the merge, because the hidden logo departs from the ticket's "with every rail item visible".
2. **One lost click, accepted edge.** With the logo focused at 400, pressing the mouse on "Data Pipelines" hides the logo,
   the items move up 44 px under the pointer, and the click opens nothing (the path stayed `/dashboards`). The second
   click works. It needs a focused logo, then a shrunk window, then a mouse click, so I do not block. Know it.
3. **Not tested:** the browser window itself losing focus while the logo is focused. My attempt to switch off focus
   emulation left `document.hasFocus()` true, so it says nothing.
4. The blur handler needs one short comment on why an otherwise unused counter exists; it looks like dead code.
5. In the test helper, `boxes[0]` is the logo. With the logo hidden its box is 0 x 0, so the 400 collapsed step must leave
   it out and measure the edge from Home. The helper also lists 9 and 10 buttons, and that step has 9.
6. The wash slides for 280 ms after the Tab, so its assertion must poll.
7. From round 3, still open: tell the owner that on an in-app move to the alerts page the list loads at once and the count
   follows within 30 s.
8. My two probe users are recorded as fixtures: `helio_hel2348/94627943-88bd-4678-acb2-a57fa2587ba7` and
   `helio_hel2348/d2632d16-bf9e-4a29-ba74-f613bb41c67c`.
