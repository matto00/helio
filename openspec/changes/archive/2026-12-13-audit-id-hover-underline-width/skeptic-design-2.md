## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 112445887288de4e2ef3f4d7ae35e851ed9a0336 (the change dir is untracked, so I read the artifacts from disk). I reviewed from scratch. Round 1's report counted only as a list of claims to check.

### What I verified (with evidence)

- **Spawn-cwd guard.** `assert-cwd.sh` returned `READY ... branch=bug/audit-id-hover-underline/HEL-2100`.
- **The design's Context matches the CSS.** `AuditEventTable.css:114-145` has:
  - a `display: block` id span with `nowrap`, `overflow: hidden` and `ellipsis`
  - a reserved transparent `border-bottom` that turns `--app-border-strong` under `@media (hover: hover)`
  - a `:focus` rule (`white-space: normal; overflow: visible; overflow-wrap: anywhere`)

  In `AuditEventTable.tsx:79-89` the resource type is a bare text node and the id is the only span in td 2. So the guard's `td:nth-child(2) span` (and the existing `.nth(1)` hover target) selects id spans only.
- **The CSS choice is sound.**
  - At rest the span is `nowrap`, so its min-content width equals its max-content width. The `overflow-wrap: anywhere` it inherits from the td makes no difference while wrapping is off. `fit-content` therefore gives max-content, and `max-width: 100%` caps that at the cell. A UUID that fits gets a box (and an underline) exactly as wide as its text. LONG_ID is capped and keeps its ellipsis.
  - On focus, `white-space: normal` plus `overflow-wrap: anywhere` makes min-content tiny. `fit-content` then resolves to the available width, capped at the cell, so a long id wraps inside its cell and the existing "focused id is shown in full" check (sw <= cw) still holds.
  - Height and the border channel do not change, so "the hover does not shift the layout" and the HEL-866 border-change reading still hold.
  - The reasons for rejecting `inline-block` and `text-decoration` are sound.
- **Round-1 CR1 (the headroom probe breaks) is resolved.**
  - Design Decision 3 and tasks 1.2 and 2.2 now re-base `uuidSlack` (spec lines 289-301) onto the td's content width, with the same `>= 32` threshold.
  - The plan requires the re-based probe to pass on the current CSS and after the fix.
  - The proposal's Impact line names the re-base.
  - I checked every other assertion in the file against the fix and none breaks:
    - line 130: no 36-character id is truncated (subpixel risk covered by task 2.4, "never loosen")
    - line 178: hover height
    - line 229: line count
    - line 248: ellipsised before focus (still true, because of the cap)
    - line 268: focused id shown in full
    - the column-width loop
- **Round-1 CR2 (the truncated assertion is vacuous under the mutation) is resolved.**
  - LONG_ID is found by its value.
  - The non-truncated set is chosen by `length === 36` and checked to be non-empty.
  - Both viewports are named.
  - **Red on the current CSS.** The UUID span is as wide as its cell. At 390 px the existing probe shows at least 32 px of slack; at 1280 px it is larger. That is far more than 1 px, so the new UUID assertion fails at both viewports.
  - **The mutation is caught by the new assertion.** Remove `max-width: 100%` and the LONG_ID box grows to max-content. Then `scrollWidth == clientWidth`, and its width is no longer the cell's content width, so the NEW assertion fails ("a long id is capped at its cell and keeps its ellipsis"). Task 2.2 requires quoting that message.
  - **LONG_ID is truncated at 1280 px too.** The table is `max(100%, 54rem)` wide and the Resource column is 32% of that, at least about 252 px of content. A 110-character mono id is several hundred px wide. LONG_ID is the newest row, so it is on page 1 under the default sort, and again after the sort loop's final createdAt-desc click.
- **Spec delta.** `openspec validate audit-id-hover-underline-width --strict` printed `Change 'audit-id-hover-underline-width' is valid`.
- **DESIGN.md and archive targets.**
  - DESIGN.md:856-861 is the HEL-2075 paragraph and does not mention the hover underline (task 3.1).
  - In the archive, `tasks.md:27` (3.5) still describes the dropped wash and `:28` (3.6) replaced it (task 3.2).
  - `scripts/check-openspec-hygiene.mjs:311-328` flags only `files-modified.md` inside `archive/`, so the archive note will not be refused.
- **AC coverage.** AC1 is covered by tasks 2.1 and 1.2, AC2 by 2.3, AC3 by 3.1 and AC4 by 3.2. There is no scope drift. The guard file is 302 lines plus about 40 added, so it stays under 400.

### Verdict: CONFIRM

### Non-blocking notes

- The helper's span selector is not named. It should use `td:nth-child(2) .audit-event-table__id`, consistent with the file. Actor-token id spans get the same fix, but they are on page 2 under the default sort (seeded an hour back), so a page-1 check would not see them anyway.
- Comparing a fractional span width with the td's integer `clientWidth` minus padding can be off by up to about 0.5 px. That is inside the 1 px tolerance, but the executor should log the raw numbers.
- Run the 1280 px helper before the sort loop, or after it while the sort is back at createdAt desc, so LONG_ID is certainly on page 1.
