## Standing Constraints

- [C1] No product code, no migration, no build.sbt or CI group change, no test removed or weakened. CONTRIBUTING.md: only the embedded-postgres paragraph(s).
- [C2] A class may use the copy only if the census shows a complete one-go migration of database `postgres` by `postgres` as the first change to its cluster. Never decide by "it passes".
- [C3] One run per code version, through the driver's gate-run.sh; at most 2 test processes, nice -n 19, HELIO_TEST_JVM_XMX=2g, SBT_OPTS=-J-Xmx6g, one sbt at a time.
- [C4] Local only: no push, no PR, until the driver gives the CI slot.
- [C5] Files this change creates or grows stay under about 400 lines.

## 1. Census on today's code

- [x] 1.1 Throwaway patch (not committed): statement log (`log_statement=all`) per class. Prove the derivation on the five known kinds of class (D5) first, then run the whole suite in shards once; keep the log-derived table
- [x] 1.2 Derive the opt-out list per class and file; cross-check against the trial's 65 failures, the known vacuous passes, `.target(` and every file that calls `start(` (a file with no census record is classified by reading it); explain every disagreement; save table, method and script under `evidence/`

## 2. Helper

- [x] 2.1 `PreparedCluster`: build, clean-stop check, copy, delete (D1, D2, D3)
- [x] 2.2 `start` on a copy, `startEmpty` for today's behaviour, sharing `startWith` (D3, D4)
- [x] 2.3 Switch the opt-out files to `startEmpty`

## 3. Tests

- [x] 3.1 Equality spec with planted differences (D7)
- [x] 3.2 Isolation spec in both orders, with recorded red run (D8)
- [x] 3.3 Build-fault and folder-deletion tests (D9)
- [x] 3.4 Guard: list, staged migration, locale; each rule red on a planted fault (D6)

## 4. Documents and measurement

- [x] 4.1 `CONTRIBUTING.md` embedded-postgres paragraphs: how it works, when to use `startEmpty`, the trap of a staged migration on a copy, the count
- [x] 4.2 Repeat the shard measurement on the final code (same shard and settings as the trial, today's code against this one, two runs each) with setup, test time, net, wall time and `/tmp` peak; `DraftPreviewHeapSpec` alone, three runs per mode, cause or spread named
- [x] 4.3 One full backend suite on the final code; compare the number of tests per class with the census run
