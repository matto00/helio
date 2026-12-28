## Why

Every backend test class that uses a database creates a new Postgres data folder and replays all 166 migrations (0.9 s here, about 1.9 s in CI, for about 880 classes). The cost grows with every migration. A trial on one CI-shaped shard cut the setup time of its database classes by 39.6% (73.5 s to 44.4 s; 13 s net once slower tests on a copy are counted), with 13 of its 64 compared classes not yet on the copy.

## What Changes

- `VerifiedEmbeddedPostgres.start` hands each class its own server on a **copy** of a data folder that this test process migrated and stopped cleanly once. The class's own migrate call finds nothing to do, so classes that only need today's schema need no edit.
- `VerifiedEmbeddedPostgres.startEmpty` is today's behaviour (a new, empty cluster), for classes that test migrations, migrate as another role, or need a server without Helio's schema. Those files change one call each and are listed with a reason.
- A test proves a copied database equals a migrated one (roles, grants, policies, FORCE settings, functions, sequences, history, seeded rows), and goes red on planted differences.
- A test proves nothing one class does to its server reaches the next class.
- The existing start guard also rejects an unlisted `startEmpty` and a staged migration on a copy.
- `CONTRIBUTING.md`: the embedded-postgres paragraph says how it works and has the right count.

## Capabilities

### New Capabilities

(none)

### Modified Capabilities

- `backend-embedded-postgres-isolation`: starts may use a copy of a prepared cluster; adds equality, isolation, freshness and guard requirements.

## Impact

Test code only: `backend/src/test/scala/com/helio/testkit/`, one-word edits in the opt-out test files, `CONTRIBUTING.md`. No product code, migration, build setting, CI group count or test removal. `backend/project/test-suite-weights.tsv` and `test-suite-setup.tsv` become out of date and are re-measured from CI runs after the merge.
