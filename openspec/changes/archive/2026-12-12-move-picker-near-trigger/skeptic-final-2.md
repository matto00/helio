## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD `1098033fe53ec639607d3deefd375fd3f43d4fcc`, the merge of origin/main that brings in HEL-2094 and the
lucide-react bump. I resolved the review base live with `resolve-review-base.sh`: it is `e2d6bd2e1`. Setup for this
round:

- lane DB `helio_hel2097`, exported in the same command as each server start, Playwright run and jest run;
- dev server on 7529, backend on 10436;
- `cd frontend && nice -n 19 npm ci` run first;
- servers started with `start-servers.sh` (`assert-phase servers` PASS) and stopped with `stop-servers.sh`
  (`STOPPED ports=7529,10436`).

### What I verified (with evidence)

- **Spawn guard.** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=bug/move-picker-near-trigger/HEL-2097`.
- **e2e at the merged HEAD.** All runs used 2 workers, `nice -n 19` and the lane DB. I ran them myself:
  - Batch A:
    - `hel2078-deeplink-pipelines-list` (the owner's exactly-1 assertion, run again after HEL-2094 added its fetches);
    - `hel2097-move-picker-sheet-states`;
    - `hel2094-shared-pipelines-palette-recents`.
    - Result: **10 passed**. The deep-link `toHaveLength(1)` holds at 390 and 1280 px, so HEL-2094's palette and recents fetches add no pipeline-list request.
  - Batch B: `hel2097-move-picker-{sheet,hit-areas,desktop}`, all six `hel2078-*` files and both `hel2079-*` files. Result: **120 passed** (5.4 m).
  - Batch C:
    - `hel1605-row-delete-confirm`;
    - both `hel2035-*` files;
    - `hel1574-shell-rail-rail-and-list`;
    - all six `state-surface-contrast-guard-*` files.
    - Result: **79 passed** (6.6 m).
  - In total, all 16 named spec files passed, plus the 4 hel2097 spec files, which use the `hel2097MovePicker.ts` helper. Teardown deleted every recorded throwaway user.
- **Static gates.**
  - frontend `npm run lint` exit 0, `npm run typecheck` exit 0.
  - Prettier check on the hel2097 specs, the helper and `MovePicker.css`: clean.
  - Focused jest (`MovePicker|FolderedTable|BottomSheet|DashboardList.folders`): 9 suites, 81 tests, all pass.
- **CR1 from round 1 (option hover visible in the sheet).** Resolved. In `MovePicker.css`, the rule inside `@media (hover: hover)` paints:
  - `--app-surface-soft` in light;
  - `--app-surface-strong` through a `:root[data-theme="dark"]` override.
  
  The rung matches DESIGN.md §3 for an `--app-surface` backdrop. Measured in my own e2e run (`S|` lines):
  - light: `rgb(239,236,230)` on `rgb(253,252,250)` = **1.150**, was 1.025;
  - dark: `rgb(38,35,32)` on `rgb(26,24,22)` = **1.133**;
  - both are at or above `CONTRAST_THRESHOLD`.
  
  I checked it separately in the shared MCP browser on 7529:
  - sources, light: "Finance" hovered = `rgb(239,236,230)` with `(hover: hover)` true;
  - pipelines, dark: "Q1" visibly filled;
  - connectors, light: "Archive" visibly filled.
  
  Red proof is in `green-run.txt`: light measured 1.025 before the CSS.
- **CR2 from round 1 (Cancel's §5 Secondary hover).** Resolved. Measured while hovered, after the transition settled:
  - light: fill `rgb(239,236,230)`, ratio 1.150; border `rgba(33,29,25,0.2)` (strong), up from 0.11; text full `rgb(33,29,25)`;
  - dark: fill `rgb(38,35,32)`, ratio 1.133; border 0.18, up from 0.09; text full.
  
  In the MCP browser the hover clears when the pointer leaves: Cancel reads `rgba(0,0,0,0)` with the 0.11 border after
  moving to "Finance" and waiting 500 ms. Red proof: ratio 1.000 in both themes before the change (`green-run.txt`).
- **CR3 from round 1 (Cancel told apart from the disabled option at rest).** Resolved. At rest, Cancel has:
  - opacity 1, against 0.5 on "Unfiled";
  - full text, where it was muted before;
  - `--weight-medium` (500), against 400;
  - a `--space-3` margin on top of the 8 px group gap: top 788 vs Unfiled 724, a 64 px step, where option rows step 52 px.
  
  In the 390 px screenshots below, Cancel reads as a separate, live control. "Unfiled" reads as the dimmed current
  location.

  The executor says the at-rest assertions were not individually red-proven. That matters little here, for three reasons:
  1. Each one would have been red against the round-1 CSS, which round 1 measured: muted text `rgb(170,164,156)` against the full option colour, so the colour equality fails; 0 margin, so the step was 44 + 8 = 52, not > 56, and the gap assertion fails.
  2. They are guards on static values, not proofs of a behaviour fix.
  3. The visual outcome is confirmed directly in the screenshots.
- **Acceptance criteria (ticket.md), traced again at this HEAD.**
  - AC 1: at 390 px every table picker is a `BottomSheet fit` titled "Move <item> to" (`MovePicker.tsx` `BottomSheet ... title={`Move ${itemName} to`}`). I saw it on sources (long name, title wraps), pipelines ("Move Ops pipeline to") and connectors ("Move Github conn to"), in both themes. The sheet spec (14 tests) passed.
  - AC 2: desktop is unchanged. `hel2097-move-picker-desktop` (6 tests, both themes, baseline rects) and `hel2078-desktop-unchanged` passed. At 1280 the pipelines table shows the in-place "Move to" chip row under the row, with no dialog. All new CSS in this round sits inside `@media (max-width: 768px)`.
  - AC 3 (red first): `red-run.txt` was committed in `198f7e1e6`, before the implementation in `ecaba4fd8`. This round's red is recorded in `green-run.txt`.
  - AC 4 / HEL-2079: both hel2079 files passed. The sheet's first-option focus is still a passive effect. `document.activeElement` was "Raw" right after the sheet opened in the live app.
  - Owner item 1 (hit areas): the hit-areas spec and `FolderedTablePicker.css.test.ts` pass. The H| log shows 44 px hit areas over 25 px painted chips.
  - Owner item 2 (deep-link exactly 1): passes after the HEL-2094 merge (see above).
  - Owner item 3 (no-folder geometry at 375 and 390): `hel2078-overview-widths` and `hel1605-row-delete-confirm` pass.
- **Visual judgment, 390 px, light and dark, all three tables (running app, shared MCP browser on 7529 only).** All screenshots are persisted:
  - sources, light, at rest: `/home/matt/Development/helio/.concertino/runs/HEL-2097/evidence/.concertino/scratch/HEL-2097/skeptic2-sources-light-390.png`
  - sources, light, Cancel hover: `/home/matt/Development/helio/.concertino/runs/HEL-2097/evidence/.concertino/scratch/HEL-2097/skeptic2-sources-light-390-cancel-hover.png`
  - pipelines, dark, option hover: `/home/matt/Development/helio/.concertino/runs/HEL-2097/evidence/.concertino/scratch/HEL-2097/skeptic2-pipelines-dark-390-q1-hover.png`
  - connectors, dark, Cancel hover: `/home/matt/Development/helio/.concertino/runs/HEL-2097/evidence/.concertino/scratch/HEL-2097/skeptic2-connectors-dark-390-cancel-hover.png`
  - connectors, light, option hover: `/home/matt/Development/helio/.concertino/runs/HEL-2097/evidence/.concertino/scratch/HEL-2097/skeptic2-connectors-light-390-archive-hover.png`
  - desktop, 1280, pipelines, light, in place: `/home/matt/Development/helio/.concertino/runs/HEL-2097/evidence/.concertino/scratch/HEL-2097/skeptic2-pipelines-light-1280-inplace.png`
  - spec evidence from my run: `/home/matt/Development/helio/.concertino/runs/HEL-2097/evidence/e2e-evidence/HEL-2097/after-sheet-cancel-{light,dark}-390.png`
  
  Judged against DESIGN.md:
  - It uses the shared BottomSheet: grab handle, X, opaque surface and scrim.
  - Rows are 44 px with token-only colours, and spacing follows `--space-*`.
  - Hover is visible in both themes.
  - The three tables look the same as each other.
  - Light and dark look the same apart from their colours.
  
  I found no off-pattern UI. The throwaway user `de46bab2-8e2c-4d91-93f2-60af45179cee` was deleted by exact id and email
  through `deleteUsersAndFolders` (which calls `buildUserDeleteSql`). 0 rows remain.
- **Evidence soundness.** Every claim above rests on computed styles, rects and test output read in this session. None depends on mtime or directory ordering.

### Verdict: CONFIRM

### Non-blocking notes

- In `hel2097-move-picker-sheet-states.spec.ts`, the "at rest" Cancel read is taken right after `page.mouse.move(5, 5)`, with no wait for the transition. The logged `cancelAtRest.bg` is still the hover fill, and the persisted spec screenshot shows Cancel hovered. The assertions only check opacity, colour and top, so they stay correct. But the screenshot named `after-sheet-cancel-*` shows the hover state, not the at-rest state. A `waitForTimeout(400)` after the move, matching the one before the hover read, would make that evidence show what its name says.
- No `evaluation-3.md` exists for the d7e285fc0 cycle. This report re-ran the gates and the full regression set itself, so that gap does not change the verdict. The orchestrator may still want the evaluator's record for the audit chain.
- The known edge, a mid-open viewport crossing at 768 px, is still recorded in design.md and acceptable.
