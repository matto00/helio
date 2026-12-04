## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 0af9138a626a05653548bd65d6ca39599180be42. The change dir is untracked. Paths below are under
`backend/src/test/scala/com/helio/infrastructure/persistence/` unless stated otherwise.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/split-backend-test-files-4b/HEL-1973`.
- **File list and counts:** `find backend/src/test/scala/com/helio/infrastructure -name '*.scala' | wc -l` filtered to
  over 400 lines gives exactly the 13 files in `ticket.md`, with identical counts. They sum to 8,744. Nothing else in
  the package is over 400 lines.
- **Single-test Flyway spec:** `FlywayNonSuperuserMigrationSpec.scala` has one test (`:91`). Its body runs from about
  `:92` to `:497`, about 405 lines. It is preceded by a 77-line scaladoc (`:9-76`) that forbids reordering or
  simplifying the V98 comparison. The sections are marked with `// ──` at `:96`, `:118`, `:129` and `:277`. It pins
  to V118 first (`:281-288`). Five `var`s (`:206-210`) are assigned in the seed section and read after the migration.
  D4's description of this test is accurate.
- **V94 `beforeAll`** (`pipelines/V94OutputsMigrationSpec.scala:128-297`): migrates to V93 as **the `postgres`
  superuser** (`:131-138`), loads the dump, captures state, migrates **to V118** (`:243-250`), then sets up roles and
  pools. Design Context says "migrate to V93 as a non-superuser ... migrate to latest" and "every test only reads the
  result". The first two claims are wrong but harmless, because the block moves verbatim. The third is wrong and
  load-bearing (CR1).
- **V94 tests write to the shared class DB:**
  - The test "deny a non-owner from seeing another owner's Output ..." (`:961-980`) INSERTs `hel904-rls-output-1`.
    Three later tests read that row: "prove itself red ... outputs_select" (`:982-999`) and "allow a granted ... read
    outputs ..." (`:1052-1067`) both depend on it.
  - `:984`/`:991` and `:1018`/`:1025` DROP and re-CREATE RLS policies.
  - `:1042`/`:1059` INSERT grants.
  - `:586`/`:613`/`:618`/`:625` mutate the real 20-step pipeline.
- **Lifecycle classification is wrong for three files.** Design Context lists `ConnectorRepositorySpec`,
  `PipelineRunRepositorySpec` and `PipelineStepRepositorySpliceSpec` under "`cleanDb()` between tests". A grep for
  `cleanDb|TRUNCATE|DELETE FROM` finds no cleanDb in any of them. `pipelines/PipelineRunRepositorySpec.scala:577-587`
  says it outright: "no `cleanDb()` exists in this spec", and `systemUser` has "50+ accumulated non-terminal
  `pipeline_runs` rows ... from EARLIER tests in this same file". The cleanDb-per-test claim does hold for
  `RlsOwnerTables`, `RlsSharingAware`, `RlsPrivilegedDml`, `DataSourceRepository` and `AlertEventRepository`.
- **Weights and timing:**
  - `backend/project/gen-test-suite-weights.py:7` says "JUnit `time` excludes beforeAll/afterAll". Current rows:
    `V94OutputsMigrationSpec 2.182`, `FlywayNonSuperuserMigrationSpec 6.920` (the same Flyway + dump work done inside
    a test), `PipelineRunRepositorySpec 12.150`.
  - The CI matrix has 4 legs (`.github/workflows/ci.yml:237-242`).
  - 4a's CI leg times were 396, 463, 473 and 487 s (`openspec/changes/archive/2026-12-03-split-backend-test-files/evidence/ci-weights-refresh.txt`).
  - `TestShards.scala:65-66` gives a suite with no weight row the median weight.
- **Guards named in D5.4 exist:**
  - `RouteTestBaseGuardSpec`, `EmbeddedPostgresStartGuardSpec` (`testkit/`), `RlsTestRoleGrantsGuardSpec` and
    `OwnerIdGuardSpec` are present (`git ls-files`).
  - `check:scala-quality` and `check:test-temp-dir-hygiene` are in the root `package.json:45,47`.
- **Lifecycle shapes of the other suites match:**
  - `V98PipelineRootsMigrationSpec` is `BeforeAndAfterEach` and also starts EmbeddedPostgres inline at `:226`, `:338`
    and `:377`.
  - `V100ZeroRootGuardNonSuperuserSpec` and `DataSourceReferenceGuardNonSuperuserSpec` set up their DB in
    `beforeAll`/`afterAll`.
  - `ConnectorRepositorySpec` holds a per-class `testEnv` master-key map (`:61`) and its own `typedSystem` (`:41`, terminated at `:117`).
- **The D5 proof against dropped, renamed or duplicated tests:** the sorted multiset of full names catches a dropped
  test (one entry fewer), a renamed one (one entry out, one in), and a duplicate left behind by a copy instead of a
  move (one entry more). It also catches a class that is never discovered, for example one accidentally declared
  `abstract` or as a trait, because all its names go missing. Equal totals plus the per-test body check close the
  remaining gap. It does not catch a test that is still registered but now reports as ignored or canceled; see the notes.

### Verdict: REFUTE

### Change Requests

1. **Correct the D3 DB-state premise and extend its order rule from class-level vars to DB rows.**
   - Fix Design Context:
     - `ConnectorRepositorySpec`, `PipelineRunRepositorySpec` and `PipelineStepRepositorySpliceSpec` have no
       `cleanDb()`. Their DB accumulates across tests (`pipelines/PipelineRunRepositorySpec.scala:577-587`).
     - `V94OutputsMigrationSpec` tests are not read-only (`:961-1067`, `:577-629`).
   - D3 currently protects only "class-level mutable state". Add an explicit rule for any class that does not clean
     between tests: a test that reads DB rows or a DB state another test wrote stays in the same class as that writer,
     in the original relative order. Name the known case: `hel904-rls-output-1`, created at `:961` and read at `:982`
     and `:1052`.
   - For each of the four non-cleaning originals, the executor states which tests moved to a fresh DB, and confirms
     that no moved test's assertions depend on earlier tests' rows. Example: anything counting `systemUser` runs in
     `PipelineRunRepositorySpec`.
   - Without this, a split can silently change what a test runs against while the name-multiset proof stays green.
2. **Fix D6's final refresh: it drops the setup cost D6 itself adds.**
   - JUnit `time` excludes `beforeAll` (`backend/project/gen-test-suite-weights.py:7`). So "EVERY row replaced with
     JUnit time (+1.0 s)" erases the per-class EmbeddedPostgres + Flyway + pg_dump cost from the first pass. That cost
     is about 5-6 s per V94 class, judging by `FlywayNonSuperuserMigrationSpec`'s 6.92 s for the same work done inside
     a test.
   - Specify that the refresh keeps the measured `beforeAll` cost for any class where it exceeds the 1.0 s allowance:
     refreshed = JUnit time + max(1.0, measured setup).
   - Replace D3's "pushes any one CI shard toward the 660 s deadline" with a numeric acceptance signal based on CI
     "Compile and test" step times. Example: every leg ≤ 560 s, or no leg more than N s above the 4a baseline of
     396-487 s. The V94 class-count decision then has a testable trigger.
3. **D4 cannot be done as written within the line limit and the visibility it names.**
   - The body is about 405 lines (`FlywayNonSuperuserMigrationSpec.scala:92-497`). "A support object (or trait)"
     holding all the sections verbatim would itself be over 400 lines. State that the sections are spread over two or
     more support files, each ≤ 400 lines, or that some sections stay in the spec.
   - "Private helper methods on a support object" cannot be called from the spec class. Specify
     `private[persistence]` (or the trait form).
   - Keep the rule that the scaladoc at `:9-36` stays with the class, and add a pointer from it to the helper that now
     holds the pipeline-count comparison.

### Non-blocking notes

- D5: also compare the multiset of (full name, outcome: succeeded, canceled or ignored) before and after, not only the
  names. A moved test that starts to cancel (an `assume` against a different setup) or is now ignored would keep its
  name and pass the name diff.
- Design Context's V94 summary ("as a non-superuser", "migrate to latest") is inaccurate: it is the superuser and it
  targets V118 (`:131-138`, `:243-250`). This is harmless because the block moves verbatim, but correct it so the
  executor is not misled.
- `V94OutputsMigrationSpec`'s RLS block (`:958-1069`, about 112 lines) is small enough to stay whole in one class.
  Recommend that the design say so.
