# HEL-2301: Backend tests: copy a ready-made database for each test class instead of building one

## Description

Owner approved, 2026-12-27, after the test audit (HEL-2297). 881 backend test classes each start their own database and run every migration, about 1.9 s each. That is a third of the backend test work, and it grows with every migration. Copying a prepared database could save about 400 s per CI run (estimate).

* Try it on one test group and report the measured saving first.
* Each class still gets its own clean database, with the same roles and row-level security as today.
* The prepared copy is rebuilt when any migration changes. An old copy must never be used.
* Classes that test migrations or change server settings keep their own database. The audit counts about 90.

## Acceptance Criteria

- The saving is measured.
- A leak between two classes would fail a test.
- `CONTRIBUTING.md` says how it works. That file says about 110 classes start a database; correct it.

## Driver brief (binding additions)

- Trial on one test group first (before and after, same machine and worker count, at least two runs each). If the saving is under a third of that group's setup time, stop and report.
- Prove a copied database equals a migrated one: roles and attributes, grants, policies, settings, extensions, sequences, flyway_schema_history. Compare catalog dumps and assert they are not empty.
- An old copy is never used; a half-written copy is never picked up; two JVMs and two worktrees at once are safe. Plant each case.
- Never copy a data folder whose server is running or was not shut down cleanly.
- Measure size and peak with two JVMs; delete each class's copy when the class ends.
- Prefer one shared place over edits in every file. List the classes that keep their own database and how they were found (a grep alone misses some).
- A cheap guard keeps new classes from quietly running every migration again.
- Say which CI weights must be re-measured; do not change group counts.
- No product code, no migration, no test removals. CONTRIBUTING.md edits only in the embedded-postgres paragraph.
