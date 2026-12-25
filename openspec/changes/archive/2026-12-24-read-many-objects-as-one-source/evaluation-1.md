## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed commit: a343e2926527d4f3ae20611a4019ad21508d73cf, against base c150c80cd8b7e280230e60391283bfe1d7315e38 (resolved live).

The behaviour is right and every gate is green. The verdict is FAIL for two small, mechanical items only (one test file, one
design paragraph). Neither touches production code.

### Phase 1: Spec Review — FAIL

- All ticket acceptance criteria are met and tested: ordered union, column reconciliation, curated type clash, bounds with
  explicit truncation, empty match error, single-object config unchanged (golden configs and request lists).
- Issue: `design.md` D3 describes a seam that was not built (Change Request 2).
- `CONSTRAINTS` is empty. No scope creep found; HEL-587 is left as a seam only.

Reported deviations:

- `stat(ref)` / `read(ref, maxBytes)` instead of `objectAt(key)`: accepted. It lets the read be pinned and bounded by the
  listed ref. The design text must follow it.
- No thousands separator in the notice: accepted. D8 says "printed as the row-cap clause prints them", and that clause
  prints plain digits. The spec delta asks for the numbers, not a format.

Heap against D5: accepted. D5 promises that object BYTES in flight never exceed one single-object read, and bounds kept rows
separately at 192 MB by estimate. It does not promise that total heap stays at the single-object level. The estimate counts
152 B per JSON value; the measured value-dense object (750,000 values, 59.5 MiB) shows it runs high. So the ceiling is about
192 MB kept, plus one parsed object, plus 15 MiB of bytes, with one large read per instance. That fits a 3 GiB container.
`heap-report.txt` measured 128.8 MiB (success) and 140.5 MiB (refused).

### Phase 2: Code Review — FAIL

Gates, run by the evaluator on a343e2926:

| Gate | Result |
| --- | --- |
| `sbt testFull`, 8 shards | 15,315 passed, 0 failed, 0 suites aborted, 26 canceled |
| `npm test`, 3 shards | 13,799 frontend and 1,425 root tests passed, 0 failed |
| lint, typecheck, format:check, frontend build | pass |
| e2e-types, helio-mcp-types, schemas, spec-structure, openspec, scala-quality, tokens, credential-leak, e2e evidence and cleanup checks | pass |

Raw backend output: `.concertino/scratch/HEL-583/eval1-shard-{0..7}.txt`, statuses in `eval1-shards.status`. Shards 3, 5 and
7 were first cut off by the evaluator's own time limit (two shards per call), then run alone to completion; the files hold
the complete runs.

Issue: `frontend/src/features/pipelines/ui/mobile/PipelineMobileLayout.test.tsx` grew from 400 to 402 lines
(Change Request 1).

Reviewed without findings: glob matcher (state and carry handling, checked against a reference matcher), listing order and
token rules, StAX parsing with DTDs off, canonical query (AWS published literals), permit held until every request of a group
ends, early stop, pool charge before the null fill, error texts free of input, unknown `objectMatch` failing closed on write
and on decode, flag and egress guard on the list request. Mutation outputs each show the expected tests failing.

### Phase 3: UI Review — PASS

Flags on through `e2e-backend.sh lane-start`, lane database `helio_hel583`, ports 6015 and 8922.

- `e2e/hel583-multi-object-source.spec.ts` (4) and `e2e/hel1628-source-sample-label.spec.ts` (3): 7 of 7 passed.
- Own probe of the S3 form at 1440, 1100, 768, 390 (light and dark) and 320 px: keyboard selection of "All files under a
  prefix"; the empty-prefix message; `objectMatch: "prefix"` on the wire; a real create against `https://127.0.0.1`, which
  the egress guard refused, giving `201` with a `fetchError` shown in the form; the `rowCapNotice` toast (mocked reply). No
  sideways scroll. One console error per run, the pre-login 401, not from this change.
- The probe is recorded as 5 of 6: the 1100 px case tripped on the probe's own locator, which matched both the toast and its
  screen-reader copy. The notice was displayed.
- Not exercised in a browser: a successful read of a real bucket (forbidden). The service-level specs cover it over local fakes.

Evidence (`/home/matt/Development/helio/.concertino/runs/HEL-583/evidence/e2e-evidence/HEL-583/`):
`form-s3-dark-390.png`, `detail-light-390.png`, `eval1-notice-dark-390.png`, `eval1-fetcherror-light-390.png`.

### Overall: FAIL

### Change Requests

1. `frontend/src/features/pipelines/ui/mobile/PipelineMobileLayout.test.tsx:224-226` — this change grew the file from 400 to
   402 lines. CONTRIBUTING.md (General): "A change that pushes a source file past ~400 lines splits it in the same PR"; the
   lane rules say the same. Shorten the matcher so the assertion is one line again, as it was:
   `expect(screen.getByRole("img", { name: /^Partial: this run read/ })).toBeInTheDocument();`
   Check with `wc -l` (400) and `npm run format:check`.
2. `openspec/changes/read-many-objects-as-one-source/design.md` D3 (lines 27-29) — replace "`objectAt(key)`, an
   `ObjectStoreSession`" with what was built: `stat(ref)` and `read(ref, maxBytes)`, both returning the typed failure, the
   read pinned to `ref.version`.

### Non-blocking Suggestions

- `backend/src/main/scala/com/helio/domain/engine/SourceReadLimits.scala`, `isLimitError`: `|| MultiObjectMessages.isMessage(e) ||e.startsWith`
  lacks a space after the second `||`.
- `measurements.md` calls U3 the "worst successful union". It is the worst of the shapes measured; many small value-dense
  objects were not. Say "worst measured", and name the 192 MB estimate as the actual bound.
- `frontend/src/features/pipelines/ui/TruncatedRowCountBadge.tsx:3-5`: the edited comment is not re-wrapped (one line is far
  longer than its neighbours).
