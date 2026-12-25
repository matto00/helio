## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed at `63b0a4141e31cb53d81be12feb9000eb55866c5c`, base `20e0bbe360ca8c9fa855b3bf297072a3f6aa7034` (resolved live).

### What I verified (with evidence)

**The two edits in 63b0a4141 are right and complete.**

1. `LateFinisherDeleteAfterWonSpec`, "delete landed between two node writes".
   - The old assertion (3 rows remain) stated the leftover that ticket criterion 1 removes. The new expectation follows from the ticket.
   - Kept unchanged: the run answers success, `succeeded` is recorded, exactly one `succeeded` event (the HEL-1564 ruling).
   - "Exactly one node was written before the delete" (3 rows, 1 distinct node) moved into the hook, just before the delete. If it
     is false, the pipeline still exists, so the submit fails and the success assertion goes red. It cannot pass silently.
   - `nothingWritten` expects 0 rows in `node_snapshots` and both history tables. A node written after the delete, or a hook that
     never ran, leaves rows and fails it. `deletePipeline` calls the real `PipelineRepository.delete`.
2. `pipeline-run-reaper`, "First terminal write wins".
   - Only the last clause of one bullet in each of the two deletion scenarios changed. Answers, events, 404 and 409 are untouched.
   - The requirement in the archived delta and the one in `openspec/specs/` are identical (diff of the extracted blocks).
   - The added statement that write-back dataset rows remain is correct: they belong to the dataset, and the helper deletes only
     from `node_snapshots` and `pipelines`.

**Nothing else states the old behaviour.** I searched 7,699 tracked files (live specs, docs, schemas, skills, backend, `helio-mcp`,
frontend, e2e, scripts, root documents) with line wraps joined, and read all 54 hits. The only remaining statements are:
- `V98__pipeline_roots.sql` and its fixture comment in `V98PipelineRootsMigrationSupport.scala`. They describe the data at that
  migration, and an applied migration must not be edited.
- `docs/dev-data-teardown.md` and `scripts/dev-data/sql.cjs`: the dev tool's REPEATABLE READ limit, which is current behaviour.

**No other test depends on it.** In the CI run of `345d4a07e`, `backend (0)` to `(2)`, all 14 e2e shards and the frontend jobs passed.
I read the `backend (3)` log: 364 suites completed, 0 aborted, 4163 passed, 1 failed, and that one is the test edited here.
`git diff 345d4a07e HEAD` holds that spec and OpenSpec files only, so the result carries over to the main sources at this head.

**The whole change against the ticket.**

| Criterion | Finding |
| --- | --- |
| 1. Every delete path, same transaction | Met. The only main-source pipeline delete is `PipelineDeletion`, used by the repository delete and the tag teardown, each in one transaction. Both dev tools also delete the rows. |
| 2. A late write cannot bring rows back | Met. The delete locks `FOR UPDATE` before it removes rows. The run's guard and the backfill's new guard take `FOR KEY SHARE` first. The race spec covers both orders for run, backfill and teardown (the teardown with a run). |
| 3. Neighbouring tables | Met. The table in `design.md` marks each one as covered or not, with the reason. |
| 4. Tests, red first, non-superuser | Met. The database specs use the NOSUPERUSER, NOBYPASSRLS role. Red runs and mutations are in `evidence/`; I did not repeat the mutations. |
| 5. Cleanup only proposed | Met. No migration, SQL file or job in the diff. The batch now shows `SET LOCAL ROLE`, and it waits for the old revision to stop, as round 1 suggested. |

**Checks I ran at this head.**

| Check | Result |
| --- | --- |
| All `LateFinisher*` specs, `LateRunWritesGuardSpec`, the 4 new specs | 8 suites, 61 of 61 pass, exit 0 |
| `openspec validate --specs --strict` | 631 of 631 pass |
| `userCleanup.selftest.mjs` | 65 of 65 pass |

Not done: no app start and no visual review (no frontend diff), and no full `sbt testFull` here. CI has not run on `63b0a4141`: the
pull request still points at `345d4a07e`. A green CI run on this commit is still needed before a merge.

### Verdict: CONFIRM

### Non-blocking notes

- `evaluation-3.md` and this report are not committed yet.
