## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed head: `436ac48e37cb686aa7fb058e68a9e2b8c849bb5c` (archive commit; parent `030e9beed`, the squash, whose single
parent is `bc6eafd4b` = origin/main). Review base resolved live with `resolve-review-base.sh`: `bc6eafd4b`, exit 0.
Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=bug/stale-output-settings-warm-copy/HEL-2172`.

### What I verified (with evidence)

**1. The squash dropped and added nothing versus the previously CONFIRMed head (`c9acf858d`, based on `9b00c2019`).**
- `git diff --name-only 9b00c2019 c9acf858d` vs `git diff --name-only bc6eafd4b 030e9beed`: identical except one extra
  file in the squash, `openspec/changes/drop-stale-warm-output-settings/skeptic-final-1.md` (the prior CONFIRM report,
  written after `c9acf858d`; expected).
- Blob-by-blob comparison (`git rev-parse c9acf858d:<f>` vs `030e9beed:<f>`) for every file in the branch's patch: all
  identical except three: `skeptic-final-1.md` (new, above), `files-modified.md` (reordered and expanded listing; no
  code), and `.claude/skills/helio-api-contract/SKILL.md`.
- `git diff c9acf858d 030e9beed -- SKILL.md` is exactly HEL-1588's `PATCH /api/panels/:id` line from main.
  `git diff bc6eafd4b 030e9beed -- SKILL.md` is exactly HEL-2172's one-line `GET /api/dashboard-changes` edit
  (`settingsUpdatedAt`, required). Both entries are present and intact: the merge is clean.

**2. Archive step artefacts (`436ac48e3`).**
- Pure renames of every change artefact into `openspec/changes/archive/2026-12-17-drop-stale-warm-output-settings/`
  (0-line diffs), `files-modified.md` deleted (31 lines). No other archive in `openspec/changes/archive/2026-12-1[5-7]-*`
  keeps a `files-modified.md` (each count 0), so dropping it matches repo convention. `openspec/changes/` has no
  leftover `drop-stale-warm-output-settings` dir.
- `openspec/specs/dashboard-tabs/spec.md`: the added requirement "A warm copy never restores an Output's old settings"
  and its five scenarios are byte-identical to the delta (`diff` of the requirement section: no output).
- `openspec/specs/dashboard-change-signals/spec.md`: the MODIFIED "Per-dashboard change times" requirement matches the
  delta (diff differs only by a trailing blank line from the sed range); the two new scenarios are added and no
  existing scenario was removed.
- Both canonical specs have real Purpose text; `grep TBD` on both: no hits. `npm run check:openspec`: "openspec/ is
  clean", exit 0.
- `tasks.md` leaves 1.6b and 1.7 unticked on purpose, each with a stated, accepted gap; I re-read them and none leaves an
  AC unproven (see 3).

**3. Acceptance criteria (Linear HEL-2172 read live; matches `ticket.md`).**
- *Steps show the new settings on first load* (and the corrected in-app case): `warmRestore.ts` seeds metadata only when
  `isMetaCurrent` (`warmValidity.ts`, `knownSettingsAt` = max of signal `settingsUpdatedAt` and this tab's registry);
  `isWindowFresh` also drops windows captured before a known settings save; `updateOutput` records the save and writes
  through (`outputSettingsSaved.ts`). e2e `hel2172-warm-output-settings-this-tab.spec.ts` (address load + reload, in-app
  open with and without reload): pass in my run.
- *Another tab / another person / an agent*: backend now reports `settingsUpdatedAt` from `outputs.updated_at`. I
  confirmed independently that the only writers of `outputs.updated_at` are settings saves
  (`OutputRepository.scala:244-245` name/config update; `PipelineDraftWrites.scala:231` draft save) and nothing in the
  run path, so a run never moves it. Patch-set apply/undo record per id or a floor (`recordPatchSetOutputSettings.ts`).
  e2e `-elsewhere.spec.ts` (second tab, editor grantee, agent patch set) and `-draft.spec.ts`: pass in my run.
- *Unchanged dashboard still opens from its stored copy*: e2e this-tab:69 asserts no panel-list and no Output metadata
  request; pass. `hel1392-remount-staleness.spec.ts` also passes.
- *A test fails without the fix*: committed raw red runs `red-e2e-this-tab.txt` (3 failed), `red-e2e-elsewhere.txt`
  (3 failed), `red-e2e-draft.txt` (2 failed), `red-backend-at-01b9e1da6.txt` (5 fail, `key not found:
  settingsUpdatedAt`), `red-jest.txt`. The test files are blob-identical to those the prior skeptic reviewed.

**4. Gates I re-ran myself on this head.**
- Jest (`npm --prefix frontend test`, 3 workers) for `warmOutputSettings|outputMetaCache|localOutputSettings|
  outputSettingsWrites|refreshChangeSignals|tabs/warm/`: **22 suites, 188 tests passed**.
- Backend on the lane DB (`DATABASE_URL` exported in the same command): `nice -n 19 sbt -J-Xmx3g "testOnly
  ...DashboardChangesRoutesSpec"`: **Tests: succeeded 17, failed 0** (includes "GET /api/dashboard-changes
  settingsUpdatedAt (HEL-2172)").
- Running app: `start-servers.sh` with lane `DATABASE_URL` in the same command, `assert-phase servers` → `PASS
  servers`. Playwright (2 workers, DEV_PORT 7604) on the three hel2172 specs plus hel1392: **11 passed (2.0m)**;
  throwaway users cleaned up (12 deleted). Servers stopped: `STOPPED ports=7604,10511`.
- `eslint --max-warnings=0` on every changed frontend and e2e file: exit 0. `npm run typecheck`: exit 0. `prettier
  --check` on changed code, schema, specs and SKILL.md: clean. `npm run check:schemas`: exit 0.
- File lengths: largest changed source file `outputService.ts` 289 lines; no file past ~400; `dashboardsSlice.ts`,
  `panelsLifecycleCases.ts`, `usePanelUpdatesFlush.ts` untouched.

**5. UI / design judgment.** No component, style, token or layout file changed (diff is services, caches, warm rules,
backend, schema, tests, docs). The visible effect is that the correct, existing card content renders; there is no new
surface to judge against DESIGN.md. Behaviour in the running app is covered by the e2e run above.

No mtime-ordering evidence was relied on; every claim above rests on content diffs, blob ids, or fresh runner output.

### Verdict: CONFIRM

### Non-blocking notes
- `evaluation-3.md` is untracked in the archive dir (per the orchestrator); it should be committed or deliberately left
  out before merge, so the archive's report set is complete.
- The prior round's notes still stand (draft-save write-through skips `normalizeOutput`; the `refreshListsForEdits`
  floor over-drops on Output creates; in-app pickup of other-tab saves is bounded by the 2-minute/visibility refresh,
  as the spec states).
