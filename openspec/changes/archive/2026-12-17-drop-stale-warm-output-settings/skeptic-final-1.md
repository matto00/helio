## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `c9acf858db05569acd06aaff2545dec60da52d63`. The review base was resolved live with
`resolve-review-base.sh` as `9b00c201968f2ceabaad9fbd7d4e47fbc6b0e7d1`, which equals origin/main, so the branch
contains main. The cwd guard returned `READY`. I read the binding constraints file and the driver brief first and
followed them: lane DB `helio_hel2172` exported in the same command as every server start and Playwright run,
ports 7604/10511, scratch under `.concertino/scratch/HEL-2172/skeptic/`, servers stopped with `stop-servers.sh`.

### What I verified (with evidence)

**Root cause and fix, read from the code.**
- On main, `applyWarmEntry` seeded every stored owner `outputMeta` entry with `seedOutputMeta`. That call stamps
  the current generation, so the old settings became servable. No signal moved on an Output save:
  `contentUpdatedAt` reads only the dashboard and panel `last_updated`.
- The fix has five parts:
  - D1: the change signal carries a per-Output `settingsUpdatedAt`. It is selected inside the DISTINCT subquery
    (`DashboardChangesRepository.dataQuery`), with the class doc and the inline access comment amended. The
    schema, protocol, `tabTypes` and the api-contract skill are updated.
  - D2: `isMetaCurrent` gates the seed in `warmRestore.ts`. `isWindowFresh` also drops windows older than
    `knownSettingsAt`, and that runs before the restamp.
  - D3a: signal arrival evicts older entries, effective on the next read only. A scoped entry or an in-flight read
    uses `fetchedAt`, taken at read start.
  - D3b: `seedOutputMeta` never overwrites a newer held entry.
  - D4: the dependency-free `localOutputSettings` registry is written inside `updateOutput`, `saveDraft`,
    `applyPatchSet`/`undoPatchSet` and `refreshListsForEdits`. `updateOutput` and `saveDraft` also write through.
- I checked that the draft-save response's Outputs use the same `OutputResponse` as `GET /api/outputs/:id`
  (`DraftSaveProtocol.scala:65`). A superseded in-flight read cannot reinsert an evicted entry
  (`outputMetaCache.ts`, `cache.get(outputId) !== entry`).

**Acceptance criteria**
- **AC1, the ticket's steps show the new settings on the first load:** `hel2172-warm-output-settings-this-tab.spec.ts:24`
  covers the address-bar load and a reload. I re-ran it on the lane app and it passed (9/9 across the three
  HEL-2172 specs).
- **AC2, another tab, another person, an agent:** `-elsewhere.spec.ts` has three cases:
  - a second page in the same context;
  - an editor grantee's PATCH, which also checks the metric format;
  - `POST /api/patch-sets/apply`.

  Each one checks the address load and a reload. All pass.
  - My own live check `sk2`: an agent patch set, a reload on B, then a real tab click to A. A shows "New note",
    with no panel-list request and one metadata read of the changed Output only.
- **AC3, an unchanged dashboard still opens from its stored copy:** `-this-tab.spec.ts:69` passes. It asserts no
  panel-list and no Output-metadata request after another Output was saved. This also rules out the cheap fix of
  dropping every copy.
  - My own live check `sk1` is the stronger form: after a save, A is re-captured, then a reload and a real tab click
    to A. It logged `[sk1] panel-list=[] meta=[]` and A showed the new note. So the signal's `settingsUpdatedAt`
    and the Output's `updatedAt` compare exactly (no precision mismatch). Otherwise every warm open would refetch
    metadata forever.
    - Screenshot: `/home/matt/Development/helio/.concertino/runs/HEL-2172/evidence/.concertino/scratch/HEL-2172/skeptic/sk1-A-after-recapture.png`
- **AC4, a test fails without the fix:**
  - The red files hold real runner output. The three e2e red files fail on main with the expected "New note" /
    received "Old note" difference: 3/4 this-tab (the 4th is the warm guard, green by design), 3/3 elsewhere and
    2/2 draft.
  - `red-backend-at-01b9e1da6.txt` shows 12 pass and 5 fail, on `settingsUpdatedAt`.
  - `red-jest.txt` is compile-only red (missing modules), so the behavioural red for jest rests on the mutations.

**In-app opens.**
- A save in this tab, then an in-app open, shows the new note: `-this-tab.spec.ts:39` and `:55`, and the draft save
  and draft Undo cases in `-draft.spec.ts`. All pass.
- For a change made elsewhere with no reload, my live check `sk3` shows A still on "Old note" in-app. A follows
  the D5 signal-refresh bound, which the spec states explicitly and which design-5 note 6 accepted. The address
  load and a reload then show "New note".
  - `/home/matt/Development/helio/.concertino/runs/HEL-2172/evidence/.concertino/scratch/HEL-2172/skeptic/sk3-A-inapp-within-bound.png`
  - `/home/matt/Development/helio/.concertino/runs/HEL-2172/evidence/.concertino/scratch/HEL-2172/skeptic/sk3-A-after-address-load.png`
- The ticket's acceptance path is the address load, and that is met.
- StrictMode is on in the dev server that every one of these runs used.

**Mutations bite (my own, in a detached scratch worktree, since removed).**
- `warmRestore.ts` seeding unconditionally: 4 jest failures.
- The `evictOutputsSettingsNewerThan` call removed from `refreshChangeSignals.ts`: 1 failure.
- `noteOutputSettingsSaved` removed from `updateOutput`: 3 failures.

These match `mutation-evidence.md` M4/M5a/M6.

**Gates, re-run fresh on HEAD.**
- Frontend jest, full suite in 2 shards: 658 + 657 = 1315 suites, 6257 + 7059 = 13316 tests, all pass.
- Root jest: 134 suites and 1382 tests pass.
- Backend `testOnly *DashboardChangesRoutesSpec`: 17/17 pass. That includes the grantee "bound Outputs only" case
  and the "contentUpdatedAt unchanged" case.
- All 34 non-lint, non-test pre-commit steps exit 0, including typecheck, format:check, check:schemas,
  check:openspec, check:scala-quality, check:api-url-guard and check:tokens.
- Root `npm run lint`: 24 errors, all in gitignored `scripts/concertino/**` files (9 files, none outside that
  path).
- `npx eslint --max-warnings=0` on every changed .ts file exits 0.
- So the `git commit -n` reason holds, and every other hook step passes.

**Neighbouring e2e regression.** 16/16 pass:
- `hel2043-table-own-writes`, which covers the write-through on table sort clicks;
- `hel1392-remount-staleness`, in both themes;
- `hel1575-dashboard-tabs-warm-and-palette-warm-cache`.

**Changed expectations in existing tests.**
- `hel1392-remount-staleness.spec.ts:178` and `outputMetaCache.test.ts` now expect zero metadata requests after a
  save. This is the intended D4.1 write-through, not a fixture adjusted to make tests pass. Both still assert that
  the new config is rendered: series type "line" and `config.chartType`.

**File lengths.** The largest changed source file is `outputMetaCache.ts` at 264 lines. No file is past ~400, and
`dashboardsSlice.ts` is untouched. C2 holds: no diff in `panelsLifecycleCases.ts`, `usePanelUpdatesFlush.ts` or
assistant surfaces.

**Plan acceptance of the 1.6b/1.7 gaps is reasonable.**
- The copy-captured-after-save case is jest-only. It is a pure rule, guarded by M2/M4.
- The draft-Undo floor is jest-only (M8b). Its e2e is honestly reported as not floor-sensitive.
- A reload was used instead of the visibility trigger, which D5 allows.
- None of these gaps leaves an acceptance criterion unproven.

**UI and design judgment.** No component, style or token file changed, so step 4's design-standard review does not
apply. The screenshots show the same cards as main.

### Verdict: CONFIRM

### Non-blocking notes
- `draftSaveService.ts` writes the draft-save Outputs through without `normalizeOutput`, so `nodeStepId` may be
  `null` rather than `undefined` in the cache. This is harmless today. Routing through the same normalizer would
  remove the asymmetry.
- `refreshListsForEdits` raises the session floor for any `output`-kind edit, creates included. That only
  over-drops (one re-read), which the spec allows.
- The in-app bound for changes made elsewhere (D5, up to 2 min or a visibility refresh) is a deliberate,
  spec-stated trade-off. If the owner wants immediate in-app correctness for other-tab saves, that is a separate
  follow-up (a BroadcastChannel ping, for example), not a defect here.
- No mtime-ordering evidence was relied on.
