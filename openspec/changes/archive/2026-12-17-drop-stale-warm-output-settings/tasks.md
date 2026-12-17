## Standing Constraints

- [C1] Red first: every new test is run and its raw runner stdout committed as .txt BEFORE any implementation code.
- [C2] Do not edit panelsLifecycleCases.ts, usePanelUpdatesFlush.ts (HEL-2171) or assistant surfaces (HEL-1875).
- [C3] No Flyway migration; if one becomes necessary, use V163+ only after checking origin/main, and escalate first.

### Tests — reproduce and red first (C12; this group runs before Backend/Frontend by driver rule)

- [x] 1.1 Run `cd frontend && nice -n 19 npm ci` in the worktree; create lane DB helio_hel2172
- [x] 1.2 Reproduce on current main in the running app (start-servers.sh with lane DATABASE_URL): address-bar load AND in-app open of A after an Output chart-note save; record what each shows. Recorded: on main, after an ordinary Output save (chart note "Old note" edited in the pipeline page Output editor), an address-bar load of A shows "Old note" and a reload still does; an in-app open of A shows "Old note" too; the same holds for a save from another tab, from another person (editor grant) and from an agent patch-set apply. An unchanged dashboard reloads with no panel-list or Output-metadata request.
- [x] 1.3 Probe and record the in-app root cause. Recorded: after the save the chart Output's cache entry was at the CURRENT generation but held the old note, with no `GET /api/outputs/<id>` issued. `applyWarmEntry` re-seeded the stored (old) owner metadata with `seedOutputMeta`, which stamps the current generation and makes it servable. `updateOutput`'s `invalidateOutput` bump only protected a memory-held entry. No Output-update entry exists in `OWN_WRITE_SOURCES`.
- [x] 1.4 Trace every backend writer of `outputs.name/config` to every client service function that can trigger it. Backend writers: `OutputRepository.scala` update (ordinary PATCH and patch-set apply) and `PipelineDraftWrites.updateOutputs` (draft save); all bump `updated_at` (D6, confirmed by the backend spec). Client: `outputService.updateOutput` (thunks and `tableRendererPersistence.ts`) -> per-id, write-through (D4.1); `draftSaveService.saveDraft` -> per-id from `response.saved.definition.outputs`, whose Outputs carry `updatedAt` on the wire (D4.2); `patchSetService.applyPatchSet` -> per-id when the outcome's `resultingState` carries `id` and `updatedAt`, else floor (D4.3); `patchSetService.undoPatchSet` incl. `usePipelineDraftUndo.ts` -> a draft Undo answers `[{"status":"restored"}]` with NO `resultingState`, so in production it always takes the FLOOR branch (per-id applies only to an undo whose outcome carries state); `refreshListsForEdits` "all" and Output edits -> floor (D4.4); `proposalService`/`pipelineProposalService` apply paths are create-only, so no floor (design-5 note 2). Patch-set APPLY outcomes carry `resultingState` with `updatedAt` per edit; undo outcomes from the draft Undo do not.
- [x] 1.5 Backend red: DashboardChanges spec asserting per-output `settingsUpdatedAt` (owner and dashboard-only grantee), advanced by the ordinary update and the apply-proposal path, `contentUpdatedAt` unchanged. Red: `red-backend-at-01b9e1da6.txt` (a byte copy of the complete runner stdout of a re-run at the red commit 01b9e1da6 in a detached worktree; 12 pass, 5 fail with `key not found: settingsUpdatedAt`).
- [x] 1.6 Jest red, D2/D3: metadata rule and window rule both vs `knownSettingsAt` (signal and local registry), both scopes, applyWarmEntry AND restoreFromMemory, window dropped before the restamp; D3a evicts an older held entry (owner `updatedAt`; scoped `fetchedAt` at read START; read in flight across a save); D3a does not refetch mounted cards; D3b seed never overwrites a newer entry
- [ ] 1.6b Jest red, D4 per service: updateOutput (write-through via registered hook, `perOutput`); draft save (from `response.saved.definition.outputs`, also resolving after hook unmount, with an unrestored stored copy whose Outputs are unregistered); patch-set apply/undo incl. draft Undo after unmount; proposal applies and `refreshListsForEdits` floor; registry cleared on session reset; unchanged dashboard restores with no request. Done: updateOutput write-through and registry, saveDraft per Output from the response (no hook mounted, so it resolves independent of any unmount), patch-set apply and undo per-id and floor, `refreshListsForEdits` floor, registry cleared on session reset, unchanged dashboard restores with no request (e2e). NOT done as separate jest cases: a stored copy whose Outputs are unregistered (the registry is keyed by the response's own Output ids, never a pipeline registry, so no case differs), a draft Undo after the page unmounted (the Undo call lives in the service), and proposal apply paths (create-only, no floor).
- [ ] 1.7 Playwright red (new specs, per-test users, real `page.reload()`, refresh forced by reload, or by exactly one visibility change more than 30 s after the last automatic refresh via a controlled clock/test hook, never by sleep): this-tab save + address load + reload; this-tab save + in-app open (incl. a metric Output, after a reload so the other tab restores from its stored copy); second-tab save; another-user (editor grant) save; agent apply-proposal save; pipeline draft save and draft Undo; copy-captured-after-save case; unchanged dashboard opens with no panel-list or metadata request. Done in `e2e/hel2172-warm-output-settings-this-tab.spec.ts`, `-elsewhere.spec.ts` and `-draft.spec.ts` (pipeline draft save, then draft Undo, each followed by an in-app open with no reload; red on main in `red-e2e-draft.txt`). The reload forces the refresh; the visibility-change option was not used (D5 allows a real reload). NOT done in Playwright: the copy-captured-after-save case (jest only: `warmOutputSettings.test.ts` "metadata saved after the copy's window was captured"). Known limit of the draft Undo case: it is red on main and green now, but it is not sensitive to the Undo floor (removing the floor lines left it green) because `undoPatchSet`'s `invalidateAll()` already forces the in-session metadata re-read; the floor is only decisive when a stored copy is re-seeded after an Undo, and that is covered by the jest D4.3 floor cases (mutation M8b).
- Orchestrator plan acceptance (evaluation-2, PASS): 1.6b and 1.7 stay unticked on purpose. The gaps named in
  them (copy-captured-after-save in jest only; the Undo floor guarded by jest M8b only; reload used instead of the
  visibility refresh; the listed jest sub-cases not separate) are accepted: they block no acceptance criterion.
- [x] 1.8 Commit the raw red outputs as .txt in the change dir

### Backend

- [x] 2.1 Add `settingsUpdatedAt` to `DashboardOutputChange`; select `updated_at` inside the DISTINCT subquery of `DashboardChangesRepository.dataQuery`
- [x] 2.2 Amend the repository class doc's "No other column is read" rationale and the inline comment at lines 57-60 (D1)
- [x] 2.3 Write `settingsUpdatedAt` in `DashboardChangesProtocol`; update `schemas/dashboards/dashboard-change-output.schema.json`
- [x] 2.4 If any Output-settings writer from 1.5 does not bump `outputs.updated_at`, fix it. Not needed: every writer bumps it.
- [x] 2.5 Update `.claude/skills/helio-api-contract/SKILL.md` for the new field

### Frontend

- [x] 3.1 Add optional `settingsUpdatedAt` to `DashboardChange.outputs` in `tabTypes.ts`
- [x] 3.2 Add the dependency-free `localOutputSettings` registry (`perOutput`, floor `allAt`, session-reset coverage) and `knownSettingsAt`
- [x] 3.3 Add the two D2 rules to `warmValidity.ts` (metadata vs `meta.updatedAt`, window vs `window.capturedAt`, both via `knownSettingsAt`)
- [x] 3.4 Apply the metadata rule in `applyWarmEntry`; apply the window rule in `applyWarmEntry` (before the restamp) and `restoreFromMemory` (both scopes)
- [x] 3.5 `outputMetaCache`: record `fetchedAt` at read start for scoped entries; evict entries older than signals on signal arrival (next-read only); `seedOutputMeta` never overwrites a newer entry (D3)
- [x] 3.6 D4.1 `updateOutput`: registered write-through hook + `perOutput = response.updatedAt` (the hook is registered through the dependency-free `outputSettingsSaved.ts` so the cache and service do not import each other)
- [x] 3.7 D4.2 `draftSaveService`: write through and record each `response.saved.definition.outputs` entry
- [x] 3.8 D4.3 `patchSetService.applyPatchSet`/`undoPatchSet`: per-id when the response names them, else floor after resolve
- [x] 3.9 D4.4 `refreshListsForEdits.ts`: floor; proposal services intentionally untouched (create-only, design-5 note 2)
- [x] 3.10 Keep every touched file under ~400 lines (split in this PR if not). Largest touched source file: `outputMetaCache.ts` at 264 lines.

### Tests — green

- [x] 4.1 Re-run 1.5-1.7 green; run full spec files touched. Backend `DashboardChangesRoutesSpec` 17/17, full frontend jest green, the three new Playwright specs green, and `hel1392-remount-staleness.spec.ts` green in both themes after its expectation changed (cycle 2).
- [x] 4.2 Mutation: see `mutation-evidence.md`
- [x] 4.3 Verify in the running app (StrictMode on): address load, reload, in-app open, unchanged dashboard warm. Done through the Playwright specs against the running app on the lane ports.
- [x] 4.4 Lint, typecheck, format, schema-drift, openspec validate; stop servers with stop-servers.sh; drop nothing shared. Root `npm run lint` fails ONLY on 24 errors in the gitignored rendered `scripts/concertino/**/*.cjs` (the same on main); `npx eslint --max-warnings=0` on every changed file is clean, and every other pre-commit step was run by hand.
