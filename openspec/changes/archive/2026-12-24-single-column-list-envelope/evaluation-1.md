## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed head `8f145bbde62231fc138285a2de2e80f893c1fbd4`, base `c150c80cd8b7e280230e60391283bfe1d7315e38` (resolved live).

### Phase 1: Spec Review — PASS
Issues: none.

- The envelope carries one copy for every kind `POST /api/sources` reads (REST, SQL, BigQuery, GCS, S3) and for the config edit. No main-code route still marshals `CreateSourceResponse` with the plain format.
- JSON schema (`if`/`then`), SKILL.md, three spec deltas and the shared fixture are updated in the same change. No migration.
- Apply bodies keep their lists (guard test in `CreateEnvelopeWireSpec`).
- Bytes: the saved outputs show 130,886,863 before and 65,443,584 after on 656,710 columns. I read these outputs; I did not re-measure.
- Deployed helio-mcp: `probe-output.txt` shows four versions reporting `id,name` from the new answer, with a control that fails (exit 1). Read, not re-run.
- Constraints C1-C3 honoured. The red runs are raw runner output and fail for the stated reason (`[...] was not equal to []`). The hook refused a red-only commit; the commit message says so.

### Phase 2: Code Review — PASS
Issues: none blocking.

Gates run by me on this head:

| Gate | Result |
| --- | --- |
| `npm run lint`, `format:check`, `typecheck` | pass |
| `npm test` (root suite, which includes helio-mcp, then frontend) | 141 suites / 1427 tests and 1379 suites / 13807 tests, 0 failed |
| `npm --prefix frontend run build` | exit 0 |
| `check:schemas`, `check:openspec`, `check:scala-quality`, `check:spec-structure`, `check:helio-mcp-types` | pass |
| `sbt testOnly` on 24 suites touching this diff | 267 passed, 0 failed |

Full `sbt testFull` was not repeated, as the orchestrator allowed. The six saved shards ran 20:01-20:45, after the code commit `a0d578d1c` (19:46) and after the last mutation run. The only later commit changes `measurements.md` and `tasks.md`. The shards total 15,208 passed, 0 failed, 25 cancelled; most cancelled names are marked as gated or as measurements.

No file created or grown by the change passes 400 lines.

### Phase 3: UI Review — PASS
Issues: none.

Run on the lane database through the running app, with a REST connector to a public JSON API and nothing mocked:

| Step | Wire answer | UI |
| --- | --- | --- |
| Create through the form | 201, `Content-Length` 638 = body, `source.inferredSchema` 0, 4 fields | source page lists the columns |
| Edit endpoint, re-read | 200, 704 = body, source list 0, 5 fields | table shows the 5 new columns, old ones gone |
| Edit row cap only | 200, source list 5, no `inferredSchema` | columns still shown |
| Edit to an endpoint that answers 404 | 200, `fetchError`, source list 5 | "could not be read" message, columns still shown |

No console errors. No horizontal overflow at 1100, 768 and 390 px on the source page. The existing e2e specs cannot make a successful read, so this run covers what they do not. The saved e2e run (22 passed) was read, not re-run.

Not exercised through the UI: SQL, BigQuery, GCS and S3 creates. Their wire answers and client services are covered by the route specs and `createEnvelope.test.ts`.

Evidence: /home/matt/Development/helio/.concertino/scratch/HEL-2240/eval1/ (`ui.cjs`, `ui.txt`, screenshots, gate outputs); durable copy of the UI output is named in the orchestrator hand-back.

### Overall: PASS

### Non-blocking Suggestions
- `SourceRoutes.scala`, comment on `answerCreate`: "the request's schema unit held until its bytes are written" is true for REST and SQL only. BigQuery, GCS and S3 ignore the unit, so nothing is charged for them. A few words would stop a reader assuming those creates are accounted.
