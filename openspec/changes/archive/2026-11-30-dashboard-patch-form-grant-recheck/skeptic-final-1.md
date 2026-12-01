## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `40eed0c70d1abf0e762817ae531c433180b1ead8`. The base was resolved live with `resolve-review-base.sh`: `e9969629ae50210b261f3af1202f6ef19dc6a4d8`. `origin/main` has moved on by one commit (HEL-1900, `3c2bff186`). That commit adds no migration and does not touch any file this change edits, so V150 does not collide with anything.

### What I verified (with evidence)

**AC1: each write re-reads the grant inside its own transaction, after any lock it takes, and answers with admission's refusal**
- **D7/D8** (`DashboardFieldWriteOps.scala`).
  - The guard is now the first statement of the `.transactionally` block that `writeFields` opens. That block runs inside `ctx.withUserContext(ownerId)`, so the guard runs after the context's `SET LOCAL` and before the CAS, rename or appearance UPDATE.
  - `DashboardWriteAccessRevoked` is recovered on the Future outside the transaction, so the rollback happens first.
  - `writeFields` runs once per `LayoutCasRetry` attempt, so every attempt is re-checked.
  - `DashboardWrites` and `AutoLayoutService` map `AccessRefused` through HEL-1889's `DashboardWriteRefusal(a, "Dashboard not found")`: Viewer gives 403 view-only, NoAccessPublic gives 404 "Dashboard not found", and everything else gives 404 "Dashboard not found". This is the same answer admission gives (`DashboardService.update` lines 216-230; `AutoLayoutService.authorizeEditor`).
- **D9** (`DataSourceRepository.appendBuiltRowAction`).
  - The order is `lockSource(id)`, then the guard (`FormSubmit`, with the submitter as actor), then the schema read, then the replay lookup, then the insert.
  - `appendBuiltRow` and `appendBuiltRowKeyed` recover the refusal into `FormRowBuildFailure.AccessRefused` outside the transaction.
  - `appendFormRow` maps it with `DashboardWriteRefusal(access, "Panel not found")`. This matches `PanelService.submitForm` admission: `findById` gives None, so 404 "Panel not found"; a public dashboard's panel is visible, and then `requireAccess` gives 404 "Dashboard not found"; a viewer gets 403.
  - The file-attached path calls the same `appendFormRow` with `panel.dashboardId`.
  - `appendFormRow` always passes `Some((dashboardId, writer))`. I grepped for other production callers of `appendFormRow`, `appendBuiltRow*` and `writeFields` and found none.
- **Predicate equivalence with admission.** `AccessCheckerImpl.requireAccess` uses `findGrant`, a privileged read by (type, id, grantee), and V16 makes that tuple unique (`unique_grantee_per_resource`). The V150 function reads the same named row with row security off, so in a non-race state it cannot disagree with admission.

**AC2: red-first race tests per path, failable by mutation.** I ran three mutations of my own, each reverted with `git checkout`. The worktree is clean except for the pre-existing untracked `evaluation-2.md`.
- **Mine A (M7): the new sites use the plain `requireAction`.** `DashboardPatchFormGuardRoutesSpec` failed 3 of 37 tests: "let a second editor submit a form an editor owns (row security enforced)" for JSON, keyed and file. This proves the harness runs under real RLS (`helio_app_test` is NOBYPASSRLS) and catches the RLS-visibility hazard that MISTAKES.md warns about. Log: `.concertino/scratch/HEL-1898/skeptic-mut-M7.log`.
- **Mine B (M2+M6): guard removed from `writeFields`, and D9's guard moved before `lockSource`.** The race spec failed 31 of 33 tests:
  - D7/D8 failed with "false was not equal to true (:35)" (the racer never fired) and with CAS-retry "0 was not equal to 2 (:82)".
  - Every D9 test failed with the probe reporting `acquired: ... FOR UPDATE NOWAIT` instead of `55P03`, which proves the lock probe works.
  - Log: `skeptic-mut-M2M6.log`.
- **Mine C (M1): `Enforced` computes the definer answer and ignores it.** The race spec failed 31 of 33 tests, with real writes landing: 200/201 bodies, and the keyed DELETE race answered 500. That is the red state design D-6 item 4 describes. Log: `skeptic-mut-M1.log`.
- The executor's evidence for M8 (guard on the first attempt only), M9, M10 and M11 is in `.concertino/runs/HEL-1898/evidence/mutations/`. I read the diff and failure lines in each file and they are consistent: M8 makes the 2 CAS-retry tests fail, M10 makes the keyed-resend race fail, M9 makes parity and V150 fail, and M11 makes both V150 tests fail.

**AC3: non-race behaviour unchanged (GUARDs)**
- `DashboardPatchFormGuardRoutesSpec` pins the following through the real routes on the NOBYPASSRLS app pool:
  - the owner and an unchanged editor (both write);
  - revoke-first, downgrade-first and public revoke-first (status and body, nothing written);
  - the second editor on an editor-owned form;
  - the side effects (debounce and audit);
  - keyed resend after a committed revoke (404 "Panel not found", which confirms the lane note);
  - a committed dashboard delete.
- I traced the code for any non-race path where admission admits and the guard refuses. I found none:
  - The function is equivalent to admission (see above).
  - The actor is always the authenticated submitter.
  - `dashboardId` is `panel.dashboardId`.
  - The patch-set callers go through the same `DashboardService.update` admission.
- **I found no non-race behaviour change.**

**D-6 completeness (race-only changes).** D-6 lists:
- D7/D8: refusal instead of a successful write, and refusal instead of `409 LayoutConflict` when an `expectedLayoutVersion` CAS would also have missed.
- D9: refusal instead of any in-transaction answer (200 append or replay, 409, 400s, 404 source).
- D9 racing a dashboard delete: 404 instead of 200 (unkeyed) or 500 (keyed), including for the owner.
- D7/D8 racing a delete: the same 404.

I found no race-only change missing from this list. The patch-set path inherits item 1: a race gives `200 {failure: "Dashboard not found"}` with nothing written, and the race spec asserts this.

**V150 ACL and ownership under a non-superuser migration.**
- The order matches V137 exactly: REVOKE PUBLIC, then a dynamic GRANT EXECUTE to `current_user`, then `GRANT CREATE`, `OWNER TO helio_privileged`, `REVOKE CREATE`. It also adds `GRANT SELECT ON dashboards, resource_permissions TO helio_privileged`.
- The function is plpgsql, `SECURITY DEFINER`, `SET search_path = pg_catalog, public`, `SET row_security = off`.
- The migrating role is the app pool's role: `Database.initApp` runs Flyway with the app credentials (Main.scala:89-94), the same assumption V129 and V137 already rely on in production.
- `V150DashboardWriteAccessMigrationSpec` migrates as a NOSUPERUSER NOBYPASSRLS schema owner. It asserts `prosecdef`, owner, PUBLIC has no EXECUTE, the migrating role has EXECUTE, and the proconfig. It then shows that under a third user's context the role sees 0 `resource_permissions` rows while the function still answers all six states correctly.

**Fresh gate runs** (`nice -n 19 sbt -J-Xmx3g testOnly`, full spec files, at HEAD):
- **Shard 1** (the four new specs: race, GUARD, parity, V150): 4 suites, 73 tests, 0 failed. Log: `skeptic-shard1.log`.
- **Shard 2** (12 suites): `FormSubmitEditorRlsSpec`, `DashboardWriteGrantRaceSpec`, `DashboardWriteGuardRoutesSpec`, `PatchSetUndoDatasetLaterWorkSpec`, `DatasetWriteSubmitLatencySpec`, `DataSourceServiceDeniedPipelinesSpec`, `CounterEventRowModelSpec`, `DatasetRowSubmitKeyRepositorySpec`, `DashboardLayoutRepairRlsSpec`, `DashboardServiceLayoutPolicySpec`, `PanelFormFileSubmissionFailedAppendSpec`, `ExistenceNotLeakedRoutesSpec`.
  - Result: 181 succeeded, 0 failed, 3 canceled. The 3 canceled are `DatasetWriteSubmitLatencySpec`'s report-only `HELIO_MEASURE=1` tests, which are expected to cancel.
  - Log: `skeptic-shard2.log`.
- `npm run check:scala-quality`: clean, exit 0.
- All logs are under `/home/matt/Development/helio/.concertino/scratch/HEL-1898/`.

**Fixture changes (MISTAKES.md: a changed fixture can be a symptom).**
- Each existing-spec edit either seeds a real dashboard or grant for a submitter the spec already treated as authorised, adds `writeCheck = None` on repository-level calls that are not form submits, or adjusts a signature.
- `DashboardLayoutRepairRlsSpec` grants EXECUTE to its stand-in app role. Production gets this from V150's grant to the migrating role, which the V150 spec proves.
- No assertion was weakened.

**Evidence-shaped non-evidence.**
- Every race test asserts that the racer fired; the D9 tests also assert the `55P03` probe.
- The CAS test asserts `firedCount == 2`, so a "landed on attempt 1" result cannot pass as a refusal.
- The file-attached refusal asserts the object was removed, and a non-raced control test asserts an object is kept, so that check can fail.
- No claim in this report rests on mtime ordering.

### Verdict: CONFIRM

### Non-blocking notes
- `DashboardPatchFormGrantRaceSpec.scala:213`: the comment cites `patchset-refusal-outcomes.txt`, which the spec no longer writes (this was already known).
- The PR should state D-6's list, and should also say that a patch-set dashboard edit raced by a revoke now reports `failure: "Dashboard not found"` in its 200 body instead of applying.
