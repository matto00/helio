## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD 2085add164e172eef8714bb35e8290e3c00a8276. The review base was resolved live as
f9aafc47f890c1d615fb92e3d31f62ce626b7114. The merge of origin/main (d8c853d3e..2085add16) brings in only HEL-2081's
backend and openspec files, and none of them touch this change's files.

### What I verified (with evidence)

**Gates.** I ran these fresh in WORKTREE_PATH after `nice -n 19 npm ci`.
- Audit jest (`src/features/audit`, 3 workers): 5 suites and 39 tests passed.
- Frontend `lint`, `typecheck` and `format:check` are all clean.

**Guard spec.** I ran it on the lane DB with lane ports 7507/10414 and 2 workers.
- Light: `hel2075` 2/2 and `hel2047` 4/4 passed.
- Dark (`HEL2075_THEME=dark`): `hel2075` 2/2 passed.
- At 1280 px, all 11 sort states gave identical header widths: [165.30, 278.39, 147.89, 87, 191.42]. No 36-character
  UUID was truncated.
- At 390 px:
  - the long id is on 1 line;
  - the scroll box measures sw 832 / cw 340;
  - the id element is 660/242 before focus and 242/242 when focused, and its `title` is the full id.

**Red-first ordering is genuine.**
- c5ede114e adds only the spec and the red .txt, with no CSS. The .txt records measured width deltas and a line
  count of 12, not a timeout.
- 54f5005dc adds only the spec and its red .txt.
- The spec edits in 1638b3a05 are a weaker ready-text check (`"dashboard ("` became `"dashboard"`, because the
  markup changed) and a screenshot target. No assertion was weakened.
- I accept the evaluator's mutation re-check, which used injected CSS overrides: `table-layout: auto` turns the widths
  test red, and `white-space: normal` on the id gives 3 lines.

**AC1 (widths stable across sorts).** Met for the default type style, from the run above and my own measurements.

**AC2 (long id at 390 px).** Met.
- The id has its own nowrap/ellipsis span with `title`, `tabIndex=0` and the full text in the DOM.
- It un-clips on `:focus`, with `--app-focus-ring` on `:focus-visible`.
- The table scrolls inside `.audit-event-table__scroll`, and the document scrollWidth is 390, so the page itself does
  not scroll sideways.
- Screenshot: /home/matt/Development/helio/.concertino/runs/HEL-2075/evidence/.concertino/scratch/HEL-2075/skeptic-final-dark-390-scrolled.png

**AC3 (both themes, DESIGN.md).**
- Colour, tokens and sticky header are consistent in light and dark at 1280 and 390.
- Only existing tokens are used. The DESIGN.md note fits the list-table section.
- The `margin-top: 2px` on the id was carried over from the old token-id rule, not added by this change.

**C1 (audit_events is append-only).** Honoured.
- The spec never deletes. My own probe rows (4 inserted for user c0ffe0ca-...) are left as orphans.
- That user was deleted by exact id and email via `buildUserDeleteSql` on helio_hel2075.

**Regression found: the Mono type style.** Settings > Appearance > Type style > Mono (HEL-1572) is a supported
preference, and it is on this same Settings page.
- Mono rebinds `--font-sans` to mono, so every When timestamp is wider than the fixed When column. The When cell is
  `white-space: nowrap`.
- How I measured it: I selected Mono through the real radio control in the running app. In light at 390 px, 50 of 50
  When cells spill (cell scrollWidth 197 > clientWidth 183). In dark at 390 px I set `data-type-style="mono"` directly
  and got the same 50/50. At 1280 px the result is also 50/50 (197 > 191).
- What it looks like: the timestamp runs past the table's right edge, beyond the row rule and the hover background, and
  sits against the scroll box's border with no padding.
- It is a regression, not pre-existing: at the same 390 px with Mono, restoring the old layout (`table-layout: auto;
  width: 100%`, no th widths) through an injected override gives 0/50 spilled cells. Removing the override brings back
  50/50. The old auto layout widened the column to fit the nowrap text; the new fixed layout cannot.
- The default type style has some headroom: the widest default timestamp, `12/31/2026, 12:58:58 PM`, leaves 12.5 px of
  slack at 1280.
- Screenshots (light was selected through the real control; dark was set by attribute):
  - /home/matt/Development/helio/.concertino/runs/HEL-2075/evidence/.concertino/scratch/HEL-2075/skeptic-final-light-390-mono-when-spill.png
  - /home/matt/Development/helio/.concertino/runs/HEL-2075/evidence/.concertino/scratch/HEL-2075/skeptic-final-dark-390-mono-when-spill.png

  Both are self-authenticating, and the measurements above stand without them.

### Verdict: REFUTE

### Change Requests

1. **The When column must fit its timestamp in every type style.** The files are
   `frontend/src/features/audit/ui/AuditEventTable.css`: the `.audit-event-table__th--when` rule (22 %), the
   `width: max(100%, 52rem)` minimum and `.audit-event-table__td--when { white-space: nowrap }`.
   - The problem: with the Mono type style (`:root[data-type-style="mono"]`), every When cell overflows its fixed
     column, by 14 px at 390 px and 6 px at 1280 px. On main this did not happen.
   - Make the When column wide enough for the widest mono timestamp (for example `12/31/2026, 12:58:58 PM`) at the
     table's minimum width, and keep the percentages summing to 100. Either rebalance the percentages, or raise the
     `rem` minimum. A size that follows the font, such as a `ch`-based width for When, is another option, but check
     that it keeps widths independent of content.
   - Check the Sans and Serif type styles too.
   - Do not fix it by dropping `nowrap` so the timestamp wraps. That changes the look of the default style.
2. **Pin it in the guard.** Extend `e2e/hel2075-audit-table-stable-widths.spec.ts` so that the existing
   `spilledWhenCells` assertion also runs with the Mono type style. One way is to set `data-type-style`, or the
   persisted preference, before the measurement in one of the two existing tests; do not add a test matrix. Seed or
   inject a two-digit-hour timestamp so the widest case is covered.
   - Show it red on the current CSS: commit the .txt with the measured scrollWidth > clientWidth numbers.
   - Then show it green, in light and dark.

### Non-blocking notes

- The guard's 390 px "unfocused" screenshots (`id-*-390-unfocused.png`) show only the top of Settings, not the table.
  Their byte sizes are identical between the red and green runs: 49,936 light and 49,939 dark. They are not evidence of
  anything. Scrolling the section into view before that screenshot would make them useful.
- A UUID fits its Resource column exactly at the 52rem minimum (scrollWidth = clientWidth = 242). There is no
  headroom, so any later change to the font or the padding will start ellipsising ordinary UUIDs at 390 px.
- An Actor token id is always truncated (216 > 117 at 390 px). Design D3 accepts this, and the full value is
  reachable.
