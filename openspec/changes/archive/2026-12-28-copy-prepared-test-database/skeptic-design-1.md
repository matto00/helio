## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed: HEAD 6c2a8d73f3579ed4ac456217ebba6676525a877a plus the uncommitted change folder. No full suite run.

### What I verified (with evidence)
- **Prior reports:** `prior-reports.sh` printed `READY count=0`.
- **zonky claims (D2, D3), read in the 2.0.7 source jar:** `initdb` runs when `cleanDataDirectory || no postgresql.conf`; server settings are `-c` start arguments; `close()` logs and swallows a failed stop, and deletes only when `cleanDataDirectory`. The start with false plus reflection back to true is therefore needed. `cleanUpFailedStart` does read `epg-lock`, `postmaster.opts` and `postmaster.pid`, so leaving them out of the copy is right.
- **Clean-stop check (D2), own probe with the embedded 14.10 binary:** state at offset 16 is 1 after a fast stop, 6 while running, and still 6 after an immediate stop, where `postmaster.pid` is also gone. So the DBState check is necessary, and the pid check alone would not be enough.
- **Trial numbers, recomputed from `analysis.txt`, `per-class.tsv`, `micro.txt`:** 73.5 s to 44.4 s (39.6%, pairs 40.3 and 38.8), 915 ms to 185 ms, test time 165 to 181 s, `DraftPreviewHeapSpec` +9.7 s, median +0.056 s. All correct. The other lanes' JVMs in `forks.txt` look idle (flat memory); `off1/forks.txt` is empty, so overlap for that run is not recorded.
- **Vacuous passes:** `PipelineStepsOpCheckSeededRowsSpec` and `UserTierMigrationSpec` are staged with `.target(`, are absent from the 65 failures, and would test nothing on a copy. The remaining `.target(` files outside the failure list are six shared supports or a non-database use (`S3ObjectStoreClientSpec`).
- **Census log level (D5), own probe:** with `log_statement=ddl`, `CREATE ROLE ctl_plain` and `GRANT` were logged (positive control); `DO $$ BEGIN CREATE ROLE ctl_in_do; END $$` was **not**, although the role existed afterwards.
- **Counts:** 393 files call `VerifiedEmbeddedPostgres.start(`; `CONTRIBUTING.md:251` holds the "~110" to correct.
- **AC coverage:** saving measured (trial, 4.2); leak test (D8, 3.2); CONTRIBUTING (4.1). Equality, freshness, half-written copy, two processes and the guard each have a task. No scope drift, no product code.

### Stated selection criterion
"The prepared folder lives for one test process. [...] Nothing is looked up on disk, so an old copy, another worktree's copy or another process's half-written copy cannot be found at all, and no cache key is needed."
For default against opt-out: "the common case is the default and needs no edit."

### Verdict: REFUTE

The approach is sound: per-process folder, clean-stop check, equality and isolation specs. The census, which C2 makes the only authority for who may use a copy, has two proven blind spots. The guard has one gap and the net saving is not stated plainly.

### Change Requests

1. **D5 and task 1.1: `log_statement=ddl` cannot answer "what came first".** Postgres logs `DO` blocks only at `all`; the probe above shows a role created inside a `DO` block is invisible at `ddl`. `DO $$ ... IF NOT EXISTS (SELECT 1 FROM pg_roles ...) CREATE ROLE` is this repo's normal way to create test roles (about 60 `DO` lines in test sources). Run before the migration, such a block finds an existing role on a copy and silently keeps that role's attributes: exactly the RLS difference to avoid, and it does not fail loudly. My text scan found no such case in front of a migration today, but the census must be able to see one. `ddl` also hides the `INSERT INTO flyway_schema_history` rows, the direct evidence of which versions each migrate call applied. Use `log_statement=all` (or an equivalent that shows `DO` and the history inserts), and derive "complete, in one go" from the history inserts. Prove the derivation on known cases before the full run: one staged class, one class that migrates as another role, one ordinary class, and one planted `DO`-block role before the migration.

2. **D5 and task 1.2: say what happens to classes the census never sees start.** `LoginTimingMeasurementSpec` starts its database only when an environment variable is set (`beforeAll(): Unit = if (enabled)`, line 36), so a normal suite leaves no log for it. By D4 it would then get the copy without evidence, against C2. Reconcile the census with the source: every file that calls `start(` must have at least one class with a census record, or be classified by reading and listed with that reason. A class or file without a record must never fall through silently.

3. **D6 and the last spec requirement: the staged-migration rule can be passed by a file that still stages on a copy.** "Must call `startEmpty` itself" is satisfied by one `startEmpty` anywhere in the file. Files with several starts exist (`V98PipelineRootsGuardSpec` has 3; `PublicPathRlsSmokeSpec`, `RlsPolicyGuardSpec` and `SqlTlsPostgresSpec` have 2). Require that a file with a Flyway `.target(` calls `startEmpty` **and has no plain `start(`**, or is listed with a reason. Add the mixed file as a planted red case. Also state in D6 or 3.4 that the existing rules (a)-(c) and the "chain still calls start()" rule must cover `startEmpty`: `wrapPrefix` and `wrapOpen` name only `start|startWith` today. If only the allowlist is widened, `startEmpty(builder().start())`, an unverified start, would no longer be caught.

4. **Design, trial section: state the net saving with every class in it.** The text gives "about 23 s of 73 s without the heap class" and never the figure with it. From `analysis.txt`, setup plus test time for the 64 classes went from 238.5 s to 225.3 s: **13.3 s net**, 18% of the setup time and 5.6% of the total. The heap class rose in both pairs (+8.5 s and +10.9 s), so "noisy" alone does not explain it. The ticket's condition is about setup time, and 39.6% passes it; the first thing the owner asked for is an honest saving. Add the net figure. Make task 4.2 report net and setup figures side by side, and either find why `DraftPreviewHeapSpec` gets slower on a copy or show with repeated runs of that one class that it does not. Do not carry the ticket's "about 400 s per CI run" forward as confirmed.

### Non-blocking notes
- D7: also compare each database's encoding, collation and ctype. They are fixed at `initdb` and do not show in the listed sections.
- D6: match Flyway's `.target(` narrowly. `S3ObjectStoreClientSpec` has eight unrelated `.target(` calls.
- D9: the "stopped with `-m immediate`" case must assert that `postmaster.pid` is absent, so that the test proves the DBState check and not the pid check.
- Task 4.3: equal test counts do not show that a migration test still tests something. The evidence for that is requests 1-3; the report should not claim it from counts.
