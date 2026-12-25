## Evaluation Report — EVAL_CYCLES=1 (evaluation-3.md)

Reviewed at `63b0a4141e31cb53d81be12feb9000eb55866c5c`, base `20e0bbe360ca8c9fa855b3bf297072a3f6aa7034` (resolved live).
This round covers the diff since `e7f1e9203`. No main source, script, e2e file or doc under `docs/` changed in it.

Correction to my first round: I listed the specs that could reach the delete by a text search, and it missed
`LateFinisherDeleteAfterWonSpec`. That spec, and the requirement behind it, stated the old behaviour. CI found it.

### Phase 1: Spec Review — PASS

Issues: none.

**`pipeline-run-reaper`, "First terminal write wins".**
- Identical: the requirement in the archived delta and in `openspec/specs/` match, by diff.
- Complete: the delta holds the whole requirement, with every scenario.
- Only the intended text changed: against main, two bullets differ, one in each deletion scenario. Both now say that node
  snapshots go with the pipeline, as history and payload rows already did. The answer, event, 404 and 409 statements are untouched.
- The second bullet now also says that write-back dataset rows committed before the deletion remain. The old text said so in the
  first scenario only. It is true: the write-back commits before the run's own `succeeded` write, and the rows belong to the dataset.

The other three deltas are identical to what was synced into `openspec/specs/`.

### Phase 2: Code Review — PASS

Issues: none.

**`LateFinisherDeleteAfterWonSpec` is as strong as before.**

| What the old test proved | Now |
| --- | --- |
| The run answers success; `succeeded` is stored; exactly one `succeeded` event (HEL-1564) | the same three assertions, unchanged |
| Exactly one node was written before the delete (3 rows, 1 distinct node) | checked just before the delete. If it fails, the pipeline still exists, so the submit fails and the success assertion goes red |
| No node is written after the delete | `nothingWritten` expects 0 snapshot rows, so a later write would show |
| Both history tables are empty | included in `nothingWritten` |

If the hook never ran, the rows would remain and `nothingWritten` would fail. The deletion uses the real `PipelineRepository.delete`.

**Search for other statements of the old behaviour.** I searched the live specs, docs, schemas, skills, backend sources and tests,
e2e, scripts, `helio-mcp/src`, `frontend/src` and the root documents. Two searches worked by line, and one joined wrapped lines so
that a sentence split over two lines still matched. I read every hit. None states that rows remain after a pipeline delete, except:

- `V98__pipeline_roots.sql` ("nothing deletes `node_snapshots` when a pipeline is deleted") and the matching fixture comment in
  `V98PipelineRootsMigrationSupport.scala`. They describe the data at the time of that migration. An applied migration must not be edited.
- `docs/dev-data-teardown.md` and `sql.cjs`: the documented REPEATABLE READ limit of the dev tool, which is current behaviour.

**The full suite as evidence.** A text search can miss a test, so I also read the CI run of `345d4a07e`, which has the same main
sources. `backend (0)` to `(2)`, all 14 e2e shards and the frontend jobs passed. `backend (3)` completed 364 suites with 0 aborted and
exactly 1 failure, the test edited here. So no other test depends on the old behaviour.

| Check I ran | Result |
| --- | --- |
| The 4 late-finisher specs, the 4 new specs and `ResourceTagMigrationSpec` | 9 suites, 67 of 67 pass |
| `format:check`, `check:openspec`, `check:scala-quality`, `openspec validate --specs --strict` | all pass (631 of 631 specs) |

CI has not run on `63b0a4141` yet: the pull request still points at `345d4a07e`.

The edits to `leftover-rows-cleanup.md` (the `SET LOCAL ROLE` wrapper, and waiting until the old revision has stopped) are correct
and follow the final skeptic's notes. It is still a document only.

### Phase 3: UI Review — N/A

No frontend diff. `openspec/specs/**` changed, but the change describes stored rows and has no UI effect. No server was started.

### Overall: PASS

### Non-blocking Suggestions

- none
