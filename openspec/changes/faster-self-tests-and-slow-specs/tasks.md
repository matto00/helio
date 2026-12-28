## Standing Constraints

- [C1] Same faults caught: every shortened or removed test has a recorded red run on a deliberate fault that hits the branch it exists for.
- [C2] Tests about sign-in, permissions, row-level security, secrets, billing or data loss are not removed without the owner's yes for that class.
- [C3] One run per code version: heavy gates go through gate-run.sh, and a recorded pass is reused, not repeated.
- [C4] Timings: each measured at least twice, nothing else heavy of ours running; runner output saved whole.

## 1. Baseline

- [x] 1.1 Before-timings: credential self-test, dev-data self-test, sbt hang self-test, D3 specs, D6 classes (2 runs each; CI medians beside them)

### Backend

## 2. Backend specs

- [x] 2.1 D5: DatabaseConnectionTimeoutSpec reads the pools of the real application.conf; red with each line deleted
- [x] 2.2 Shared helper that starts a group of waiting cases together (contract in D3), its own small spec; the three deadline specs use it
- [x] 2.3 DraftPreviewHeap, RequestCpu, DefaultReadHeap, BigQueryReadHeap, OutputHistoryCostMeasurement, RestRowShapeCorners
- [x] 2.4 WebhookAutoRunPileup, AutoRunTwoInstanceDeadline, OutputHistoryBatchedThin, DraftPreviewLimiterAuth
- [x] 2.5 WideSchemaStepClaim, SourceRowsSampleBusy, WebhookIngestCapacity; move the 408 checks, then drop the Bounds copy
- [x] 2.6 One red run per D3 row on its deliberate fault; overlap specs 5 green runs with a heavy JVM beside them

## 3. Finished migrations

- [x] 3.1 Move every "live part first" row of the D6 table; each red on a temporary migration that drops it
- [x] 3.2 Re-read each class of the D6 removal list, then remove it with its unused support code; reword comments that name it
- [x] 3.3 Check every removed class against removal-approvals.md, and each moved check red before its class goes

### Scripts and CI

## 4. Self-tests

- [x] 4.1 D1: forced-skip run goes straight to the summary; remove only proven duplicate baseline scans; red runs
- [x] 4.2 D2: psql.cjs owns and clears its timer; extended case; the time limit still kills a stuck psql
- [x] 4.3 D4: needed-script with selftest, ci.yml step in backend-compile, updated leg guard and its selftest, comments in ci.yml, docs/ci-main-reuse.md

## 5. Commit hook

- [x] 5.1 Measure which hook checks open files under openspec/changes/
- [x] 5.2 scripts/precommit-scope.mjs and its selftest (reports only, mixed, rename out and in, code inside, deletion, empty, merge, amend, partial commit, linked worktree, git failure)
- [x] 5.3 .husky/pre-commit and the two parity rules with their selftest cases; both selftests run in CI's frontend job
- [x] 5.4 One real report-only commit and one real mixed commit through the hook, with times; gate isolation transcript

### Tests

## 6. Proof

- [x] 6.1 After-timings, and the before/after table in evidence/timings.md
- [x] 6.2 Shard headroom check; CONTRIBUTING.md and MISTAKES.md where they describe what changed
- [x] 6.3 Lint, format, type checks, script selftests touched, and ONE full backend suite on the final code
  (ran first: the changed specs and the users of changed support files, `evidence/green-d6.txt`. The full suite ran on
  HEL-542's batch branch after this change and `main` were merged into it: 7 local shards, 16,617 passed, 0 failed, with
  lint, format, type checks and the script selftests; shard headroom in `evidence/shard-headroom-batch.txt`)
