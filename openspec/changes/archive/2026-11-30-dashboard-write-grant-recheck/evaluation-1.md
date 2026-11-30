## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `a4b19d8bdf4088bb19df2d821722bcd6b5ea4339` against the live-resolved base `b645cbfe46d85a0be32ceb8b2639a8040fd0db10` (merge base with origin/main `033d9ffd3`). The branch merges cleanly into current origin/main. None of the 106 files changed on main since the base (HEL-1013, HEL-1161) appears in this diff.

### Phase 1: Spec Review — PASS
Issues: none.

- **AC 1 (re-check inside the write's own transaction, after any lock, refusal writes nothing and gives the route's existing answer).** Met for D1–D6.
  - D1: `PanelPatchOps.applyPatch` runs guard, title, appearance, config and re-read in one `.transactionally`.
  - D2: `PanelRepository.delete` runs the guard first, then the DELETE and the `last_updated` bump.
  - D3: the guard is in the `insert` argument of `insertAndAppend`, so it runs after the dashboard `FOR UPDATE`.
  - D4: the guard runs after `lockInIdOrder`.
  - D5: same shape as D3.
  - D6: the guard runs after `lockForDeletion` and the dashboard `FOR UPDATE`.
- **AC 2 (red-first race test per path, each failable by mutation).** Met. See (a) and (f) below.
- **AC 3 (non-race behaviour unchanged, covered by GUARDs).** Met. I ran the GUARDs myself on unmodified main; see (e).
- **Tasks.** All ticked, and they match the code. Zero-caller cleanup is done: `updateTitle`, `updateAppearance` and `replace` were removed, and grep finds no production caller.
- **Production construction.** `Main.scala` is the only production construction, and it passes `DashboardWriteGuard.Enforced` explicitly.
- **Scope (C1, (g)).** No D7/D8/D9 file is touched (`DashboardFieldWriteOps`, `AutoLayoutService`, form submit / `DataSourceService`). There is no migration, no schema or API change and no frontend change.
- **CONSTRAINTS.**
  - C1 is honoured.
  - C2 is honoured: D1 is a single transaction, and the D-5 GUARD is green on main (see (e)).
  - C3 is honoured: NOWAIT 55P03 probes run for D3–D6 inside every race test, and racers run on `superDb`.
- **Spec delta.** `specs/dashboard-editor-grant-recheck/spec.md` matches the implemented behaviour.

### Phase 2: Code Review — PASS
Issues: none blocking.

**Gates. I re-ran them myself; they are full spec files on embedded Postgres.**

- Embedded Postgres confirmed: `TwoUserRlsApiFixture.scala:120` uses `VerifiedEmbeddedPostgres.start`, and the lock-race specs use `LockRaceSupport.startPostgres`.
- Every run used `nice -n 19 sbt -J-Xmx3g`, with `DATABASE_URL`/`DB_USER` exported and `ANTHROPIC_API_KEY` set to empty.

| Shard | Specs | Result |
|---|---|---|
| 1 | DashboardWriteGrantRaceSpec, DashboardWriteGuardRoutesSpec, PanelPatchSingleTransactionGuardSpec, PatchSetGrantRecheckSpec | 53/53 green, hel1468-guard failed=0 |
| 2 | PanelWriterLockOrderRaceSpec, ReplaceContentsLayoutRaceSpec, PanelServiceBatchUpdateErrorSpec, PanelServiceOutputControlsSpec, DraftSaveRaceSpec, DashboardDeleteRacesPanelDeleteSpec, PanelDeleteLayoutStripSpec, PanelDeleteLayoutStripConcurrencySpec, PanelContentOwnershipSpec, PanelBatchCreateSpec, DashboardContentsReplaceSpec, EditorGrantCoverageSpec, DashboardGranteePanelRoutesSpec | 211/211 green |
| 3 | ExistenceNotLeakedRoutesSpec, PatchSetApplyServiceSpec, PatchSetDashboardGrantSpec, PatchSetUndoRoutesSpec, PatchSetApplyOnceRoutesSpec, PatchSetUndoPanelDashboardSpec, PatchSetUndoRefusalSpec, PatchSetUndoGhostLayoutSpec, PatchSetUndoBoundOutputPanelsSpec, PatchSetApplyFormCreateSpec | 171/171 green |
| `node scripts/check-scala-quality.mjs` | — | clean: no inline FQNs, soft size warnings only |

On size, `PanelRepository.scala` went down to 397 lines and `PanelService.scala` is at 356 (+3); both are soft budgets only. The transcripts are in `.concertino/scratch/HEL-1889/eval-shard{1,2,3}.txt`.

**Scrutiny points**

- **(a) Red-first.** `8db6c4612` contains the whole seam and also `DashboardWriteAccess`, `DashboardWriteRefusal` and the service recovers. `Enforced` is a no-op `DBIO.successful(())`.
  - Every one of the 17 red failures fails at `DashboardWriteGrantRaceSpec.scala:40` (status 2xx where a refusal was expected), with the response body showing the written row. That line comes after the assertions at :37 (`fired shouldBe true`) and :38 (probe outcomes all `55P03`), which passed. So the red proves the bug: the racer fired after the lock, the write landed, and it did not fail for a compile or fixture reason.
  - The bundled predicate and mapping were dead code behind the no-op, so they could not have made a race test pass or fail. The only production delta between red and green is the one-line change in `Enforced` (`git show 5ea4dd73d`).
  - Bundling therefore does not weaken the proof. It departs from the letter of tasks 2.1/3.1/3.4 (which placed the predicate and mapping after the red run) but not from what red-first is for. Not blocking.
- **(b) PanelWriterLockOrderRaceSpec W2.** The test (HEL-1498, `fd8e8a78c`) guards two things: no `40P01` deadlock between a dashboard delete and `batchUpdate`, and that "the panels are gone" is the only accepted failure.
  - The widening adds exactly one case, `DashboardWriteAccessRevoked(DashboardAccess.DashboardGone)`. That is the same "dashboard and panels deleted" outcome, now detected by the re-check (plain SELECT after the row locks) before the item loop.
  - Any other error, `40P01` included, still fails the test. `result shouldBe ((None, None))` and `exists("dashboards", d) shouldBe false` are unchanged.
  - This is a legitimate consequence of the change, not a fixture bent to pass.
- **(c) Archived `forbidden-classification.md`.** The precedent is real. `git log` on that file shows appends by HEL-1707 (`42d679bd1`, 2026-11-25), HEL-1743 (`42b0b2f3d`) and HEL-1429 (`03588796b`) after its original change HEL-1002 (`587e331c0`). The new section H follows the same append-only pattern, and `ExistenceNotLeakedRoutesSpec` pins `DashboardWriteRefusal.scala -> 1`.
- **(d) Mock changes. Both preserve behaviour and neither weakens a test.**
  - `PanelServiceBatchUpdateErrorSpec`: the stub is now narrower, matching `DashboardId(mEq(dashId.value))`. The assertions (generic message, secret not echoed, logged) are unchanged.
  - `PanelServiceOutputControlsSpec`: the old `replace` stub returned the panel the applier had already patched through `PanelConfigCodec`. The new `applyPatch` stub applies the same codec to the stored panel, so `controls should contain(newControl)` and `shouldBe Vector(drifted, editedText)` still exercise the real patched config. The red commit's interim version (`thenReturn(Some(p))`) would have weakened them, but the final commit replaced it.
- **(e) D-4 mapping and non-race behaviour.**
  - I created a throwaway detached worktree at unmodified main `b645cbfe4`. I copied in `DashboardWriteGuardRoutesSpec`, `PanelPatchSingleTransactionGuardSpec` and `DashboardGrantFixture`, adapted only to drop the race-guard overrides that main lacks. Result: **32/32 green on main**. Transcript: `.concertino/scratch/HEL-1889/eval-main-guards.txt`. The worktree was removed afterwards.
  - Main answers the valid-title + invalid-config PATCH with `400 {"message":"content must be a string or null, got 123"}` and stores nothing. Analytically, `PanelUpdateValidation.validate` → `PanelBindingChecks:98` dry-applies the config patch before any write. So the D1 collapse is race-only (C2).
  - The same GUARDs are green on HEAD (shard 1). The revoke-first, downgrade-first and public-dashboard bodies for D1–D6 are identical on main and on the branch, so the D-4 mapping reproduces the existing answers, public dashboards included.
  - `DashboardWriteAccess` uses the same rule as `AccessCheckerImpl.requireAccess` (owner, or a named grant whose role is `editor`; a public grant never admits). A type-only PATCH (`hasAnyField` is true through `panelType`) now enters `applyPatch` and runs the guard, but it writes no column. For any caller admission accepted outside a race, the guard also passes, so its response does not change.
  - The `DashboardWriteAccessRevoked` recovers are ordered correctly: before the `batchUpdate` catch-all (`PanelBatchWrites.scala:61-66`), and beside, not inside, the IAE→400 recover (`PanelService.scala:332-335`). The exception extends `RuntimeException`, not IAE.
- **(f) Guard placement and mutations.**
  - Each guard sits after its path's lock and before the first write (see Phase 1).
  - Recorded mutations, all red:
    - M1: 17/17 race tests red.
    - M2a–f: one per path. Each turns that path's race tests red on the `fired` assertion, which is the design's vacuity check.
    - M3: 6 downgrade tests red.
    - M4: the D1 tests red on the stored-state assertion (title committed before the refusal).
    - M5: 4 public-dashboard tests red.
    - M6a (D6) and M6b (D3): the probe outcome is `acquired` instead of `55P03`.
  - My own extra mutation, not in the executor's set, in a throwaway worktree at HEAD (since removed): I moved D4's guard ahead of `lockInIdOrder`. The three D4 race tests went red with `acquired: SELECT 1 FROM panels ... FOR UPDATE NOWAIT` ≠ `55P03`. So the D4 probe has teeth too. Transcript: `.concertino/scratch/HEL-1889/eval-mut-d4.txt`.
- **(g) Scope.** Covered in Phase 1. No sibling-lane file is touched, and there is no migration.

**Checklist**
- Code quality: no inline FQNs; checker clean.
- DRY: one predicate, one refusal mapper, one shared `WritePaths` table driving both the GUARD and race specs.
- Readability: good.
- Modularity: `PanelPatchOps` was extracted to keep `PanelRepository` within budget.
- Type safety: fine.
- Security: explicit predicates on the privileged connection, no RLS/GUC reliance, no new existence oracle (403 only for a named viewer).
- Error handling: refusals become `Left`, so patch-set callers never see a 500.
- Tests: meaningful, with a positive audit control so the no-audit assertion can fail.
- No dead code.
- No over-engineering.

### Phase 3: UI Review — N/A
No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` file changed (the spec delta lives under `openspec/changes/`).

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- **Race-only answer change on D4.** When the dashboard is deleted between admission and an `updateBatch` write, the route used to answer `400 "Batch update failed"`: the NoSuchElementException fell into the catch-all. It now answers `404 "Panel '<first id>' not found"` (`DashboardGone` → D-4). This is race-only and arguably more correct, but worth one line in the PR body so it is not a surprise.
- **Patch-set rollback outcome.** Scenario 2 in `patchset-refusal-outcomes.txt` reports the first edit as `unrecoverable`: the deleted panel stays deleted because the rollback's create is refused for the revoked editor. It is inherited and documented under design Risks. Name it in the PR body as well.
- **Interim commits were not green.** The mocked specs only compiled correctly or asserted properly from `a4b19d8bd` onwards. The squash merge erases this. Noted only because the red-run commit message says the GUARD specs were "green on main": they were green on the red commit, not on main. My run above now provides the on-main evidence.
- **Optional tidy-up.** `PanelServiceOutputControlsSpec`'s `applyPatch` stub uses `.toOption.get` on the codec result. A future case that expects an apply-time codec `Left` would surface as `NoSuchElementException` rather than the IAE→400 path. Consider `fold(e => throw new IllegalArgumentException(e), identity)`.
