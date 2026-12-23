# Measurements (HEL-2238)

Harness: `StoredRootHeapSpec`, forked test JVM at `-Xmx1536m` (`HELIO_TEST_JVM_XMX=1536m`), 12 CPUs, Java 21.0.13, 256 MiB of other live data held, the production
rows pool. Peak = highest live heap (gc-sampled, plus one last sample with the result still held) above the baseline taken after a gc before the work. Claim =
`SchemaReadLimits.heldBytes(columns, nameChars)` of the counts the SQL precount returned. Raw runner output and evidence files are in `red-evidence/`.

Every "Sleeper" figure in this file (headings, tables and text) comes from a SYNTHETIC row of 656,710 columns x 16-character names (10,507,360 name characters),
built inside Postgres by `seedStoredSchemaSource` and, for the inline apply, a synthetic REST reply. It is NOT the real Sleeper reply: the real HEL-2215 fixture is
no longer in scratch (`.concertino/scratch/HEL-2215/` does not exist). It is the same shape `SchemaUnitSleeperApplyRouteSpec` uses.

## Task 1.4: the streamed projected read alone (prototype, at the final implementation)

| shape (columns x name chars) | peak above baseline | claim (heldBytes) | ratio | fits at 1.10 |
| ---------------------------- | ------------------- | ----------------- | ----- | ------------ |
| 656,710 x 16 (synthetic Sleeper-shaped) | 63.1 MiB            | 154.4 MiB         | 0.41  | yes          |
| 700,000 x 7                  | 61.9 MiB            | 116.5 MiB         | 0.53  | yes          |
| 100,000 x 64                 | 14.2 MiB            | 61.0 MiB          | 0.23  | yes          |
| 197,000 x 85                 | 32.5 MiB            | 150.7 MiB         | 0.22  | yes          |

Sleeper claim x 1.10 = 169.8 MiB, under the 352 MiB pool: constraint C1 does not fire. Files: `red-evidence/t14-projected-read-*.{evidence,runner}.txt`.

## Whole-apply heap (task 3.2 against the BEFORE of task 1.3)

| scenario                        | before (main) peak / claim | after peak / claim |
| ------------------------------- | -------------------------- | ------------------ |
| existing root + rename + Output | 355.4 MiB / 154.4 = 2.30   | 83.7 MiB = 0.54    |
| inline root (REST) + Output     | 319.6 MiB / 154.4 = 2.07   | 289.7 MiB = 1.88   |

Both Sleeper applies run on an empty production pool and are not refused by it (`refusedByPool=false`).

Reading of the second row, stated plainly (corrected: an earlier draft said it "never reaches the Outputs step", which was wrong). The apply DOES run the pipeline
create (the Output is created, and with this change the written list passes through, so no stored list is read) and then the in-request run, which fails at the root
step on the row-width guard ("Pipeline execution failed at step root (root): ... a finished row would be 18276771 char", 422, `STEP_CONFIG_INVALID`), on main and after.
`ProposalCreateOps.rollbackAll` then deletes the created pipeline (cascading its steps and Outputs) and every created source, so nothing is left behind. Its peak is the REST reply's inference (HEL-2215's own charge, outside this change) and does not involve a stored-list read, so the
"peak inside the stored-read claim" ratio is not meaningful for it: this change adds no read to that path, and the written list passes through (counts spec: 0 reads).
The first row is the stored-read path this change changes: 355 MiB (more than the whole 352 MiB pool) down to 84 MiB, inside its claim at x1.10.

## C1 and the inline-root apply (f127f1, standing constraint C4)

C1 was judged not applicable to the inline-root apply through f127f1: not-applicable-ship was ruled by the overnight driver (a Claude session coordinating the lanes, not the owner), recorded via concertino answer
as self-approved; the event log tags it role=orchestrator / answer_source=agent-default. Not an owner decision. The peak is HEL-2215's REST inference cost on a path where this change does
no stored read (0 reads). After the change it is 289.7 MiB, inside main's own range of 283.5 to 319.6 MiB and under the 352 MiB pool, with `refusedByPool=false`. It
ends in the same 422 and rollback as main. The path the ticket names (existing root) went from 355.4 MiB to 83.7 MiB (ratio 0.54). All figures use the synthetic
656,710 x 16-character row, not the real Sleeper reply.

Files: `red-evidence/t13-heap-main-*`, `t13-heap-main-finalsample-*` (main with the final-sample harness), `t32-heap-after-*`.
