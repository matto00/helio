## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 47f99febb199868bc5136dd3017e34f9830ab2ed. Spawn-cwd guard: READY.

### What I verified (with evidence)

- **Design's stated CSS facts match the code** (`frontend/src/features/audit/ui/AuditEventTable.css`):
  `.audit-event-table__scroll` is `overflow: auto`, 1 px border, `max-height: 480px`; the table is
  `width: max(100%, 54rem)`; the `th` is `position: sticky; top: 0`; `.audit-event-table__id` is `display: block`,
  `width: fit-content; max-width: 100%` (HEL-2100), un-clips and wraps on `:focus`, and takes
  `outline: var(--app-focus-ring); outline-offset: 2px` on `:focus-visible`. `--app-focus-ring` is
  `2px solid var(--app-focus-ring-color)` (`theme.base.css:114`), so the ring does reach 4 px outside the box.
- **The id is a real tab stop** (`AuditEventTable.tsx:38`, `tabIndex={0}`), and the scroll box is itself a focusable
  region when scrollable (`:66-67`). That gives the guard a known element to Tab from.
- **The defect is real and the reported edge matches the hypothesis**: HEL-2100's
  `skeptic-final-1.md:62` records the right edge of the focused long id's ring clipped by the scroll box at 390 px.
- **Spec delta is a faithful MODIFIED copy**: the delta's requirement body matches
  `openspec/specs/audit-events-ui/spec.md:60-68` word for word plus one appended sentence. The existing scenarios
  are carried forward, and one new scenario is added.
- **AC coverage**:
  - AC1 (whole ring visible at 390 px, both themes, running app) maps to tasks 1.1 and 2.3.
  - AC2 (an e2e check that is red on current code) maps to task 1.2, Decision 3 and constraint C6, with the red run
    committed before the CSS change and two mutations.
  - AC3 (desktop unchanged) maps to the 1280x800 before/after geometry recorder (Decision 3, tasks 1.2 and 2.3).
  - No AC is left uncovered, and nothing in the plan goes past the ticket's scope.
- **Probe before fix (systematic-debugging)**: Decision 1 states the mechanism as a hypothesis and requires a probe.
  Decision 2 lets the probe choose between the two branches and requires the chosen branch to be recorded.
- **Fallback is grounded in DESIGN.md**: §8 (`DESIGN.md:977-979`) allows `-2px` "only where the ring would clip". The
  fallback keeps `outline: var(--app-focus-ring)`, so `focusRingTokenGuard.css.test.ts` stays green.
- **File-size constraint**: `e2e/hel2075-audit-table-stable-widths.spec.ts` is 358 lines, as the plan says. Putting
  the guard in a new spec is correct.
- **The DESIGN.md target paragraph exists** (`DESIGN.md:861-872`, the HEL-2075/HEL-2100 truncated-value note).
- **Prior evidence layout**: HEL-2100's archive uses `evidence/*.txt` under the change dir, so the evidence paths in
  this plan follow precedent.
- **Placeholders, contradictions and keyboard focus**: I found no TBD/TODO and no contradiction between proposal,
  design and tasks. The keyboard-only requirement (`:focus-visible` asserted) closes the hole where a
  programmatic/mouse focus could satisfy the guard.

### Verdict: CONFIRM

### Non-blocking notes

1. **Plan for "no reproduction".** If the probe or the red run cannot reproduce the clip on current code (for
   example, it only appeared under `locator.focus()` in HEL-2100's lane), the executor should stop and report it.
   It should not change the focus path until the test goes red. The AC requires red on current code, so this is
   implied, but saying it explicitly in task 1.1 would prevent an engineered red.
2. **Requirement scope is wider than the guard.** The modified requirement says "at every viewport width", but the
   guard asserts the ring only at 390 px. The 1280 test records geometry only. It costs little to also assert
   ring-inside-scroll-box in the 1280 focused pass, since the same helper applies there. Otherwise, narrow the
   requirement wording.
3. **Token for `scroll-margin`.** No ring-width token exists, so `scroll-margin: 4px` is a raw length. Prefer
   `var(--space-1)` if it equals 4 px, or a `calc()` with a comment that ties it to the 2 px width + 2 px offset, so
   the margin does not silently drift from the ring.
4. **The round-trip focus path.** The `locator.focus()` + Tab/Shift+Tab round trip can leave the id at a different
   scroll position than a forward Tab from the scroll region would. Prefer the forward Tab, the real-user path, for
   the red proof, and record which path the spec uses.
5. **`scroll-padding-top` on the scroll box.** If it is added for the header case, note in the 1280 comparison that
   it can only change focus-scroll positions, never layout. The geometry recorder should still show zero difference.

No owner ruling needed.
