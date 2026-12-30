### Red first

- [x] 1.1 New backend spec on a real PostgreSQL (`NaN`, `Infinity`, `-Infinity` in `float4`, `float8`, `numeric`, and `1e400`): preview, schema, engine load agree; run it on the unchanged code and save the verbatim output as `evidence/red-backend.txt`
- [x] 1.2 `RestPreviewColumnsSpec`: guards for a null among objects, `[1, null, 2]` and `[null, null]`: preview and run have the same row count, a run's null item is `{"value": null}`; green on today's code, labelled as guards
- [x] 1.3 Jest: `fetchRestPreview` with a null row, and a page-level case with `httpClient` mocked (three rows, second empty; only nulls stays usable); red output as `evidence/red-frontend.txt`

### Backend

- [x] 2.1 `SqlRowReader`: `JsNumber(v)` for the float and numeric types, with a short comment on the rule (design D1)
- [x] 2.2 Connectors `README.md`: one or two sentences for each rule; helio-api-contract skill only if it says something that is now wrong

### Frontend

- [x] 3.1 `fetchRestPreview`: wire type `Record | null`, null rows become `{}`, `newestObject` kept (D2)

### Tests

- [x] 4.1 Mutations: revert 2.1 and 3.1, each on its own, and drop null items in `flattenedRows` for the guards of 1.2; record the failing tests in `mutations.md`
- [x] 4.2 Gates: changed specs, `SqlReadShapesSpec`, `PipelineRowJsonSpec`, lint, typecheck, format, jest, then one full backend suite through `run-gate.sh`

## Standing Constraints

- [C1] Never read, search or print a secrets file (.env, .env.<name>, scripts/concertino/.concertino.env, .claude/settings.local.json); never dump an environment; never copy the scripts folder; no recursive search over scripts/, infra/, backend/ root, frontend/ root or the repo root
- [C2] No push, PR, CI run, merge, ticket filing or Linear write, prod, release or concertino sync from a sub-agent; the lane stays local until the driver gives the CI slot
- [C3] No new text, control, setting, flag, migration or browser test; no change to node_snapshots writes, the run registry, ci.yml, the nightly workflow or scripts; no change to long-decimal values
- [C4] At most 2 test workers, nice -n 19, sbt as `nice -n 19 sbt -J-Xmx6g` with HELIO_TEST_JVM_XMX=2g; one full backend suite at a time through the lock file; one run per code version; lane database helio_hel2328
- [C5] Red first with verbatim runner output; cheapest test that sees the fault; extend existing tests first
- [C6] Stop only processes you started, by exact PID; no pkill, pgrep or killall; Write/Edit for file edits; quoted heredocs only; scratch in the main checkout's .concertino/scratch/HEL-2328
- [C7] A refused or blocked call parks the step; never retry it in another shape, with another tool or through another agent
- [C8] changed-files.md names every file in full: no braces, no globs
