## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `0bdec0b9d29511d2d884201f78e62f7d61d54b0d`. That is the executor's 435ca1ed0 plus a merge of origin/main
9b00c2019 (HEL-2171). The review base was resolved live with resolve-review-base.sh: `9b00c2019`, and the branch
contains origin/main. The merge was clean: `git show --cc` has 0 conflict hunks, and none of HEL-2172's files overlap
with HEL-2171's. Lane DB is `helio_hel2172`; ports are 7604 and 10511.

### Phase 1: Spec Review — PASS

How cycle 1's change requests were handled:
- **CR1 (hel1392 expectation): done.** `e2e/hel1392-remount-staleness.spec.ts:178` now expects `toBe(0)` metadata
  requests, with a why-comment. The `"line"` render check at :177 is kept. I re-ran the spec on the merged head and it
  passes in both themes.
- **CR2 (draft save and draft Undo e2e): done.** `e2e/hel2172-warm-output-settings-draft.spec.ts` has two tests. Each
  makes the change in this tab, then opens A from inside the app without a reload. `red-e2e-draft.txt` is runner stdout
  from main 2a037e2bb served out of a detached worktree. Both tests fail there: A shows "Old note" where "New note" is
  expected. They pass here.
  - The Undo test puts A's copy on the NEW note before the Undo, so it cannot pass by luck.
  - The executor admits a limit: removing the floor leaves the Undo e2e green, because `invalidateAll()` already forces
    the in-session re-read. That is honest, and it is recorded in mutation-evidence.md as M8b-e2e. The jest D4.3 floor
    cases (M8b) still guard the floor.
- **CR3 (verbatim backend red): done.** `red-backend-at-01b9e1da6.txt` is the complete runner stdout of a re-run at
  01b9e1da6 in a detached worktree under lane scratch. It starts with sbt's banner, includes the logback start-up lines,
  and ends with the failure summary. It reports 17 run, 12 succeeded and 5 failed (lines 271, 280, 293, 306 and 319),
  the same tests as cycle 1. The last line, `[exited with code 1]`, is the harness's exit annotation, not runner
  output. It is unambiguous and does not edit anything.
  - Copying the harness capture byte for byte instead of re-typing it through Write keeps the content verbatim. This
    meets "raw runner output, verbatim, not a condensed summary".
  - The old tailed `red-backend.txt` is removed.
- **CR4 (housekeeping): done.**
  - 4.4 is ticked, with the root-lint note.
  - 1.4 now states that the draft Undo returns no `resultingState` and so takes the floor.
  - The stale header comment in `e2e/support/hel2172-output-settings.ts` is fixed.
  - The 196-character comment line in `DashboardChangesRepository.scala` is re-wrapped.

The remaining plan gaps are 1.6b and 1.7. Both are restored to their planned wording, left unticked, and their notes
name what is not done. None of these gaps blocks an acceptance criterion:
- **AC1, address load and reload after this tab's save:** covered by Playwright.
- **AC2, another tab, another person or an agent:** covered by Playwright.
- **AC3, an unchanged dashboard opens from its stored copy:** covered by Playwright, and by my live check with a real
  click.
- **AC4, red without the fix:** shown by the red files and the mutations.
- **copy-captured-after-save, jest only.** That rule is pure and is guarded by M2 and M4.
- **The visibility-refresh option was not used.** D5 explicitly allows a real reload instead.
- **Three 1.6b sub-cases have no separate jest case.** Each is explained by construction:
  - The registry is keyed by the Output ids in the response, so a stored copy whose Outputs are unregistered behaves
    the same.
  - The recording sits in the service function, so a hook unmounting cannot skip it.
  - Proposal applies only create Outputs, per design-5 note 2.

C1–C3 are still honoured. HEL-2171's edits to `panelsLifecycleCases.ts` and `usePanelUpdatesFlush.ts` arrived only
through the origin/main merge; HEL-2172 itself does not touch them.

### Phase 2: Code Review — PASS

I re-ran the gates on the merged head:
- **Root `npm run lint`:** fails only on the 24 errors in the gitignored rendered `scripts/concertino/**/*.cjs`. No
  other file is listed. `npx eslint --max-warnings=0` on every file changed against the base is clean.
- **The other 34 pre-commit hook steps:** each run by hand with the lane DATABASE_URL and the hook TMPDIR. All pass.
- **`npm test` in 3 shards:** root 134 suites pass. Frontend 1315 suites pass, 13316 tests (shard counts 439, 438 and
  438).
- **`npm --prefix frontend run build`:** exit 0.
- **Backend:** `nice -n 19 sbt -J-Xmx3g "Test/compile" "testOnly …DashboardChangesRoutesSpec
  …PanelOutputStandingRoutesSpec"` passes 28 of 28 on the merged head, so sbt has now been re-run after the merge. I did
  not run the full `sbt testFull` locally (about 2840 s of suite weight). The cycle-2 backend change is a comment
  re-wrap, and CI runs the full suite.
- **File lengths:** the largest changed file is still `DashboardChangesRoutesSpec.scala` at 315 lines. The new draft spec
  is 82 lines. No file is past about 400 lines.

Cycle 2 has no code-quality findings. The draft spec uses per-test users and the existing `selectRow` helper.
`seedBoard`'s new optional `withFilterStep` is a minimal, typed extension.

### Phase 3: UI Review — PASS

The servers were started with `start-servers.sh`, with the lane DATABASE_URL in the same command. `assert-phase`
returned PASS. They were stopped with `stop-servers.sh` (`STOPPED ports=7604,10511`).

Playwright results on the merged head:
- **13 of 13 pass:** the HEL-2172 this-tab, elsewhere and draft specs, `hel1392-remount-staleness` in both themes, and
  `hel2171-deleted-panel-edits`. The last one is a post-merge check that the panels-state change still works next to
  this one.
- **23 of 23 pass** on the related regression specs:
  - hel1392-remount-request-burst
  - hel1575 warm-cache, reload-after-edit, delayed-restore and dot-own-edit
  - hel1783-shared-dashboard-tabs
  - hel2043-table-own-writes
  - hel1733-draft-outputs-shapes-drafts-kept-drafts

I re-ran my live checks with real clicks. The scratch specs are not committed:
`/home/matt/Development/helio/.concertino/scratch/HEL-2172/eval/eval-live.spec.ts` and `eval-console.spec.ts`.
- **Save in this tab, then a real sidebar click to A:** shows the new note. PASS.
- **Save in another tab, a reload on B, then a real open-tab click to A:** shows the new note. PASS.
- **Unchanged dashboard C opened by a real sidebar click:** logs `panel-list=[] meta=[]`. PASS.
- **Console errors:** the same as cycle 1, both older than this diff.
  - A pre-login `401 GET /api/auth/me`.
  - A `404 GET /api/pipelines/:id/schedule` when the pipeline page opens. No schedule code is touched.
  - No pageerror. My scratch spec's strict filter flags the 404. That is a known pre-existing resource 404, not a
    finding.

There are no persist-evidence artifacts. Every claim above rests on logged lines quoted here.

### Overall: PASS

### Non-blocking Suggestions
- **Unticked 1.6b and 1.7:** the orchestrator should record an explicit acceptance of the named gaps in the plan or
  workflow state before Delivery, so the unticked items are not read as unfinished work.
- **`draftSaveService.ts`:** the write-through stores the draft-save Output without `normalizeOutput`. This is carried
  over from cycle 1.
- **`seedOutputMeta`:** when a held entry has an equal `updatedAt` but an old generation, it is now left unservable,
  which costs one metadata read. This is carried over from cycle 1.

### Notes for the orchestrator
- Test users from my scratch runs were removed by the global teardown. The lane DB has 0 users matching
  `hel2172eval%`. The worktree is clean.
