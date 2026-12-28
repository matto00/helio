## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed: HEAD 6c2a8d73f3579ed4ac456217ebba6676525a877a plus the uncommitted change folder. No full suite run.

### What I verified (with evidence)
- **Prior reports:** `prior-reports.sh` printed `READY count=1`; I read `skeptic-design-1.md` in full.
- **Census log level, own probe** (embedded 14.10 binary, same statements at both levels). At `ddl` only the plain `CREATE ROLE` and `CREATE TABLE` lines appear. At `all` the `DO $x$ BEGIN CREATE ROLE ...` block and the parameterised `INSERT` appear as well, the insert with its values in a `DETAIL: parameters` line. So the changed setting shows both things round 1 found missing, and the history versions can be read from it. Logs: `/home/matt/Development/helio/.concertino/scratch/HEL-2301/skeptic2/{ddl,all}.log`.
- **Net figures, recomputed from `per-class.tsv`:** 64 classes: setup 73.54 to 44.43 s, test 164.93 to 180.84 s, net 13.21 s = 18.0% of setup, 5.5% of setup plus test. Without `DraftPreviewHeapSpec`: net 22.6 s. The design's text (13.3 s, 18%, 5.6%, about 23 s) agrees to rounding.
- **Go/stop rule:** 39.6% of setup time against the brief's one third, so the change may proceed.
- **Code:** `VerifiedEmbeddedPostgres`, `EmbeddedPostgresStartGuard` and the trial patch read. D3 fits `cleanUpFailedStart` (it treats a missing `epg-lock` as "never launched"). All 379 `.locations(` calls in backend tests name `classpath:db/migration` only, and no spec sets Flyway placeholders, schemas or a baseline, so one prepared folder fits every default migrate. `setLocaleConfig` occurs only in the two planted-failure cases of `VerifiedEmbeddedPostgresSpec`.
- **Classes a normal run cancels:** `WideSchemaHeapSpec`, `StoredRootHeapSpec`, `SchemaBodyShaSpec`, `SchemaHeldSetMeasureSpec` and `WideSchemaListMeasureSpec` start through shared fixtures and contain no migrate or `.target(` call of their own. `LoginTimingMeasurementSpec` starts its own database, and D5 names it.
- **Counts:** 393 files call `VerifiedEmbeddedPostgres.start(`, 166 migrations, 65 rows in the failure table; the two vacuous specs are absent from it, as stated.
- **Contract:** `openspec validate copy-prepared-test-database --strict` reports valid. The added requirements do not contradict the existing three.
- **AC coverage:** saving (trial, 4.2); leak test (D8, 3.2); `CONTRIBUTING.md` (4.1). No placeholder, no scope drift, no product code.

### Stated selection criterion
"The prepared folder lives for one test process. [...] Nothing is looked up on disk, so an old copy, another worktree's copy or another process's half-written copy cannot be found at all, and no cache key is needed."
For default against opt-out: "About 60-75 files keep their own cluster against about 320 that do not, so the common case is the default and needs no edit."

### Prior change requests
- skeptic-design-1.md #1, log level: "Use `log_statement=all` (or an equivalent that shows `DO` and the history inserts), and derive "complete, in one go" from the history inserts." — RESOLVED (D5 and task 1.1 now say `log_statement=all` and name both reasons; my probe confirms it shows both; D5 derives the number of migrate calls from the server's log).
- skeptic-design-1.md #1, proof first: "Prove the derivation on known cases before the full run: one staged class, one class that migrates as another role, one ordinary class, and one planted `DO`-block role before the migration." — RESOLVED (D5 lists these four plus a class that never migrates; task 1.1 orders the proof before the full run).
- skeptic-design-1.md #2: "Reconcile the census with the source: every file that calls `start(` must have at least one class with a census record, or be classified by reading and listed with that reason. A class or file without a record must never fall through silently." — RESOLVED (D5 "every file that calls `start(` is matched to a census record, and a file without one is classified by reading it, with the reason noted"; repeated in task 1.2). See note 1 for classes.
- skeptic-design-1.md #3, mixed files: "Require that a file with a Flyway `.target(` calls `startEmpty` **and has no plain `start(`**, or is listed with a reason." — RESOLVED (D6, second and third rule).
- skeptic-design-1.md #3, planted case: "Add the mixed file as a planted red case." — RESOLVED (it is its own rule in D6, and task 3.4 requires "each rule red on a planted fault").
- skeptic-design-1.md #3, existing rules: "Also state in D6 or 3.4 that the existing rules (a)-(c) and the "chain still calls start()" rule must cover `startEmpty`" — RESOLVED (D6: token allowlist and chained `.start()` "cover `startEmpty(` exactly like `start(`").
- skeptic-design-1.md #4, net figure: "Add the net figure." — RESOLVED (design, trial section: "With every compared class counted it is 13.3 s: 18% of setup time, 5.6% of setup plus test time"; recomputed above).
- skeptic-design-1.md #4, reporting: "Make task 4.2 report net and setup figures side by side" — RESOLVED (task 4.2 lists setup, test time and net; the design extends this to the PR).
- skeptic-design-1.md #4, heap class: "either find why `DraftPreviewHeapSpec` gets slower on a copy or show with repeated runs of that one class that it does not." — RESOLVED as a plan (task 4.2: that class alone, three runs per mode, "cause or spread named"). The final gate must see the result.
- skeptic-design-1.md #4, ticket estimate: "Do not carry the ticket's "about 400 s per CI run" forward as confirmed." — RESOLVED (the figure appears only in `ticket.md`).

### Criterion drift
Unchanged. Both criteria read as in round 1; no refinement or substitution.

### Verdict: CONFIRM

### Non-blocking notes
1. D5: apply the "no record" rule per class too, not only per file. The five cancelled classes above share a fixture whose file will have a record, so nothing would list them. I found none that stages a migration, but the table should name them with that reason.
2. D5: `log_statement=all` also writes bind parameters in full. The heap and large-row specs can therefore write very large logs to the shared 32 GB `/tmp`. Set `log_parameter_max_length` to a small value (the history version is short) and keep the logs in scratch.
3. D5: treat any statement other than `SET`, `SHOW` or `SELECT` before the migration as "came first", not only text that looks like DDL. `ALTER SYSTEM` or an insert before the migration should break the rule as well.
4. D3: `startWith` is called directly by nine planted-fault cases in `VerifiedEmbeddedPostgresSpec`, two of which need `initdb` to run and fail. Keep `startWith` empty by default and let only `start` ask for a copy, so these cases still test what they test today.
5. Repeated from round 1, not yet in the artifacts: D7 should compare each database's encoding, collation and ctype; the D9 `-m immediate` case should assert that `postmaster.pid` is absent, so it proves the `DBState` check; equal test counts (task 4.3) are not evidence that a migration test still tests something.
6. `proposal.md` still gives 39.6% alone. The design says the net figure stands next to it everywhere; add it there too. The exact net is 13.2 s (5.5%).
