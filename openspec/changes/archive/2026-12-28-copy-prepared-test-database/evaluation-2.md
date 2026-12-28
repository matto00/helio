## Evaluation Report — EVAL_CYCLES=0 (evaluation-2.md)

Reviewed: `c79d736a08ee9661c5a0da00f3a769187c225498` (HEL-2301 and HEL-2299 combined) against the live-resolved base `c0708b141`.
New since the two earlier passes: both merges, the `PreparedCluster` deletion change, the shard weights and the records.
I ran no full suite.

### Evidence I relied on

- **Reused:** all gate records of the current code key (`9d53e565`): 12 backend shards, 6 browser batches, script checks. Every log
  matches its recorded hash. The commit hook run on the same code (`commit-x2-weights.txt`) shows lint, type checks, format and jest green
  (1432 + 14223 tests).
- **New:** a shutdown probe (18 processes), `hel1632` on main's code, a delayed-reply probe, a regeneration of the weights table, and my own
  comparisons of the merges, the JUnit files and the cancelled tests.

### Phase 1: Spec Review — PASS

**1. The merges.** Nothing was lost or brought back.
- Every file changed on only one side is byte-identical to that side, except the files the merge meant to change: the testkit files for the
  dropped list entries and the new deletion code, and the change-folder records.
- Of the files both sides touched, main's 12 deletions are kept. `V119MigrationHarness` takes main's text plus `startEmpty`.
- Outside `testkit/`, all 61 changed backend files differ from main only by `start(` becoming `startEmpty(`.
- **Classification of main's tests:** main added 24 test files and changed 57. Only `SnowflakeSourceRoutesSpec`, `SnowflakeSourceServiceSpec`
  and `BilledReadsFixture` start a database themselves. Each migrates in full as `postgres` straight after the start, so a copy is right. The
  other new ones use `RunServiceHarness` or `GoogleSheetsGrantFixture`. No changed file gained a staged migration or a statement before one. No
  file on a copy contains `.target(`.

**`changed-files.md`:** the declaration for the squash script lists exactly the 168 files of the diff. See note 2 for a stale section.

### Phase 2: Code Review — PASS

**2. Deletion registered before the build.** Correct.
- I ended a real test process 17 times, at 150 ms to 3.4 s after the first start was asked for, with three starts at once: before `initdb`,
  during it, in the middle of the migration (V17 and V165 were cut off), and with three open copies.
- **After every exit no Postgres server was running and no data was left.** An exit took at most about 0.4 s longer than asked.
- Up to two **empty** `epgprep*` directories can stay behind when the exit falls inside the build (note 3).
- The order against zonky's own hook does not matter. The stop goes by data directory and is confirmed before the delete, and zonky never
  deletes the prepared folder.
- `PreparedClusterSpec` takes 6.6 s, as before the change. The new case is red without the change (`red-build-exit.txt`).

**3. Cancelled tests.** The claim holds.
- From the raw logs, the same 26 tests (by file and line) are cancelled in the combined run, the run on `624178985` and main's CI run.
- I read every `assume` and `cancel`. Each depends on an environment variable, openssl, a loopback address or Guava. The one that looks like
  database state (`tlsPostgres.isDefined`) depends on openssl alone: a failed server start throws there.
- Per test, local JUnit against main's CI: only the 16 net new testkit tests differ. Totals: 16633 passed, 0 failed, 26 cancelled.

**4. Shard weights.** Correct by G12.
- My regeneration gives the committed table, row for row; only the order of the run ids in the header comment differs.
- The filtered reports (59 runs, 826 reports) hold no removed test and lost no other result.
- The test list at HEAD equals the list that was used (1769 tests).

**6. `CONTRIBUTING.md`.** Accurate. 385 files start a server ("about 380"). The rules for `start` and `startEmpty`, the trap and the guard's
limits match the code.

### Phase 3: UI Review — PASS (tests only, no product code changed)

**5. `hel1632` "an Output below an AI step shows its saved data labelled stale".** This branch is not the cause.
- **On main's code** (detached worktree at `c0708b141`, this lane's servers) the same test fails 2 of 2:
  `/home/matt/Development/helio/.concertino/scratch/HEL-2301/eval2-hel1632-main.txt`.
- **Cause found: the test is wrong and passes only by timing.** Its pipeline has never run, so the server answers `materialized: false`. Since
  HEL-2272 (#1596) the page then shows "No saved data yet" and no "stale" label, which is the intended behaviour and has its own jest test.
  "Stale" and the caption are on screen only until that reply arrives.
- **Proof:** with the reply delayed by 4 s, both expected texts are visible for those 4 s and then go. Without the delay they never show
  (`eval2-rows-probe.txt` in the same folder).
- So it can also fail in CI, on main or on this pull request, whenever the reply is fast.

The other five browser batches passed, and batch 02 failed only on this test. The servers I started are stopped.

### Overall: PASS

### Non-blocking Suggestions

1. **Fix the `hel1632` test, preferably in this pull request**, because it can turn its CI red. Either expect "No saved data yet" and no
   `Output is ...` label, or answer the rows request in the test with a saved row (`materialized: true`) and keep the "stale" assertions. The
   second keeps what the title says. Then replace "Cause not found" in `leaner-browser-tests/timing.md`.
2. `changed-files.md`, section "One-word edit", still names the 12 files that main deleted (`V96...`, `V98...`, `V106...`, `V114...`, `V117...`,
   `V118...`, `V148...`, `DatasetRowsReader...`, `PipelineOnlyPanelBinding...`, `SoftenAppearancePresets...`, `SqlSourcesTlsMode...`). Remove them.
3. `PreparedCluster.build`: a second waiting start that begins a build while the process is ending creates its folder and then cannot register the
   deletion, so an empty directory stays. It costs nothing. The comment "leaves nothing" could say "no data and no server".

### Refused call

One Bash call was refused by the guard ("kill targeting pid 1 or every process (-1)"). It contained `kill -0 $(head -1 <dir>/postmaster.pid)`, a check
whether servers of three old `/tmp/epg*` folders are alive. I did not repeat that check. The folders date from 24 and 25 December, before this
branch.
