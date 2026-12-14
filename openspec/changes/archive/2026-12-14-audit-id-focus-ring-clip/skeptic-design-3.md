## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD 58394794ff65c94e9f27d1a00b2aa4add5a346f5 (nothing committed; change dir and
`e2e/hel2125-audit-id-focus-ring.spec.ts` (185 lines) untracked). Spawn-cwd guard: READY.

### What I verified (with evidence)

**Round 2 items, checked against the artifacts as they are now:**

- **CR1a (vertical probe).** design.md Decision 1 now has a "Vertical / sticky header case" step: seed rows until the
  480 px box overflows, scroll down, Shift+Tab onto an id above the scrollport, and measure the ring's top against the
  header's bottom. It measures on current code and with the handler plus `scroll-margin` but no `scroll-padding-top`
  (a scratch edit that is reverted). It also covers Tab into a row the header partly covers. tasks.md 1.1 carries the
  same step. Addressed. Feasibility: `AuditHistorySection.tsx:21` `AUDIT_PAGE_SIZE = 50`. At roughly 40 px or more
  per row, about 12 rows overflow the `max-height: 480px` box (`AuditEventTable.css:11`), so one page can overflow.
- **CR1b (guard).** Decision 3's "Vertical / sticky header case" bullet and task 1.2 add filler rows plus a
  scroll-down and Shift+Tab test. The test asserts ring top >= header bottom plus the other three edges, and is
  labelled from the 1.1 measurement ("red-on-fix-without-padding" or "guard"). Addressed.
- **CR1c (padding decision plus mutation).** Decision 2's `scroll-padding-top` bullet adds it if and only if the
  vertical measurement shows overlap. The value must be a token or a commented `calc()`, never a bare px, and the
  executor quotes the numbers either way. Mutation (d) in Decision 3 and task 2.3 removes it and expects the header
  test to fail. Addressed.
- **CR1d.** Not needed: the "below its sticky header" wording stays in the spec delta (requirement and scenario), and
  CR1a-c now verify it. The orchestrator's claim is consistent with the artifacts.
- **Non-blocking note 1** (visible id does not move at 390). Decision 3 has a "Visible id does not move" bullet that
  asserts `scrollLeft`/`scrollTop` are unchanged across the long resource id's Tab, and task 1.2 includes it. Adopted.
- **Non-blocking note 2** (double-click selection). Decision 3 and task 2.3 add a hand check that is recorded in the
  evidence. Adopted.

**Cold re-judgement against the rescoped ACs (ticket.md "Owner ruling"; `events.jsonl` shows the
`rescope-js-scrollintoview` answer).**

- Code facts: `IdText` (`AuditEventTable.tsx:36-42`) is the only focusable id renderer, used for the resource id
  (line 82) and the actor token id (line 88), so "every focusable id" means these two. The CSS facts in design Context
  match `AuditEventTable.css`: `overflow: auto`, sticky `th` (lines 45-48), `:focus` un-clip (145-149) and the
  `:focus-visible` ring with a 2 px offset (151-154).
- Probe numbers in Context match `probe-findings.txt`: the long id's clip ranges from -24 to -177 px (inside), and
  the actor id is +81.3 px outside on the right with `scrollLeft` fixed at 115. `scroll-margin` 4/24 px had no effect,
  and `scroll-padding` 40 px worked only by exceeding the visible slice.
- Owner-ruling bullets traced:
  - Every focusable id: Decision 1 enumeration and the Decision 3 per-id loop.
  - Dark theme and long id re-probed first: Decision 1 and task 1.1, which stops if the actor id does not clip.
  - `onFocus` `scrollIntoView({block,inline:"nearest"})` in `AuditEventTable.tsx`: Decision 2 and task 2.1.
  - Token `scroll-margin`: `var(--space-2)`.
  - Red e2e on the actor token id at 390, committed first with raw output: Decision 3, task 1.2, C6.
  - Desktop unchanged: the 1280 before/after recorder within 0.5 px, task 2.4.
- Mechanism: `scrollIntoView` honours the target's `scroll-margin` and the scroller's `scroll-padding`. A 4 px ring
  reach is less than the 8 px margin. The optional-call idiom exists in the codebase (`OutputPicker.tsx:195`,
  `ProvenancePopover.tsx:97`; `DashboardTabBar.tsx:132-133` uses the same options). None of these properties changes
  layout, so 1280 px geometry cannot move.
- Failability: mutations (a) to (d) cover the handler, the margin, the ring-tracking assertion and the header padding.
  Mutation (b) has an honest fallback if the margin turns out not to be load-bearing.
- No placeholders, TBDs or contradictions between proposal, design, tasks and spec delta. The proposal's Impact section
  already lists `scroll-padding-top` as conditional. Scope stays inside the audit table. No API or schema change, so no
  contract delta is needed.

### Verdict: CONFIRM

### Non-blocking notes

- When the box overflows (with the filler rows, always), `.audit-event-table__scroll` is itself a tab stop
  (`AuditEventTable.tsx:61-67`, `tabIndex: 0` when `scrollable`). It sits before the sort buttons in Tab order. The
  recorded Tab path in task 1.2 should include it, so the "known preceding element" stays deterministic after the
  filler rows are added.
- The filler rows change default-sort ordering (presumably newest first). Pin `created_at` in the seed so the long
  resource id and the column-3 actor id rows land where the horizontal tests expect them, and so the 1280
  before/after geometry uses the same seed.
- The requirement says "at every viewport width", but only 390 and 1280 are measured. This is acceptable because
  `nearest` plus the margin does not depend on width. The evaluator should not read it as an untested claim requiring
  more widths.
