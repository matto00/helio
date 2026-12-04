## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD 5830558083e9263a8a453e094d963d0266e36b24 against the base 0af9138a626a05653548bd65d6ca39599180be42, which
`resolve-review-base.sh` resolved live (rc=0). The spawn-cwd guard printed READY. Raw scratch for every check below is in
the main checkout under `.concertino/scratch/HEL-1973/skeptic-final-1/`.

### What I verified (with evidence)

**1. Full `sbt testFull`, re-run by me in 8 exact-partition shards at HEAD.** I used my own wrapper (`skeptic-final-1/run.sh`).
Before each shard it moved every `backend/target/**/test-reports` aside (`reports-left-after-move=0` for all 8). Each shard
ran `nice -n 19 sbt -J-Xmx3g -batch -Dsbt.server.autostart=false testFull` with `HELIO_TEST_SHARD_COUNT=8` and the shard's
index, in the foreground. Wall times were 167/187/242/244/251/233/252/227 s.
- Shard 3's first run exited 1. One test failed: `RestApiConnectorDriverPendingGuardSpec` "does not reject a complete
  (non-pending) Connector -- regression guard ...". It hit `TimeoutException: Future timed out after [10 seconds]` while
  DNS-resolving `example.invalid` (the log shows `UnknownHostException` right after the timeout). That spec is in
  `domain/connectors`, which this diff does not touch (`git diff --name-only` has no connectors path). I re-ran shard 3
  (`sk-s3r`): exit 0. The failure did not reproduce, so I count it as a local DNS-latency flake, not a defect.
- My own analysis script (`skeptic-final-1/analyze.py`) checked each shard. Every shard had exactly 1 ScalaTest summary
  block, failed=0 and aborted=0. XML suites matched `Suites: completed`, XML testcases matched tests run plus canceled, and
  the project path was this worktree. Total: **926 suites, 11,727 testcases, 11,719 distinct names**. No suite appeared in
  two shards.
- The sorted full-name multiset vs the committed `evidence/baseline-full-names.txt` is **equal** (empty diff both ways).
- Outcomes (C6): 5 canceled tests (the 3 `HELIO_MEASURE=1` report-only tests, the 500 ms rows-path test and the 192 MB heap
  test). That is the same multiset as `evidence/baseline-full-canceled-lines.txt`. Failed, ignored and pending are 0. So the
  (name, outcome) multiset equals the baseline's.

**2. CI JUnit artifacts, base run vs PR run** (`skeptic-final-1/ci_compare.py`, output in `ci-compare.out`).
- Run 47242004105 was cancelled wholesale: every job is cancelled or never ran a step. The cause was a second
  `pull_request` run, 47242949683, on the same head 5830558083, which the concurrency group let replace it. I saw this in
  `gh run list` / `gh run view` before the orchestrator's correction arrived. **The PR's CI run is 47242949683.**
- Each artifact zip mixes this run's reports with reports restored from older runs. In base run 47214277147, shards 1-3 each
  hold a stale cluster stamped 22:09-22:16 (from another run). The fresh cluster starts at 22:21 or later. Counting only the
  fresh cluster (base: timestamp >= 22:17Z; PR: >= 01:25Z):
  - base: **908 suites** (218/230/230/230 per leg), **11,727 testcases**
  - PR: **926 suites** (222/234/235/235), **11,727 testcases**, no suite counted twice
  - The base-CI and PR-CI name multisets are **equal**, and each equals the committed local baseline.
- A looser window (1 h before run start) let the stale cluster in and gave a false 19,593. The tight window is what
  authenticates this comparison.

**3. CI status of run 47242949683 (head 5830558083).**
- frontend, security, docker-image, e2e-prod-build, backend (0)-(3) and e2e (2)-(8): success. frontend runs
  `npm run check:scala-quality` (ci.yml:141), so that guard is green in CI at HEAD.
- **e2e (1): cancelled** after 25.4 min (01:27:54 -> 01:53:17), which is the job's `timeout-minutes: 25` (ci.yml:643). Its
  log has 102 passed tests, 0 failed, and then `##[error]The operation was canceled.` **ci-complete: failure**, only because
  e2e (1) was cancelled. This change touches no frontend, e2e or runtime code; the only non-test files are two comment lines
  in `backend/src/main`. So this is the e2e leg wall-time problem ci.yml:636-641 already documents (slow legs on older
  runner CPUs). Run 47235922551's e2e (3) was cancelled the same way at 26.9 min. I re-ran nothing.

**4. C5: backend "Compile and test" step times in run 47242949683.** The jobs API returned zero steps for every job, so I
derived each step's duration from the job logs. The span runs from the step's `##[group]Run` line (the one containing
`--deadline 660`) to the next step's group line (`skeptic-final-1/steptime.py`, `ci-step-times.txt`):

| Leg | Step time | sbt elapsed | Suites | Tests |
| --- | --- | --- | --- | --- |
| backend (0) | **422 s** | 392 s | 222 | 2,415 |
| backend (1) | **403 s** | 375 s | 234 | 2,831 |
| backend (2) | **374 s** | 346 s | 235 | 2,960 + 2 canceled |
| backend (3) | **412 s** | 385 s | 235 | 3,516 + 3 canceled |

Every leg is under 560 s, and legs 1-3 are under the 4a baseline maximum (487 s). This run shards by the refreshed weights.
It also replaces 47235922551's unmeasured leg-0 bound (~531 s) with a measured 422 s.

**5. Does the weights refresh follow C5's formula?** I downloaded run 47235922551's four artifacts and kept only fresh
reports (timestamp >= 2026-12-04T00:00Z): 926 suites, none counted twice. For all 30 rows in
`evidence/ci-weights-refresh.txt`, three things hold within 0.0015 (`skeptic-final-1/weights_check.py`, 0 mismatches):
the claimed JUnit time equals that run's `testsuite time`, the new value equals JUnit + max(1.0, setup), and the `.tsv`
value equals the claimed new value. The setup values match `evidence/weights-first-pass.txt`.
`FlywayNonSuperuserMigrationSpec`'s row is unchanged, which is correct (one class, same name). Every one of the 31 suites
in the split family has a weights row, and no persistence row names a suite that does not exist. Two caveats, neither
blocking:
- Several retained-name classes take their setup term from a sibling class of the same family (e.g.
  `V100ZeroRootGuardNonSuperuserSpec` uses PreCheck's 1.8 s) rather than from their own measurement.
- The new `#` header line says "for the 31 suites", but 30 rows were refreshed.

**6. Design-level calls.**
- **D3/C4 per-class DB lifecycle.** All 13 support files are `trait`s holding the per-class state (`embeddedPostgres`,
  pools, repos, `beforeAll`/`afterAll`). There is no stateful `object`; the Flyway helper objects hold only the global `ec`
  and `await`. Every new spec class mixes in exactly one family trait. In `ConnectorRepositorySupport`, the lifecycle order
  (start, Flyway, roles and grants including `RlsTestRoleGrants.grantAndProve`, pools, repos; `afterAll` closes the pools
  and PG, terminates `typedSystem`, then calls `super`) matches the base file's `beforeAll`/`afterAll`.
- **C4 order rule.** I spot-checked the rule's riskiest premise. Base `PipelineRunRepositorySpec.scala:576-588` says the
  concurrency-cap tests use `freshOwner()` precisely because `systemUser` accumulates rows. So moving them to a fresh DB
  removes no dependency. The V94 RLS block and the 3.7/3.7a/post-mutation V100 order are kept as `c4-fresh-db-record.txt`
  states. The full sharded run and CI pass with the classes in their new partitions, which also exercises them out of
  their original suite order.
- **D4 Flyway restructure.** I checked it independently (`skeptic-final-1/d4_check.py`). I expanded each
  `FlywayNonSuperuser{Setup,Capture,Assertions}.*` call in the new test body inline, in call order, and compared the result
  with base lines 94-495. All 376 original trimmed lines match, in order. The only insertions are the
  `FlywayPreMigrationState(...)` return value, the `import pre._` line, and the test's opening and closing lines. The test
  is still one test with the same full name, and the same `try/finally` closes the same EmbeddedPostgres.
- **`implicit val mat` -> `val mat` in `V100ZeroRootGuardSupport`.** This is behaviour-neutral. pekko-http-testkit 1.1.0's
  `RouteTest.scala:63` defines `implicit val materializer = SystemMaterializer(system).materializer`. `typedSystem` is
  `system.toTyped`, so both resolve to the same `SystemMaterializer` extension instance. The only consumer,
  `DataSourceService`, declares its `Materializer` `@annotation.unused` (DataSourceService.scala:72). The
  ambiguity-compile-error reason recorded in `verbatim-check.txt` is consistent with Scala 2's specificity rule: the class
  member used to outrank the inherited one, but two inherited members from unrelated traits tie.
- **File lengths.** Every split, support and helper file is <= 400 lines; the largest is 332
  (`AgentMemoryRepositorySpec` and `DataSourceRepositoryListRowsAndSchemaSpec`). Among other touched files,
  `PipelineRunGuardIntegrationSpec.scala` is 408. Its edits are two same-line comment substitutions, so it did not grow;
  it is out of package and was already over the limit.
- **No duplicated helpers.** Class-level members defined in more than one split file belong to different original
  families, each with its own trait, which D2 allows. Within any one family no member is defined twice. The
  `alertPipeline*Id` pair is in both the Flyway helpers and the V94 fixture, but it was already in both originals at base
  (base Flyway spec :84-87).
- **Non-test edits (D7).** All are comment-only pointer retargets: two `backend/src/main` scaladoc lines, plus
  `DataSourceRoutesSpec`, `DatasetSchemaMigrationSpec`, two agents specs, two agents service specs and
  `PipelineRunGuardIntegrationSpec`. Each new target exists and holds the cited material: `tailsOf` is called in
  `V94OutputsMigrationTrunkOrderSpec`, the `agent_preferences`/`agent_memory` RLS sections are in
  `RlsOwnerTablesUploadsAndAgentSpec:96`, and the `insertRunIfUnderConcurrencyCap` race test is in
  `PipelineRunRepositoryConcurrencyCapSpec:160`.
- **Ticket-id hygiene.** The parent cleanup epic's id appears 0 times in added diff lines, commit messages and the PR
  title/body. All 5 commits are prefixed HEL-1973. The PR body has "Closes HEL-1973" and "Part of HEL-1948". It has no
  session link.

### Verdict: CONFIRM

The split preserves behaviour. I proved that on fresh ground truth: my own 8-shard full run, CI base vs PR JUnit, and the
D4 equivalence. Every file is within the limit, the weights follow C5's formula, and every backend leg is well under 560 s.
No code change is requested.

**Condition the orchestrator owns (not a code change):** the "CI green" acceptance criterion is **not yet met** at
5830558083. ci-complete failed only because e2e (1) was cancelled at its 25-min job timeout with 102 passed and 0 failed,
on a change with no frontend or runtime code. Do not merge until a re-run of that leg (or the whole run) gives a green
ci-complete on this head. If the re-run fails a test rather than timing out, that overrides this CONFIRM.

### Non-blocking notes

- **PR body at delivery.** It is still the draft, so the ticket's PR-recording ACs need these added:
  - the before/after line-count table (`evidence/line-counts-{before,after}.txt`)
  - shard timings from run **47242949683**: 422/403/374/412 s step, 392/375/346/385 s sbt elapsed. Use these, not
    47235922551's 324/428/539 s with leg 0 only bounded.
  - the CI JUnit comparison: base 47214277147 has 908 suites and the PR run 926; both have 11,727 testcases with equal
    name multisets, counting fresh reports only.
  - the HEL-1936 note: +18 suites, each starting its own EmbeddedPostgres; the cost is in the weights; the legs stayed
    374-422 s.
- `test-suite-weights.tsv` header comment: "for the 31 suites" should say 30 refreshed rows (+ Flyway unchanged).
  Cosmetic.
- `PipelineRunRepositoryConcurrencyCapSpec.scala:22-31`: the comment moved verbatim and still says "this file's
  PRE-EXISTING tests", which now live in `PipelineRunRepositorySpec`. The evaluator noted this already. Optional.
- `DataSourceRepository.scala:1212` scaladoc says the spec "can exercise" `persistMigrationAction` directly. No test calls
  it, neither at base nor at HEAD. The pointer was already stale and was only retargeted. Not this PR's defect.
- Possible flake: `RestApiConnectorDriverPendingGuardSpec` "does not reject a complete (non-pending) Connector ..." timed
  out locally once (10 s `Await` around a DNS lookup of `example.invalid`). It passed on re-run and in CI. It is not on
  C11's list; triage at the driver's discretion.
- Gate defect check (CON-160): no report I drilled into discloses unsound evidence mtimes. My CI-artifact filtering rests
  on the self-describing `testsuite timestamp` attribute, plus the 908/926 suite counts matching the local runs. It does
  not rest on file mtimes.
