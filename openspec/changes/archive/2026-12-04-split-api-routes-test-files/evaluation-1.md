## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed head: ba71cf199fe827da8aebd90b1b8368f8eda4611b (b80a52355 baseline, ba71cf199 split). Review base resolved live with
resolve-review-base.sh: eb0f0225ec95991830faf51b9c32dbb5d165d5bc (merge base; three-dot diff). Backend-test-only change: Phase 3 N/A.
Evaluator scratch (scripts, logs, XML): /home/matt/Development/helio/.concertino/scratch/HEL-1976/eval/ (vcheck.py, xmlcmp.py, erun.sh).

### Phase 1: Spec Review — FAIL

What I reproduced myself (none of it relies on the executor's scripts):

- **Verbatim proof (C2), independent method** (`eval/vcheck.py`). It reads base blobs with `git show eb0f0225e:` and head blobs with
  `git show ba71cf199:`, and uses an indentation-based parser written separately from gen3.py/verbatim.py.
  - Per test: each full name (enclosing `should`/`when` subjects plus the raw title) maps to its **raw, untrimmed** body lines.
    This is stricter than the executor's trimmed comparison. Result: 537/537 static registrations identical, 0 missing, 0 extra, all 14 originals.
  - Order: every new class keeps the original relative order. Its tests are contiguous original runs, except
    AuditMutationInstrumentationSpec = tests [0-8]+[21-24] and ...RefreshSpec = [20]+[25-32]. This matches the declared block grouping.
  - Per file: raw-line multiset of each original vs its new files plus support files. After normalising `private ` to `protected `
    and ignoring import, package and brace-only lines, the only differences are class headers and mixin lines, `HEL-1976` doc
    comments, the 5 reopened `"ApiRoutes" should {` lines plus one `"GET /api/auth/google/callback happy path" should {`, the
    support-trait declarations, and the companion rename (`object ExistenceNotLeakedRoutesSpec` to `object ExistenceNotLeakedRows`,
    `import ...Spec._` to `import ...Rows._`). No helper, val or lifecycle line is duplicated or lost.
  - No new `implicit` line exists anywhere, so C3 holds.
  - Every support trait is `extends HelioRouteTest with BeforeAndAfterAll { this: ... => }`, which is 4d's named deviation.
    The exception is AssistantProposalToolSchemasSupport, a pure self-typed trait, as split-method.txt states.
- **Dynamically registered tests**: the ExistenceNotLeakedRoutesSpec `rows.foreach` loop gives 67 tests at runtime and
  AssistantProposalToolSchemas' two `Seq(...).foreach` loops give 29 (17+12). Both counts match the baseline XML, by name, at runtime (below).
- **Affected set, re-run by me** (C1). I moved `backend/target/out/jvm/scala-2.13.15/helio-backend/test-reports` aside to
  `eval/aside/eval-affected/`, then ran one `testOnly` of all 33 suites (`nice -n 19 sbt -J-Xmx3g -batch`, exit 0, 121 s).
  - Log: Suites 33, Tests succeeded 599, failed 0, canceled 0. XML: 33 suites, 599 testcases. Only this worktree's paths appear in the log.
  - The sorted full-name multiset and the (name, outcome) multiset both equal the baseline. I checked against the committed
    `baseline-affected-names.txt`, the scratch `base-affected.outcomes.txt` and the raw baseline XML.
  - The sha256 of my sorted name\toutcome lines, 8d899545...948a5, equals the committed baseline value.
- **Full testFull records**: I re-parsed the raw 8+8 shard XML directly. Base and after both have 11,727 testcases, and the
  (name, outcome) multisets are equal. `baseline-full-names.txt` and `after-full-names.txt` are byte-identical, and the canceled lines
  are identical. Suites went from 947 to 966 (+19 = 16 DB-backed + 3 pure, as split-method.txt says). The largest shard took 272 s.
- **C4 spot-checks**:
  - AuditMutationInstrumentation non-contiguous grouping: every `allAuditRows()` and `eventuallyAuditRows` read is scoped to
    an id the test created, or (`count(panel.update) shouldBe 0`) still detects the test's own writes.
  - The Refresh class's leading MFA-via-PAT test seeds its own random user.
  - Never-cleaning originals: PublicDashboardRoutesRowsSpec reads only per-test seeded ids, and its owner is seeded in `beforeAll`.
    In FormSubmitRoutesFilesAndCounterSpec, the `writtenPaths`/`deletedPaths`/`afterWrite` state is used only in that class, always relative to a per-test `before`.
    DashboardPanelAclGrantsSpec's users are seeded in `beforeAll`.
  - I found no real order dependence.

Issues:

1. **C10 record is factually wrong for ApiRoutesImportRoundTripSpec.** `evidence/c4-fresh-db-record.txt` lists ApiRoutesImportRoundTripSpec
   among the classes where "every non-cleaning test follows cleaning tests in the same class, exactly as in the original". It also calls
   ApiRoutesProtectedAndRegisterSpec "the one class that begins with non-cleaning tests".
   In fact ApiRoutesImportRoundTripSpec begins with two non-cleaning tests: "reject import with invalid panel type"
   (ApiRoutesImportRoundTripSpec.scala:41) and "reject import when layout references unknown snapshotId" (:68). Its first `cleanDb()` is at :93.
   On a fresh DB they now run with an empty `users` table and no rows. In the original they ran after cleaning tests, with users 99/98 present.
   Both assertions are body-validation 400s with message checks, so I see no behavioural dependence. But C10 requires the record to say
   this for every such class, and the record says the opposite.
2. **D7: three name-pinned pointers still name `ApiRoutesSpec` for tests that moved out of it.** name-references.txt classifies them
   as "generic ... which still holds those tests", but ApiRoutesSpec now holds none of them:
   - `backend/src/test/scala/com/helio/domain/model/PanelAppearanceMergeSpec.scala:17`: "coverage for the single-item PATCH and batch
     routes lives in `ApiRoutesSpec`". All HEL-362 appearance PATCH/batch tests are now in ApiRoutesAppearancePatchSpec
     (plus one at ApiRoutesImportRoundTripSpec.scala:322). ApiRoutesSpec has no HEL-362 test.
   - `backend/src/test/scala/com/helio/api/http/CookieConfigSpec.scala:15`: "dev shape is additionally exercised end-to-end via `ApiRoutesSpec`".
     ApiRoutesSpec has 0 `Set-Cookie`/`sessionCookieValue`/`realSessionRoutes` uses. They are in ApiRoutesLoginOwnershipSpec (10) and ApiRoutesProtectedAndRegisterSpec (5).
   - `backend/src/test/scala/com/helio/api/http/AuthDirectivesSpec.scala:22`: "route-level round-trip is covered by `ApiRoutesSpec`/`ApiTokenAuthSpec`".
     The cookie/session route round-trip is now in ApiRoutesLoginOwnershipSpec. ApiTokenAuthSpec is unchanged and correct.
3. **`evidence/name-references.txt` miscounts the edits outside the fourteen specs.** It says "14 files edited outside the fourteen
   specs: 13 under backend/src/test, 1 under backend/src/main". `git diff --name-status eb0f0225e...HEAD` shows 11: 10 under backend/src/test
   (the Agent*, AuditEventRoutes, HookRoutes, PipelineShape, PipelineStepCatalog, ApplyProposalSpecBase, ConnectorRoutes, CounterEventRowModel
   and PanelFormFileSubmissionFailedAppend specs) plus PipelineStepConfigCodec.scala. `files-modified.md` lists the correct 11.

Everything else in Phase 1 passes:
- Every ticket AC that can be checked before CI is met.
- Tasks 1.x-3.x match the implementation. Tasks 4.1-4.3 are open as expected; the draft PR's CI is running, and I did not count that against this cycle.
- There is no scope creep. Production code changes only in one scaladoc line, and it points correctly at the encodeConfig round-trip test now in PipelineStepConfigCodecFailureAndEncodeSpec.
- No Flyway migration is touched.
- The parent epic id appears nowhere in the diff.

### Phase 2: Code Review — PASS

Gates, run by me on this head:
- `npm run check:scala-quality`: clean, with its selftest (351 soft warnings, all pre-existing soft-budget notes).
- **Scalatest-name guard.** There is no separate script for it: package.json, `.husky/pre-commit` and `.github/workflows` have none.
  The guard is the HEL-1896 `org.scalatest.` rule in `FQN_PREFIXES` of `scripts/check-scala-quality.mjs` (line 57), covered by the
  run above. I also grepped every touched `.scala` file: no inline `org.scalatest.` outside import lines.
- `npm run check:test-temp-dir-hygiene`: clean.
- Guard specs, run with `testOnly` (reports moved aside first): RouteTestBaseGuardSpec, EmbeddedPostgresStartGuardSpec,
  RlsTestRoleGrantsGuardSpec, OwnerIdGuardSpec and ScalaTestSummaryGuardSpec. 5 suites, 35 tests, all succeeded.
- File sizes: every touched or new Scala file is at most 400 lines. The largest are ApiRoutesAppearancePatchSpec (390) and FormSubmitRoutesFilesAndCounterSpec (383).
- DRY: no helper is duplicated across files (multiset check above). Each support trait is shared only by classes from its own original.
- First-pass weights (D6): no removed rows (every original name is kept for one group), 19 added. Every new suite has exactly one row,
  and every touched row names a suite that exists in the after-run XML. The formula matches its evidence: for example, ApiRoutesSpec
  = (57.173-1)*20/174 + 2.5 = 8.968. The only stale row in the file, `com.helio.services.insights.InsightRenderServiceSpec`, already exists at the base and is not this PR's.

Issues: none.

### Phase 3: UI Review — N/A

No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` change.

### Overall: FAIL

### Change Requests

1. Correct `openspec/changes/split-api-routes-test-files/evidence/c4-fresh-db-record.txt` (C10):
   - Name ApiRoutesImportRoundTripSpec as a class that begins with non-cleaning tests ("reject import with invalid panel type",
     "reject import when layout references unknown snapshotId").
   - State that they now see an empty `users` table and no rows, and that their assertions are request-body validation 400s with
     message checks that read no row.
   - Remove the claims that ApiRoutesProtectedAndRegisterSpec is "the one class" and that ImportRoundTrip's non-cleaning tests follow cleaning tests.
   - Also list ApiRoutesSpec's leading "return health status" in that same C10 list, for completeness.
2. Update these three comment pointers (comment-only, same line, no file growth) and record them in name-references.txt and files-modified.md:
   - `backend/src/test/scala/com/helio/domain/model/PanelAppearanceMergeSpec.scala:17`: `ApiRoutesSpec` becomes `ApiRoutesAppearancePatchSpec`
     (or "`ApiRoutesAppearancePatchSpec`/`ApiRoutesImportRoundTripSpec`").
   - `backend/src/test/scala/com/helio/api/http/CookieConfigSpec.scala:15`: `ApiRoutesSpec` becomes `ApiRoutesLoginOwnershipSpec`.
   - `backend/src/test/scala/com/helio/api/http/AuthDirectivesSpec.scala:22`: `ApiRoutesSpec` becomes `ApiRoutesLoginOwnershipSpec`, keeping `ApiTokenAuthSpec`.
   Then re-run `git grep -nw ApiRoutesSpec`, and remove from the LEFT list in name-references.txt any entry that no longer applies.
3. Fix the count in `evidence/name-references.txt` to the real number of files edited outside the fourteen specs, re-derived after change 2.
   That is 11 + 3 = 14 (13 under backend/src/test, 1 under backend/src/main) if exactly those three are added.
   files-modified.md must list the same set.

None of these touches a test body. Re-verification needs only `check:scala-quality`, a `git grep`, and a compile, or the
affected-set run if preferred.

### Non-blocking Suggestions

- DashboardPanelAclGrantsSpec's two EXPLAIN ANALYZE index-scan tests now run after 9 tests instead of 39, so on a smaller table.
  They passed in the executor's runs, in the shards and in my affected run, and the executor recorded them as planner-sensitive.
  If they flake in CI, that is the cause; it belongs in follow-up triage, not an inline fix.
- C10 also covers DashboardPanelAclGrantsSpec, PublicDashboardRoutesRowsSpec and FormSubmitRoutesFilesAndCounterSpec, which start
  with no cleaning helper because their originals never clean. The record covers them only in general terms ("fresh UUIDs per test").
  Naming each class explicitly would make the record verifiable line by line.
