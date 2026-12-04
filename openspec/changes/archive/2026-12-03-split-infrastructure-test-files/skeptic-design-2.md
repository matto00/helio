## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 0af9138a626a05653548bd65d6ca39599180be42. The change dir is untracked. Paths are under
`backend/src/test/scala/com/helio/infrastructure/persistence/` unless stated otherwise.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/split-backend-test-files-4b/HEL-1973`.
- **File list:** a fresh `find ... -name '*.scala' | wc -l` filtered to more than 400 lines lists exactly the 13
  files in `ticket.md`, with the same counts.
- **Round 1 CR1 (DB-state premise and DB-row order rule): addressed.**
  - Design Context now lists Connector, PipelineRun and PipelineStepRepositorySplice as non-cleaning. A grep for
    `cleanDb|TRUNCATE|DELETE FROM|beforeEach` confirms this:
    - Connector's only hit is a `GRANT ... TRUNCATE` at `:89`.
    - PipelineStepRepositorySplice's only hit is a single-row delete inside a test at `:254`.
    - PipelineRun's only hit is the comment at `:584`.
  - The V94 description now matches the source: `beforeAll` at `:128`, V93 as the `postgres` superuser at `:131-138`,
    pinned to V118 at `:243-250`. The RLS block starts at `:958` and its tests are at `:961`, `:982` and `:1052`.
  - D3 adds the DB-row order rule, keeps the RLS block whole, and requires a committed per-class record. Tasks C4
    mirrors this.
- **Round 1 CR2 (weights refresh): addressed.**
  - D6 now uses JUnit time + max(1.0, measured per-class setup). `gen-test-suite-weights.py:7` confirms that JUnit
    `time` excludes beforeAll.
  - D3/D6 now give a numeric acceptance signal: every leg ≤ 560 s, against the 4a baseline of 396-487 s. Tasks C5 and
    3.6 carry it.
- **Round 1 CR3 (D4 feasibility): addressed.**
  - D4 now says `private[persistence]` support objects, spread over as many files as needed so that every file is
    ≤ 400 lines. It also keeps the scaladoc with a pointer, and keeps the `try/finally` around the same
    EmbeddedPostgres.
  - The facts match the source:
    - The single test is at `:91`.
    - The section markers are at `:96`, `:118`, `:129` and `:277`.
    - The scaladoc ends at `:76`.
    - Migration goes to V118 (`:288`) and then to latest (`:479`).
    - The embedded DB is closed at `:496`.
- **Round 1 notes adopted:** the outcome multiset (D5.2 / C6) and the V94 Context correction.
- **4a scratch scripts exist** at `/home/matt/Development/helio/.concertino/runs/HEL-1948/evidence/scratch/`
  (listing read).
- **Gap check on the new DB-row rule.** The rule's list of non-cleaning originals has four entries. Two more
  originals also never clean between tests:
  - `V100ZeroRootGuardNonSuperuserSpec`: its only `DELETE FROM` is a per-fixture delete at `:194`.
  - `sources/DataSourceReferenceGuardNonSuperuserSpec`: zero hits.

  V100 has a real cross-test DB-state dependency:
  - The test "post-mutation sanity: the guard is back in its correct V100 state ... after both mutation tests"
    (`:403`) checks what 3.7 and 3.7a (`:362`, `:387`) restore.
  - On a fresh DB it would pass vacuously.

  I checked whether this can bite under the design as written:
  - D1 splits only at top-level blocks unless a block is over ~350 lines.
  - V100's first block (`:270-~424`) is about 155 lines and its second starts at `:489`. So all three tests
    necessarily stay together.
  - DataSourceReferenceGuard's blocks (`:246`, `:345`, `:365`, `:504`, `:621`, `:696`) are each under 150 lines.
    Every test seeds fresh `uuid()` users and sources, and its counts are id-scoped (`:220`, `:226`, `:236`).

  So the omission does not produce a wrong split here. It is recorded as a non-blocking note below.

### Verdict: CONFIRM

### Non-blocking notes

- Extend D3's DB-row order rule (and C4) to `V100ZeroRootGuardNonSuperuserSpec` and
  `DataSourceReferenceGuardNonSuperuserSpec`, which also do not clean between tests. Name V100's "post-mutation
  sanity" test (`:403`) as a known case that must stay in the same class as, and after, 3.7 and 3.7a. With D1's block
  rule this holds anyway. The executor's per-class fresh-DB record should cover these two originals too.
- Design Context says the Flyway test body is "~410 lines" and D4 says "~405". The measured span is `:92-497`.
  This is cosmetic.
