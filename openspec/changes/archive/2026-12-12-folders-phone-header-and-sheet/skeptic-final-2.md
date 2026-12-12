## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD `1a9e7ad00e1e4a9eda4ef95155e17d41460a7c49`. The diff base was resolved live with
`resolve-review-base.sh`: `b5380d7c1` (origin/main). The spawn-cwd guard returned READY. Lane constraints were obeyed:
- lane DB helio_hel2078, exported in the same command as start-servers.sh, Playwright and jest;
- `npm ci` was run first; Playwright used 2 workers; test runs had no pipes or redirects;
- no .env file was opened;
- the MCP browser was on port 7510 with no dialog open.

My two throwaway users were deleted by exact id with buildUserDeleteSql, and a follow-up count returned 0. Servers were
stopped with stop-servers.sh (`STOPPED ports=7510,10417`).

### What I verified (with evidence)

**Gates, run fresh on HEAD**
- e2e, 72/72 passed (2 workers). The run covered every hel2078 spec (move-picker-pinned, deeplink-pipelines-list,
  phone-sheet-folders, desktop-unchanged, overview-widths, folder-header-pinned), plus hel1668-phone-sheet and
  hel2077-shared-pipeline-lists.
- jest on the changed areas, 16 suites / 156 tests passed.
- `npm run lint`, `typecheck` and `format:check` are clean.

**Original ACs**
- **AC1, header and menu reachable at 390 px with no sideways scroll:**
  - Overview-widths probes show page overflow doc=0 main=0 at 390/700/768/1100/1280 in both themes.
  - The folder-header-pinned spec is green on sources, pipelines and connectors.
  - Tap targets: hit-region bisection in the same spec is green.
- **AC2, phone sheet grouped by folder:**
  - Phone-sheet-folders spec is green.
  - I checked it by hand at 390 px: a cold deep link to `/pipelines/:id` shows the sheet grouped "Finance (1) / Unfiled
    (2)" with "Shared pipe · Shared".
  - Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-2078/evidence/.concertino/scratch/HEL-2078/skeptic2-deeplink-390-light.png`.
- **Grantee scoping:**
  - My own fixture: the owner (user B) filed the shared pipeline into a folder named "OwnerSecretFolder".
  - The grantee's (user A's) phone sheet and 1280 side list show only A's own "Finance" folder. The shared pipeline is
    under Unfiled, and "OwnerSecretFolder" does not appear.
  - Evidence: the 390 screenshot above and `.../skeptic2-deeplink-1280.png`.
- **AC3, red first:** see the red-first section below.

**Fold-in 1: Move to picker pinned, 44x44 floor**
- Markup: `FolderedTableBodies.tsx:64-88` wraps the picker row and the item move-error row in
  `folder-table__header-cell > .folder-table__pin--extra`.
- At 390 px, live, on `/sources` with the table scrolled to scrollLeft 498:
  - The options are Finance 61.7x44, Q1 44x44, Unfiled 57.2x44 and Cancel 50.7x44.
  - They span x 40..265, inside the scroller (24..366) and the viewport. Document overflow is 0.
  - Screenshots: `.../skeptic2-sources-picker-390-light.png` and `.../skeptic2-sources-picker-390-dark.png`. Light and
    dark match.
- The e2e probes give the same result for pipelines and connectors in both themes, with filing working.
- The thin shade at the picker row's left edge is the existing scroll-edge `inset` box-shadow on
  `.source-list-table__scroll` (`SourceListTable.css:120`). It shows through the transparent picker row. It is not
  something this change added.

**1280 px unchanged on /sources, both themes, both densities**
- Light comfortable, measured live: the picker group is at x=336 with size 912x56. Options are 25 px tall, so the 44 px
  rule is correctly gated off for a fine pointer.
- Dark compact: the group top sits 4.5 px into its row, which is the compact `--density-row-pad-y` plus the collapsed
  border.
- This equals the old markup by construction: the old `.source-list-table td` padding was `--density-row-pad-y` /
  `--space-2`, and the new pin padding is the same through the `--folder-pin-extra-pad-*` and `--folder-pin-pad-x`
  variables.
- The e2e 1280 inset guard and the desktop-unchanged spec are green.
- Screenshots: `.../skeptic2-sources-picker-1280-light-comfortable.png` and
  `.../skeptic2-sources-picker-1280-dark-compact.png`. I saw no visual divergence from sibling tables.

**Fold-in 2 / HEL-2095**
- **Desktop, cold fresh page, my own check:** a full navigation at 1280 px to `/pipelines/:id` makes exactly one
  `GET /api/pipelines?include=shared`. The side list shows Revenue (under Finance), Shared pipe with its SHARED pill, and
  Ops.
- `ResourceContextList.tsx` is not in the diff, so base behaves the same. The desktop half does not reproduce.
- The e2e 1280 guard passed on pre-fix code too, per the red txt and evaluation-3. It is correctly labelled a guard.
- **390 px, cold fresh page, my own check:** exactly one list request, and the sheet lists owned and shared pipelines.
  It does not say "Build your first pipeline".
- **No duplicate fetch:** the hook gates on `status === "idle"`, and `fetchPipelines` carries its own `condition` guard
  against `loading`/`succeeded` (`pipelinesThunks.ts:79-82`). Even when PipelinesPage's unconditional dispatch and the
  hook's dispatch fire in the same commit, only one request is issued.
- The phone sheet trigger exists only at ≤768 px (`CommandBar.tsx`, `useIsPhoneShell`), so gating the hook on phone
  width covers every width where the sheet can be opened.

**Red-first, both rounds**
- **Fold-ins:** commit `2a5ab5484` touches only e2e and openspec files. It is the parent of the implementation
  `1a9e7ad00`; this is commit-graph evidence, not timestamps. `red-run-fold-ins-before-implementation.txt` records 7
  failures with concrete values: Raw left edge at -458/-360/-494, and 0 list requests at 390 with the sheet showing
  "Build your first pipeline". evaluation-3 reproduced 7 failed / 4 passed on a served `2a5ab5484`.
- **Round 1:** the red txt was committed with the implementation (`10e32a9b9`) because the pre-commit hook refused a red
  commit, which C12 allows.
  - Its evidence is content values (-47, 758, 892, and a bisected hit height of 26.5).
  - evaluation-1 dated the red run by the `startTime` field inside the Playwright JSON reporter file. That is a value in
    the file's content, not file mtimes.
  - No report disclosed unsound evidence-directory mtimes, so there is no gate defect to record.
  - The PR must state that the hook refused the round-1 red commit.

**HEL-2079 and HEL-2097**
- HEL-2079: the diff of `.ts`/`.tsx` sources adds and removes no focus, autoFocus or tabIndex code. Live, focus stays on
  the "Move to" trigger after opening, as on base. No effect.
- HEL-2097 baseline, design.md:124-127, checked against the live app:
  - The three overview-table pickers now open on screen at 390 px. They sit in a pinned row directly below the item's
    row, left-aligned to the scroller, not beside the trigger, which is about 200 px to the right.
  - The picker does not name the item being moved: there is a visible "Move to" label, and the item name is only in the
    aria-label.
  - Side-list pickers are unchanged.
- That statement is accurate, and this change makes HEL-2097 better, not worse. HEL-2097's ACs ("next to its trigger,
  or a sheet that names the item") remain unmet, as intended.

**Can the PR claim HEL-2095 fully covered?** Yes, with stated wording. Its three ACs are:
1. The deep-link sheet lists the same pipelines, shared ones included: met at 390 px, and already true at desktop.
2. A red-first test fails on current code: the 390 px test does.
3. A running-app check at desktop and 390 px: done, by both the evaluator and me.

The PR must say that the desktop half did not reproduce, so its 1280 px test is a guard, not a red test. It must also
state the known limit: a failed list load is not retried by the hook.

### Verdict: CONFIRM

### Non-blocking notes
- **D11 uses painted 44x44 boxes (`min-width`/`min-height` on the option and Cancel buttons).** This conflicts with
  DESIGN.md §3, "Do not reintroduce `min-height: 44px` on a button". The choice was deliberate:
  - The owner ruled a 44x44 floor.
  - design.md D11 records the trade-off (wrapping-row expander tiling), and the design gate confirmed it.
  - The codebase has precedent, for example `PanelDetailModal.mobile.css` `.panel-detail-modal__type-option`.

  Visually, the transient option strip does not dominate the row (see the 390 screenshots). If HEL-2097 reworks this
  picker, it should consider an `::after` expander with a touch-gated gap.
- Add `expect(listRequests).toHaveLength(1)` to the 390 deep-link e2e spec to lock the no-duplicate property that
  `condition` currently guarantees. evaluation-3 suggested the same.
- `evaluation-3.md` is untracked in the worktree (`git status`). The orchestrator should commit it with the delivery
  artifacts.
