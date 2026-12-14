## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: 5203e76fbab516dc4d5ae87f5101eacd5e990441. Base (live-resolved via resolve-review-base.sh main origin):
dfe26be6305ce4c8b41af30a3d71410ac7f0234d. Spawn-cwd guard: `READY ambient=... branch=bug/confirm-row-narrow-wrap/HEL-2054`.

### What I verified (with evidence)

- **Diff, read in full** (`git diff dfe26be63...HEAD`): `ConfirmInline.tsx` wraps the two buttons in one
  `.ui-confirm-inline__actions` div (props, classes and aria-labels unchanged); `ConfirmInline.css` adds `flex-wrap: wrap`
  on the row, a non-shrinking, non-wrapping `__actions` inline-flex with `gap: var(--space-2)`, and `white-space: nowrap`
  on both buttons. Token use only (`--space-2`), no hardcoded values. Two GUARD tests labelled as guards, a new e2e,
  red-run.txt. No other source touched.
- **No caller breaks on the new DOM level.** `grep -rn ui-confirm-inline frontend/src e2e`: every external selector is a
  descendant selector (`RemovedPanelStackItem.css:14,46,51` `.ui-confirm-inline button`, the hel2010 spec's row selector,
  `querySelector(".ui-confirm-inline__cancel-btn")` in DatasetSchemaEditor/useDatasetRowGridDerived). No caller passes a
  `className`. 12 caller files confirmed by grep (AgentMemoryList renders it twice = 13 sites).
- **e2e, re-run by me in full** (servers via start-servers.sh, lane DB, `--workers=2`):
  `e2e/hel2054-confirm-row-narrow.spec.ts` + `e2e/hel2010-source-warning-spacing.spec.ts` -> `7 passed (1.0m)`; the
  HEL-2010 12 px confirm-row -> warning gap still prints `12` at phone light/dark.
- **Red is real**: red-run.txt shows the line-box assertion failing on unchanged code ("Save and re-read" / "Back to
  editing" 3 line boxes each), not only the wrapper-missing assertion. The spec measures line boxes via Range rects and
  page overflow via documentElement, and asserts the stack is non-vacuous (pair top below label top).
- **Jest** (`--maxWorkers=3`, ConfirmInline + all 12 caller suites + RemovedPanelStackItem): 25 suites / 237 tests pass.
  `npm run lint` (zero warnings) exit 0, `npm run typecheck` clean, prettier check clean on the changed files.
- **AC1 (390 px labels one line or deliberate stack) — met, observed live.** Reported caller at 390 px: row 63 px, page
  overflow 0, prompt on 2 lines, pair left-aligned under it on one line each.
  ref=/home/matt/Development/helio/.concertino/runs/HEL-2054/evidence/.concertino/scratch/HEL-2054/skeptic/01-390-dark.png
  ref=/home/matt/Development/helio/.concertino/runs/HEL-2054/evidence/.concertino/scratch/HEL-2054/skeptic/01-390-light.png
- **AC2 (every caller at 390, no desktop regression).** I re-measured live the reported caller at 1280 (25 px, single
  line, unchanged:
  ref=/home/matt/Development/helio/.concertino/runs/HEL-2054/evidence/.concertino/scratch/HEL-2054/skeptic/01-1280-light.png),
  the only caller whose desktop height changed (UpsertSourceConfig in the 297 px spine editor: before-table says the
  prompt was 3 lines, "Switch to replace" 3 lines, buttons not sharing a top; live now: both labels 1 line box, shared
  top 399, pair left edge == row left edge 610.27, pair top 399 >= label bottom 391 — a fix, not a regression:
  ref=/home/matt/Development/helio/.concertino/runs/HEL-2054/evidence/.concertino/scratch/HEL-2054/skeptic/10-1280-dark-scrolled.png
  ref=/home/matt/Development/helio/.concertino/runs/HEL-2054/evidence/.concertino/scratch/HEL-2054/skeptic/10-1280-light-scrolled.png),
  and the pipelines page row delete at 390
  (ref=/home/matt/Development/helio/.concertino/runs/HEL-2054/evidence/.concertino/scratch/HEL-2054/skeptic/03-390-dark.png).
  For the other sites I compared the executor's before/after tables (content values, not mtimes) and viewed its after
  screenshots for 02, 09, 12, 13: every 1280 row height is unchanged (25/28 px) except site 10; all 390 changes are the
  intended stack; `doc` overflow 0 everywhere; the unlabelled rows (04, 05, 07, 08, 09) are unchanged in height since
  the wrapper alone cannot wrap.
- **AC3 (both themes, desktop and 390, against DESIGN.md).** Checked live in light and dark at 390 and 1280 for the
  reported caller and the desktop-changed caller. DESIGN.md:401-405 requires phone-shaped layout (stacking a row) to be
  width-gated, not pointer-gated; intrinsic flex wrapping is driven by available width, so it complies, and it fixes the
  desktop-narrow-container case (site 10) a viewport query would have missed.
- **Design judgment.** The stacked layout is deliberate and readable: prompt in muted text, pair directly below at the
  row's left edge with the `--space-2` gap, which matches the sibling "Refresh source / Delete and re-upload" pair
  directly below it in the same panel (01 screenshots). It reads as one confirm unit, the error-toned confirm stays first,
  both themes keep the same contrast relationships. Desktop rows that fit stay inline and visually identical.

### Verdict: CONFIRM

### Non-blocking notes

- Site 10 (UpsertSourceConfig, desktop): the step editor (`.spine-body__editor`, `max-height: 45%`, `overflow: auto`)
  already clips its bottom; at 1280 x 800 the confirm buttons sit below the fold until the editor is scrolled (measured
  live: clientHeight 284 vs scrollHeight 319). This predates the change (the row was 55 px before, 63 now) and is the
  editor's own sizing, not this ticket's; a candidate follow-up only if the owner wants a pending confirm scrolled into
  view.
- The after-table's `sc` column for site 10 records horizontal overflow only (0), so it does not capture the vertical
  clipping above; C2 asks only for sideways overflow, so this is not a gate defect.
- Site 13 (EmptySchemaAffordance) at 390: the "Refresh source" button is vertically centred against a now two-line
  confirm block beside it. Readable, and better than before (3-line prompt, 17 px container overflow), but a
  top-aligned group would look tidier. Not a REFUTE.
- Evidence refs in the executor's tables nest under `evidence/.concertino/scratch/...` (persist-evidence preserves the
  source's relative path); they resolve and were read.
