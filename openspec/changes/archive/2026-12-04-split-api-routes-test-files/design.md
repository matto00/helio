## Context

Sub-wave 4e (HEL-1976). Fourteen files under `backend/src/test/scala/com/helio/api/` (the root package, `http`,
`protocols/*` and `routes/{auth,dashboards,mcp,panels,patchsets}`) are over ~400 lines (list and counts in
`ticket.md`, re-measured identical at the base eb0f0225e; nothing else in those packages is over 400). Precedents:
4c (HEL-1974, PR #1360, `openspec/changes/archive/2026-12-03-split-services-test-files/`) and 4d (HEL-1975, PR #1361,
`openspec/changes/archive/2026-12-04-split-patchsets-workspace-test-files/`, which passed its design gate and final
gate on the first round). Their scripts are in the main checkout's `.concertino/runs/HEL-1974/evidence/scratch/` and
`.concertino/runs/HEL-1975/evidence/scratch/`, and 4d's `evidence/split-method.txt` is in its archive. Earlier gates
refuted, in order: the DB-state premise, the weights formula, the feasibility of an oversized test body, weights
priced from STALE CI reports and stale PR-body numbers. This design addresses all five up front (D3, D6, D4, D6, D8),
exactly as 4d did.

Shapes measured at the base by the orchestrator (preamble = lines before the first top-level `should`/`when` block;
"cleans" = calls to a DB-cleaning helper or TRUNCATE/DELETE statements; the executor re-verifies each before moving
tests):

| File | lines | preamble | DB | cleans | tests |
|---|---|---|---|---|---|
| protocols/sources/DataSourceProtocolSpec | 410 | 20 | none (pure, JsonProtocols) | 0 | ~38 |
| routes/mcp/McpRefreshFamilyRoutesSpec | 417 | 232 | own | 16 | ~13 |
| routes/patchsets/PatchSetStaleCheckRoutesSpec | 420 | 217 | own, HelioRouteTest | 0 | ~15 |
| routes/auth/MfaApiRoutesSpec | 422 | 179 | own, HelioRouteTest | 19 | ~17 |
| protocols/assistant/AssistantProposalToolSchemasSpec | 428 | 42 | none (pure) | 0 | ~27 |
| protocols/pipelines/PipelineStepConfigCodecSpec | 485 | 17 | none (pure) | 0 | ~73 |
| ApiTokenAuthSpec | 572 | 265 | own, HelioRouteTest | 28 | ~25 |
| http/ExistenceNotLeakedRoutesSpec | 583 | 212 | own, HelioRouteTest | 0 | ~7 |
| routes/dashboards/DashboardPanelAclSpec | 658 | 235 | own, HelioRouteTest | 2 | ~41 |
| routes/dashboards/PublicDashboardRoutesSpec | 678 | 198 | own, HelioRouteTest | 0 | ~24 |
| routes/auth/GoogleOAuthRoutesSpec | 735 | 167 | own, HelioRouteTest | 22 | ~19 |
| routes/panels/FormSubmitRoutesSpec | 818 | 237 | own, HelioRouteTest | 2 | ~31 |
| AuditMutationInstrumentationSpec | 1,229 | 312 | own, HelioRouteTest | 36 | ~33 |
| ApiRoutesSpec | 3,742 | 224 | own, HelioRouteTest, JsonProtocols | 130 | 174 |

**ApiRoutesSpec, measured.** One `EmbeddedPostgres` started in `beforeAll` (line 69), a stubbed session lookup
(`findValidSession` override, line 134) behind `routes()`/`otherUserRoutes()`, a DB-backed `realSessionRoutes()`,
and `cleanDb()` (line 105) = `TRUNCATE TABLE resource_permissions, user_sessions, users, panels, dashboards,
data_sources RESTART IDENTITY CASCADE`. 128 of its 174 tests call `cleanDb()` as their first statement. The other 46
(listed with line numbers in the orchestrator's measurement, reproduced by the executor in its C4 record) are
4xx/401/404 probes on unknown ids, malformed bodies, missing credentials, catalog reads (`/api/pipeline-shapes`,
`/api/pipeline-step-catalog`), pagination validation and the retired-route 404s (HEL-904). There are 24 top-level
blocks; the first, `"ApiRoutes" should`, runs from line 224 to 2152 (~1,930 lines, 78 tests) and the other 23
(96 tests) run from 2153 to the end (~1,590 lines). (Corrected after the design gate: 24 top-level blocks, not 26;
the subject `"GET /api/auth/me"` appears twice, at lines 2797 and 3345, with different titles.) `cleanDb()` also
re-inserts the fixed users 99 and 98 that the stubbed sessions resolve to, so a class whose first tests run no
`cleanDb()` starts with an empty `users` table. `CASCADE` empties every table referencing the six named ones, but not
unrelated tables (e.g. audit or pipeline tables that do not reference them): a `cleanDb()` test can still read rows of
those that earlier tests wrote, so the D3 rule applies per test even here.

CI shards backend suites by `backend/project/test-suite-weights.tsv` (LPT, `TestShards.scala`; a suite with no row
gets the median weight). 4d's final PR CI (refreshed weights): "Compile and test" legs 340 / 524 / 510 / 453 s, the
slowest leg 471-532 s across runs, against the 560 s acceptance signal (660 s ci-sbt deadline). This wave adds more
per-class EmbeddedPostgres starts than 4d (ApiRoutesSpec alone needs about ten classes), so CI time is the main risk
and is measured (D6).

Sibling lane HEL-1961 (parked, branch `bug/bound-default-rest-read-heap/HEL-1961`, checked at 83556e0d2) touches
`api/routes/pipelines/DraftPreviewHeapSpec.scala`, `domain/connectors/DefaultRead*`,
`services/pipelines/DefaultReadRunLimitsSpec.scala`, `services/sources/RowCapReadPathsSpec.scala`,
`testsupport/PagingRunHarness.scala`, `.github/workflows/cd-backend.yml` and the weights file; none of the fourteen
files. The only expected conflict is `test-suite-weights.tsv`, resolved by keeping both sides' rows.

## Goals / Non-Goals

**Goals:** every one of the fourteen files, and every file this change creates, at or under 400 lines (aim
~250-350); the identical multiset of full test names and of (full name, outcome), identical assertions and identical
test count, proven by committed before/after records; the weights file names only suites that exist, priced with
per-class setup from the PR head's own CI run; each class owns its DB lifecycle.

**Non-Goals:** behaviour, flake or production-code changes (comment pointers in main code are updated, D7, no code);
files in other packages; shared `testsupport`/`testkit` helpers beyond a pointer comment; `.sql`/`.json` fixtures;
Flyway migrations; hand re-partitioning of CI shards; any Linear issue other than HEL-1976.

## Decisions

### D1 Spec split by behaviour group, subjects kept

As 4d D1. Where an original needs more than one test class, split at top-level `should`/`when` blocks first; a block
over ~350 lines (notably ApiRoutesSpec's `"ApiRoutes" should` block) is split into contiguous runs of tests that
share a feature (e.g. dashboards CRUD, panels CRUD, sources, duplicate/export/import), with the SAME subject string
repeated in each new class, so every full name `<subject> should <title>` is unchanged. Bodies move verbatim (no
assertion, fixture value, timeout or title change; C11 flake titles byte-identical). Relative order of tests inside a
new class follows the original. New classes are `<Original><Group>Spec` in the same package; the original class name
is kept for one group (the largest, unless D3 forces otherwise). Exact boundaries are the executor's measured call
within these rules, recorded with line ranges.

### D2 Shared lifecycle and fixtures move to a support trait/object, never copied

**Class-count rule (as 4c/4d D2).** Each extra DB-backed test class costs one EmbeddedPostgres start plus Flyway to
head. A DB-backed original becomes the FEWEST test classes that fit: first move its class preamble (lifecycle, vars,
stubs, seeders, route builders, assertion helpers) into support files; then, only if the tests still exceed ~400
lines with the class header, split the tests into behaviour-group classes. A support trait/object may serve a single
remaining test class when that is what brings the file to <= 400 lines; that support file is the cohesive "setup and
fixtures" group and the PR says so. Pure originals (`DataSourceProtocolSpec`, `AssistantProposalToolSchemasSpec`,
`PipelineStepConfigCodecSpec`; the executor confirms each starts no database) split by behaviour group freely.

Intended class count (the executor may differ by one per original with a stated reason): one test class each
(preamble to support) for `McpRefreshFamilyRoutesSpec`, `PatchSetStaleCheckRoutesSpec`, `MfaApiRoutesSpec`,
`ExistenceNotLeakedRoutesSpec` (7 tests, preamble 212); two each for `ApiTokenAuthSpec`, `DashboardPanelAclSpec`,
`PublicDashboardRoutesSpec`, `GoogleOAuthRoutesSpec`, `FormSubmitRoutesSpec`; about three or four for
`AuditMutationInstrumentationSpec`; about ten for `ApiRoutesSpec` (~3,500 test lines at ~350 per class), aiming at
the fewest that fit, e.g. about five or six from the `"ApiRoutes" should` block and four or five from the other 23
blocks grouped by area (auth register/login/logout/sessions/me; ownership and ACL enforcement; permissions, public and
editor/viewer access; panel type/content/binding/divider updates; config payload, pagination, retired routes). Pure
files: two each. Roughly twenty extra DB starts in total; measured per class (D5/D6).

A helper, value, stub, seed function or lifecycle moved out of a test class goes verbatim to one support file in the
same package: a `trait` (self-typed or extending as D3 says, importing `org.scalatest.*` types, never inline FQNs)
when it owns per-class state, an `object` when it is pure. A helper used only inside one class may stay there when
the class still fits. `private` widens only as needed (`protected`/`private[<pkg>]`). Duplicating a helper into two
files is a defect. A support trait may be shared only between classes from the same original. A preamble over ~400
lines is itself split over two or more support files.

### D3 DB lifecycle per class, DB-state rule per test

Each new DB-backed class gets its own fresh EmbeddedPostgres (through its support trait), started in its own
`beforeAll` and closed in its own `afterAll`, with the original setup statements in the original order. No class
depends on another having run; no JVM-wide shared database. Then:

- **DB-row order rule (applies to EVERY DB-backed original, per test).** A test that does not itself establish the DB
  state it reads (in ApiRoutesSpec and the other cleaning originals, a test with no leading clean; in every
  non-cleaning original, every test) may read rows, grants, sessions, audit events or counts an earlier test wrote.
  Such a test stays in the SAME class as every earlier test whose writes it can observe, in the original relative
  order, unless the executor shows it cannot observe them (fresh random ids/owners per test, assertions scoped to ids
  the test itself created, no global counts or "list all"/"latest" reads, an unknown-id 404 that no earlier write can
  turn into a hit). Watch items: ApiRoutesSpec's 46 non-cleaning tests and any test reading a table `cleanDb()` does
  not reach; `AuditMutationInstrumentationSpec` reads of audit rows (counts or "latest event"); `PublicDashboardRoutesSpec`,
  `ExistenceNotLeakedRoutesSpec` and `PatchSetStaleCheckRoutesSpec`, which never clean; session/token/MFA state in
  `ApiTokenAuthSpec`, `MfaApiRoutesSpec`, `GoogleOAuthRoutesSpec` (OAuth state rows) and `McpRefreshFamilyRoutesSpec`
  (refresh-token family rows); `FormSubmitRoutesSpec` dataset row counts and submit-key rows. Inverse risk: on a fresh
  DB a count can get SMALLER or a "no row" assertion vacuously true; that counts as dependence.
- For each DB-backed original, the executor commits a per-new-class record: which tests now run against a fresh DB
  that previously ran after others, and why none of their assertions depends on earlier rows (cite the per-test
  owner/id or the clean line). Where it cannot show that, the tests stay together.
- `HelioRouteTest` classes keep `HelioRouteTest` (no new implicit `ExecutionContext`/`Materializer`;
  `RouteTestBaseGuardSpec` forbids a direct `RouteTest` mixin). If inheriting a member makes an implicit ambiguous (4b
  and 4d hit `RouteTest.materializer` vs an inherited implicit `mat`), resolve it without changing which value is used;
  4d's confirmed resolution was a support trait that EXTENDS `HelioRouteTest` instead of self-typing it. Each such
  deviation is named in the evidence and the PR.
- `TempDirectorySupport`, `JsonProtocols` and any overridden `patienceConfig`, log capture or stubbed service moves
  with every class that needs it, unchanged.
- Class-level mutable state (vars, captured-call buffers, stub counters) may be split across classes only when no
  test reads an entry another test wrote; the executor states this per case.
- A test that passes only because of an order or shared-state dependency the split reveals is stopped and raised as a
  follow-up triage escalation, not fixed. Nested `when`/`should` structure is kept verbatim; a dynamically registered
  test moves with its whole loop and inputs.
- **Acceptance signal (D6):** every backend CI leg's "Compile and test" step <= 560 s. If a leg exceeds it, the PR
  states the numbers and the orchestrator raises it at the final gate; first check whether any original ended with
  more DB-backed classes than D2 intends (still <= 400 lines each) and merge those down. Shards are never
  re-partitioned by hand (HEL-1936 owns the re-measure).

### D4 Oversized test bodies

Every test moves whole. Before splitting, the executor measures the largest single test body (and largest contiguous
block of tests sharing a nested `when`) in each original and records it. A body that cannot fit in a 400-line file
with its class header moves verbatim into `private[<pkg>]` helper objects called in the original order from the same
single test (4b D4), with a concatenation proof in the evidence; the executor names each case. None is expected.

### D5 Proof of an unchanged test set (evidence replaces red-first)

This is a pure refactor: there is no red-first test (lane C12 does not apply; this evidence replaces it, and the PR
says so). The proof is 4d's D5 procedure, unchanged; records committed as `.txt` under this change's `evidence/` (raw
scratch in the main checkout's `.concertino/scratch/HEL-1976/`; 4c/4d scripts may be copied there and adapted):
1. Baseline before any file moves (untouched tree at the base): (a) the affected set (the fourteen suites) with
   `testOnly`, recording per-class wall time and `beforeAll` setup time (D6 input); (b) full `sbt testFull` in
   exact-partition shards (`HELIO_TEST_SHARD_INDEX`/`COUNT`, enough shards that each ends well under the 600 s Bash
   timeout; 4d used 8; `nice -n 19`, `-J-Xmx3g`). Record per-suite counts, totals, the sorted multiset of full test
   names and the multiset of (full name, outcome: succeeded / failed / canceled / ignored). Authentication of each run:
   move every `backend/target/**/test-reports` aside before EVERY recorded run (recorded); cross-check XML counts
   against ScalaTest's own summary in the captured log, re-run on mismatch; each log passes MISTAKES.md's own-worktree
   project-path check. A known flake failing is recorded and re-run, never fixed.
2. After the split: the same two runs, same shard count, same procedure. Sorted full-name multiset diff empty
   (committed), totals equal, (name, outcome) diff empty (or every difference a recorded known flake re-run green), and
   a redistribution table mapping each old suite to its new suites with counts.
3. Verbatim checks, every remaining difference explained: per test (body by full name, indentation-normalised) and per
   original file (multiset of trimmed non-blank non-test lines vs new files plus attributed support-file lines,
   ignoring package/import/class-header/brace-only lines and visibility widening). If the executor generates split
   files with scripts reading base blobs (`git show`), it names that in the evidence and the PR, and the evaluator
   re-proves the output verbatim independently.
4. Guards green, each named with its result: `npm run check:scala-quality`, the scalatest-name guard,
   `RouteTestBaseGuardSpec`, `EmbeddedPostgresStartGuardSpec`, `RlsTestRoleGrantsGuardSpec`, `OwnerIdGuardSpec`,
   `check:test-temp-dir-hygiene`, the `ScalaTestSummaryGuard`, and the pre-commit hook.
5. The final gate also compares the CI JUnit artifacts (full test names) of a base-tree CI run and the PR's CI run,
   counting only reports each run produced (per shard artifact, suite `timestamp` inside that attempt's own job
   window; a same-day filter is not enough).

### D6 Weights file

`test-suite-weights.tsv`: remove every replaced suite name, add each new one. First pass: the original weight split by
runtime test-count share plus the locally measured per-class setup for every new class. JUnit `time` excludes
`beforeAll`/`afterAll`, so after the PR's CI is green on the head that will be reviewed, EVERY row this change touches
is replaced with THAT run's fresh JUnit time + max(1.0 s, measured per-class setup), with a `#` comment naming the run
and the formula. Freshness is judged per shard artifact against that attempt's own job start/end, each suite must have
exactly one fresh report (checked and recorded), and the committed `evidence/ci-weights-refresh.txt` lists, per row,
the JUnit value, its report timestamp, shard/attempt and the setup term. The evaluator recomputes every row
independently from the same run's artifacts BEFORE the final gate. A weights refresh push itself triggers a new CI
run; the final head's run is the one whose leg times are reported (D8), and the rows stay priced from the run they
name.

CI runs only on `pull_request`, so the PR is opened as a draft before the final gate (said in the PR); if a push
creates no run, close and reopen the PR once. The PR records the four backend legs' "Compile and test" step times
against the 660 s deadline and the 560 s signal, and notes the effect on HEL-1936.

### D7 Name-pinned references

`git grep -w` each original class/file name across the WHOLE repo (weights file, `.github/workflows`, `scripts/`,
`MISTAKES.md`, `CONTRIBUTING.md`, `docs/`, `openspec/specs`, `backend/src/main` and `backend/src/test` scaladoc and
comments, `frontend/`, `e2e/`, `helio-mcp/`, tests that read a file by name), excluding `openspec/changes/archive`.
Known hits at the base include main-code scaladoc in `api/protocols/pipelines/PipelineStepConfigCodec.scala` and
`api/protocols/assistant/AssistantProposalToolSchemas.scala`, `e2e/auth-cookie-migration.spec.ts`,
`helio-mcp/src/oauth/familySeam.test.ts` and comments in many other specs. A pointer to a test that moved is updated to
its new class; one naming the original class for a test still in it is left. Comment-only edits outside the fourteen
files change no behaviour and must not grow any file past 400 lines. An `openspec/specs` line edit is a pointer fix,
not a requirement change (no delta). Never edit a Flyway migration file (checksummed). The hit list, the action per
hit, and every file touched outside `backend/src/test` are committed as evidence and listed in the PR.

### D8 PR body and evidence are re-derived from the final head

Every number in the PR body (before/after line counts, the number of files with pointer edits, the head CI run id and
the four leg times, the JUnit suite/test counts) and every committed evidence file that states head-dependent facts
(line counts, weights refresh) is re-derived from the FINAL head after the last commit, not carried from an earlier
cycle. The final gate checks them against that head.

## Risks / Trade-offs

- About twenty extra DB-backed classes add CI time on legs that ran 340-532 s in 4d: measured (D5/D6), mitigated by
  the fewest-classes rule and accurate weights; a leg over 560 s is reported and raised at the final gate (D3).
- ApiRoutesSpec's shared stubbed session and route builders must move to support files without changing which
  instance each test uses; a per-class instance is what the original already had (one class = one instance).
- HEL-1961 adds weights rows; a `test-suite-weights.tsv` merge conflict is resolved by keeping both sides' rows.
- A split can expose order-dependent tests (D3); those go to follow-up triage.
- `RowCapReadPathsSpec` "extract its head of rows inside the permit ..." is a known race (fix folded into HEL-1961);
  its failure on this PR's CI is a known flake under lane C11 (one rerun). `RowCapRunSpec`'s permit test is NOT a
  flake any more (HEL-1971); a failure there is a finding.

## Planner Notes

- Self-approved: `<Original><Group>Spec` naming; original name kept for one group.
- Self-approved: D2 fewest-classes rule (preamble to support first), as 4c/4d.
- Self-approved: ApiRoutesSpec grouped by area within the D3 rule, about ten classes; exact boundaries measured by the
  executor and recorded.
- HEL-1948's "fold in any open split ticket" AC: out of this lane's authority (driver: change no Linear issue other
  than HEL-1976); any such ticket noticed is reported in the PR, not closed.
- The branch, PR and commits name HEL-1976 only; the parent cleanup epic's id is never written.
