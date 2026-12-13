## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `0d5d1d84e999b295d9002ac5e0f8743f3f8eaebf` against the live-resolved base `ca6cec4d31a671391847ea9546cf250dfe2cc33a`
(`resolve-review-base.sh`, exit 0). Two commits: red probe evidence first (`ec2e6dd2f`), then the change (`0d5d1d84e`).
Code diff: `e2e/hel1260-orphan-owner-repair.spec.ts` (+5/-2), `e2e/support/panelGridReady.ts` (JSDoc only).

### Phase 1: Spec Review — PASS
- AC1 (per-spec decision, switch where the skeleton can be measured): decided per read site from probe evidence in
  `decisions.md`. hel1260 site (b) (UI-create, `:169` count then `:37` read) changed; hel1260 sites (a)/(c) and hel1028
  left unchanged with reasons. I reproduced every verdict (below).
- AC2 (JSDoc caveat on the live-grid locators): present on `LIVE_GRID_ITEMS` and `LIVE_GRID`
  (`e2e/support/panelGridReady.ts:10-27`).
- AC3 (`--repeat-each=10`, 2 workers, per changed spec): executor's `repeat-each-hel1260.txt` shows 40 passed; my own
  run of `--repeat-each=3 --workers=2` gave 12 passed.
- Driver brief: per-spec reasoning recorded; sweep in `sweep.md`; red made deterministic with HEL-2064's hold, as asked.
- No silent AC reinterpretation, no scope creep (no frontend/backend/schema change), all tasks checked and consistent.
- Standing constraint C1 honored: site (b) is decided by a probe gating the first panels GET after the `POST /api/panels`
  response (order-keyed), and the red evidence is the probe's failing `closest(".crossfade__skeleton")` soft assertions,
  not a claim that the spec itself went red (`decisions.md` says so explicitly).

### Phase 2: Code Review — PASS
Gates, run fresh by me in the worktree (after `nice -n 19 npm ci` in `frontend/`):
- `npm run lint` (eslint, zero warnings): pass.
- `npm run format:check`: pass.
- `npm --prefix frontend run typecheck`: pass; `npx tsc --noEmit -p e2e/tsconfig.json`: pass.
- Jest / frontend build: not triggered (no `frontend/**` or `backend/**` file changed).

Independent e2e re-verification (lane DB `helio_hel2068`, JDBC form exported in the same command as `start-servers.sh` and
every Playwright run; `e2e/support/db.cjs` strips `jdbc:` and reads `DATABASE_URL`/`DB_USER` from the environment first,
so cleanup hit the lane DB; servers restarted by me to be sure of the DB, then stopped via `stop-servers.sh`):
- `e2e/hel1260-orphan-owner-repair.spec.ts --repeat-each=3 --workers=2`: 12 passed.
- `e2e/hel1028-layout-undo-redo-visual-revert.spec.ts --workers=2`: 13 passed.
- Hold probe reconstructed from `.concertino/scratch/HEL-2068/hel2068-probe.spec.ts.txt` (copied into `e2e/`, run,
  deleted; `git status --untracked-files=all` clean afterwards). Results match the committed evidence line for line:
  - orphan navigation: bare `.first()` inside skeleton = true, but `waitForPanelGrid` TIMED_OUT, Loading panels = 1, so
    the spec's reads at `:121/:125` cannot run on the skeleton. Warm reload: no skeleton mounted, wait RESOLVED.
  - site (b) RED (pre-change locator logic): gated post-create GET, bare count 1 and that element IS the skeleton stub;
    after release under the hold, bare count 2 and `.first()` IS the stub. Both soft assertions failed as designed.
  - site (b) GREEN (new logic): `waitForPanelGrid` TIMED_OUT while gated and while held (Loading panels = 1);
    `LIVE_GRID_ITEMS.first()` outside the skeleton with box `{x:328,y:121,width:515,height:308}`.
  - hel1028: bare `:74` anchor satisfied by the skeleton alone, but `Loading panels -> 0` TIMED_OUT under the hold, so
    `openDashboard` cannot return while the skeleton is mounted.

Code checks:
- `:169` -> `waitForPanelGrid(page, 1)` is the edit that closes the window (live anchor + skeleton unmounted); the
  `settledGridItemBox` switch is belt-and-braces. Both reuse existing helpers; no new abstraction. Comments are short and
  accurate.
- JSDoc wording checked against `frontend/src/shared/ui/Crossfade.tsx:96-115`: the content layer is
  `.crossfade__layer` without `.crossfade__skeleton`, the skeleton layer precedes it, and `RouteSuspense`
  (`SuspenseFallback.tsx:49`) really is a non-skeleton `Crossfade` that wraps other routes (not `/dashboards/:id`,
  `AppRoutes.tsx:122`). An ancestor content layer would match the inner skeleton's items through the descendant
  combinator, and `waitForPanelGrid`'s step 2 (`getByLabel`, unscoped) remains the backstop. `PanelContent`'s crossfade is
  a descendant. Accurate.
- File lengths: `hel1260` 192 lines, `panelGridReady.ts` 78 lines (well under ~400).
- No dead code, no probe file in the tree, no `.env` touched, CONTRIBUTING rules respected.

### Phase 3: UI Review — N/A
No trigger path changed (`frontend/**`, `ApiRoutes.scala`, `schemas/**`, `openspec/specs/**`). The e2e runs above stand in
as behavioural evidence for this test-only change.

### Overall: PASS

### Change Requests
none

### Non-blocking Suggestions
- `sweep.md` is honest on everything it lists (I checked the gate in `panelListGates.ts:53-58`: the skeleton re-mounts
  only while `items` do not match the dashboard), but it omits two bare counts: `e2e/hel1457-stale-tab-layout-save.spec.ts:84`
  and `:186` (`toHaveCount(2)` after a 409 refetch). Both run with `items` already non-empty for the dashboard, so by the
  sweep's own rule they are safe; listing them under "Safe" (as `hel1230:108` is) would make the sweep exhaustive.
- `probe-red.txt` is an annotated transcription, not raw output (the `dbg` lines drop the `"hold"` field and the
  `after-release` lines, and carry inline `<-`/parenthetical notes). The substance matches my independent rerun, but raw
  output with notes kept outside it would be self-authenticating.
