## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 112445887288de4e2ef3f4d7ae35e851ed9a0336 (change dir untracked; artifacts read from disk).

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` -> `READY ambient=... branch=bug/audit-id-hover-underline/HEL-2100`.
- Ground-truth CSS (`frontend/src/features/audit/ui/AuditEventTable.css`): `.audit-event-table__id` is `display: block`,
  `nowrap/overflow: hidden/text-overflow: ellipsis`, a reserved `border-bottom: 1px solid transparent` turning
  `--app-border-strong` under `@media (hover: hover)`, and a `:focus` rule (`white-space: normal; overflow: visible;
  overflow-wrap: anywhere`). The design's Context matches the file exactly.
- The CSS choice is sound:
  - `width: fit-content` = min(max-content, max(min-content, available)). With `nowrap`, min-content = max-content,
    so without a cap the box is max-content (overflows the cell). `max-width: 100%` caps it at the cell, so a long id
    still overflows its own box and keeps the ellipsis. Correct; and the named mutation (drop `max-width`) really does
    lose the ellipsis.
  - On focus, `overflow-wrap: anywhere` makes min-content tiny, so fit-content resolves to the available width, capped
    at 100%: the long id wraps inside its cell. Focus-reveal is preserved.
  - Height and the border channel are untouched (`border-bottom` still reserved; width only changes), so the HEL-2075
    "hover does not shift the layout" height assertion and the HEL-866 border-channel reading stay valid.
  - Rejecting `inline-block` (baseline gap) and `text-decoration` (HEL-866 border channel) is well reasoned.
- Spec delta: `openspec validate audit-id-hover-underline-width --strict` -> `Change ... is valid`; the MODIFIED
  requirement's header and body match `openspec/specs/audit-events-ui/spec.md:60-67` plus one added sentence and one
  added scenario. AC coverage: AC1 -> tasks 2.1/1.2; AC2 -> 2.3; AC3 -> 3.1; AC4 -> 3.2. No scope drift.
- Archive plan: `openspec/changes/archive/2026-12-11-audit-table-stable-widths/tasks.md:27-28` confirms 3.5 still
  describes the `--app-surface-raised` wash and 3.6 replaced it. `scripts/check-openspec-hygiene.mjs` only flags
  `files-modified.md` inside `archive/` (lines 311-328), so an added note under 3.5 will not be refused. Sound.
- DESIGN.md:856-861 is the HEL-2075 paragraph and does not mention the hover underline. Task 3.1 targets it correctly.
- Guard file `e2e/hel2075-audit-table-stable-widths.spec.ts` (302 lines) read in full. Two defects in the plan below.

### Verdict: REFUTE

### Change Requests

1. **The fix breaks an existing assertion in the same spec file. The plan does not account for this.** At the end of
   the 390 px test (`e2e/hel2075-audit-table-stable-widths.spec.ts`, the `uuidSlack` block, about lines 285-301),
   "a UUID fits with headroom" measures `s.clientWidth - range.getBoundingClientRect().width >= 32`. It uses the
   id SPAN's `clientWidth` to stand in for the column's width. Once the span is `width: fit-content`, its clientWidth
   is the text's own width, so the slack drops to about 0 and that assertion fails. Tasks 2.2 ("re-run the full spec
   file green") and proposal Impact ("one added assertion") assume nothing else changes. Required revision: in
   design.md Decision 3 and in tasks 1.2/2.2, say that this headroom probe is re-based onto the cell's content width
   (the td's `clientWidth` minus its horizontal padding, or the `th--resource` width minus padding), with the same
   `>= 32` threshold. Say that the re-based probe is shown passing on the current CSS AND after the fix, so the change
   is plainly a re-measurement and not a weakened guard. Also update the Impact line to match.

2. **As designed, the new "truncated" assertion is vacuous under the named mutation.** Decision 3 sorts ids into
   truncated and non-truncated by `scrollWidth > clientWidth`. Removing `max-width: 100%` is the mutation that flips
   exactly that property. The 110-character LONG_ID span grows to max-content, so `scrollWidth == clientWidth` and it
   gets classed as "non-truncated". It then passes the "within 1 px of its text width" check (its box is its text),
   and the truncated set is empty, so the truncated-case assertion checks nothing. The mutation run might still go red,
   but only because of the pre-existing 390 px "the id is ellipsised before focus" check. The evidence would then
   credit the new assertion with a catch it did not make. Required revision to Decision 3 and task 1.2:
   (a) find the truncated case by its known value (`LONG_ID`, already on page 1 at both viewports under the default
   sort), not by `scrollWidth`;
   (b) for that element assert `scrollWidth > clientWidth` AND span width within 1 px of the cell's content width;
   (c) assert that the non-truncated set (the 36-character UUIDs, chosen by `textContent.length === 36`) is non-empty
   before checking each one;
   (d) name which test(s)/viewport(s) get the assertion (1280 px, 390 px or both). The ticket names both, and at
   390 px the UUID headroom is only about 32 px, so the red overshoot there is small but still far above 1 px.
   The mutation evidence must show the NEW assertion failing, quoted by its message.

### Non-blocking notes

- Task 2.4 says "the HEL-866 state-surface contrast guard spec(s) that cover /settings". Name the files
  (e.g. `e2e/state-surface-contrast-guard-routes-light.spec.ts`, `-narrow-390`, `-hovered-ancestor`; confirm which
  include /settings) so the evaluator can check that exact set.
- Watch for a spurious ellipsis on a UUID that fits exactly, from subpixel rounding of the max-content width. The
  existing 1280 px "no 36-character id is truncated" soft assertion will catch it. If it fires, do not loosen that
  assertion.
- A UUID hover target now ends at the text. That is intended, as the design says.
