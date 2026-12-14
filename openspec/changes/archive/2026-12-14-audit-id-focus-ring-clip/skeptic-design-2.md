## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 58394794ff65c94e9f27d1a00b2aa4add5a346f5 (nothing committed on the branch; change dir and
`e2e/hel2125-audit-id-focus-ring.spec.ts` untracked). Spawn-cwd guard: READY.

### What I verified (with evidence)

- **Owner ruling is real**: `.concertino/runs/HEL-2125/events.jsonl` line 15 `escalation.raised`
  (id `HEL-2125-1797247342393-e98df4`, options `rescope-js-scrollintoview,css-scroll-padding,close-not-reproducible,other`),
  line 16 `escalation.answered` `answer: rescope-js-scrollintoview`, `answer_source: human`. ticket.md's "Owner ruling"
  section matches the raised recommendation.
- **Probe evidence supports the rescope**: `probe-findings.txt` records the long resource id's ring wholly inside
  (clip -24 to -177 px) and the actor token id's ring 81.3 px outside on the right with `scrollLeft` unchanged at 115,
  and `scroll-margin` 4/24 px and `scroll-padding` 8 px having no effect. The design's Context restates these numbers
  accurately. Light theme only; Decision 1 re-probes dark first and stops if the actor id does not clip. Good.
- **Code facts**: `AuditEventTable.tsx:36-42` `IdText` is the only focusable id renderer, used twice (resource id col 2,
  actor token id col 3), so "every focusable id" = these two. CSS facts (overflow auto, sticky `th`, `:focus` un-clip,
  `:focus-visible` ring with 2 px offset) match `AuditEventTable.css`.
- **Mechanism**: `scrollIntoView({block:"nearest",inline:"nearest"})` honours `scroll-margin` on the target and
  `scroll-padding` on the scroller (CSSOM View), so `scroll-margin: var(--space-2)` (8 px > 4 px ring reach) does bring
  the ring in. Focus state is applied before the `focus` event fires, so the handler measures the widened `:focus` box.
  The optional-call idiom exists (`OutputPicker.tsx:195`, `ProvenancePopover.tsx:97`; `DashboardTabBar.tsx:132-133`
  uses a typeof check with the same `{block,inline:"nearest"}` options). Token-only value; no layout property changes,
  so 1280 px geometry cannot move.
- **AC trace**: AC1 (ring visible at 390 px, both themes, running app) -> tasks 1.1, 2.4; AC2 (e2e red on actor token id,
  committed first, raw output) -> task 1.2, Decision 3, C6; AC3 (desktop unchanged) -> 1280 recorder before/after,
  task 2.4. Mutations (remove onFocus, remove scroll-margin, widen offset) make the guard failable.
- **Spec delta**: faithful MODIFIED requirement plus two new scenarios.

### Verdict: REFUTE

One gap: the plan writes a sticky-header guarantee into the spec and the guard, but never builds a geometry where it
can fail, and the chosen mechanism plausibly creates that failure.

### Change Requests

1. **The sticky-header clause is untested, and the plan decides whether to add `scroll-padding-top` from a probe that
   cannot show overlap.** The spec delta says no ring edge is "hidden under its sticky header", and Decision 3 asserts
   the ring's top is below the header's bottom. But the guard seeds only two rows (draft spec lines 40-43), and the scroll
   box is `max-height: 480px`, so the table never scrolls vertically. The header assertion always passes and proves
   nothing. The fix can cause this failure: Chromium runs its own focus scroll after the `focus` event, and with no
   handler that scroll centres a target that is out of view. With the handler, `block: "nearest"` runs first and puts
   a target above the scrollport at the scrollport's top edge plus the 8 px margin. The sticky header is about 30 px
   tall, so the ring lands under it, and Chromium's later "if needed" scroll then sees the target as visible. The case
   is Shift+Tab upward after the table has been scrolled down (or Tab into a row the header partly covers).
   Required revisions:
   a. Decision 1 / task 1.1: the probe seeds enough rows for the scroll box to overflow vertically, scrolls it down, and
      measures Shift+Tab onto an id above the scrollport, on current code and with the fix (without
      `scroll-padding-top` first).
   b. Decision 3 / task 1.2: the guard includes that case and asserts the ring's top is at or below the header's bottom.
      Label it either red-on-fix-without-padding or a guard, according to what the probe shows.
   c. Decision 2 / task 2.1: make the `scroll-padding-top` decision from that measurement. If overlap appears, add
      `scroll-padding-top` on `.audit-event-table__scroll`, either as a token or as a commented `calc()` matching the
      header height. Add a mutation that removes it and shows the guard fail.
   d. If the executor decides vertical header overlap is out of scope, drop the "below its sticky header" wording from the
      spec delta's requirement and scenario. Otherwise the spec claims a property that nothing verifies.

### Non-blocking notes

- The "A visible id does not move the table on focus" scenario is guarded only at 1280 (scroll offsets recorded). The
  390 px long resource id case (probe margins of 24 px or more, above the 8 px scroll margin) could also assert that
  `scrollLeft`/`scrollTop` are unchanged across its focus. This is cheap and matches the scenario directly.
- A pointer click on a partly visible actor id will now shift the table under the cursor. The design discloses this.
  The executor should confirm that a double-click text selection on the id still works after the scroll.
