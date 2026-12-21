## Evaluation Report — cycle 3 (evaluation-4.md)

Reviewed HEAD `550993eb8ae78fcb958b7e620b2bda39abef396a` (PR #1537). The delta is `5183828a7..550993eb8`. The live base is `a7ba9e3e5c4b786e6d56dd9499bad7db9edaab4f`, still origin/main after a fetch at the end. HEAD did not change during the review.

All four change requests from evaluation-3 are fixed as asked. The FAIL is for two narrow gaps my probes found in this delta's own claims. **Both need Google's own HTTPS endpoint to send something it has no known reason to send. I know of no way for a user or a third party to trigger either.** Each fix is about one line.

### Status of the evaluation-3 change requests

| Item | Result |
| --- | --- |
| CR1 token redaction | Fixed for every upstream error body. My probe echoed the token on the dry run (401), the real query (403), a results page (500) and `tables.get` (404), and with a token cut in half by the body cap. All came back `[redacted]`. An unparseable 200 and a refused connection return fixed text. One other route remains: see CR A. |
| CR2 `SKILL.md:63` | Fixed: `service_account` listed, eight brands, `oauth2` implemented for `google_sheets` only. |
| CR3 `build.sbt` | Fixed: 405 lines, below the 415 on main. The moved function body is identical apart from indentation. I ran `show Test/javaOptions` and `show Compile/run/javaOptions` four ways: CI unset gives `-Xmx3g`; `CI=true` gives no `-Xmx`; `HELIO_TEST_JVM_XMX=2g` gives `-Xmx2g`; an invalid value fails and names the variable. I did not re-check the "classpath byte-identical" claim; the diff changes no dependency line. |
| CR4 README | Fixed: the note covers every `bigquery:` row, and the broken line is re-wrapped. |

### Item 5: number bounds

Held, all in 0 ms: exponents up to ±2147483647 and beyond, for INT64, FLOAT64, BIGNUMERIC and TIMESTAMP; both INT64 limits and one past each; the year 0001 and 9999 limits; negative fractional timestamps (`-1.5` → `1969-12-31T23:59:58.500Z`, `-0.000001` → `…59.999999Z`); and the same values inside RECORD, REPEATED and repeated RECORD columns.

Broken: very long digit strings. See CR B.

### Fresh gate runs (evaluator's own, at this HEAD)

| Gate | Result |
| --- | --- |
| Backend `domain.*`, `services.sources.*`, `api.routes.{sources,googlesheets}.*` (lane DB) | 339 suites / 5534 tests, 0 failed |
| format, scala-quality, openspec, spec-structure, repo-integrity, schemas, no-credential-leak, migration-versions, ci-sbt-guard | all exit 0 |
| `npm run lint` | exit 1: only the known CON-313 errors in `scripts/concertino`, 0 files elsewhere |

Not re-run: jest, the frontend build and e2e, because this delta changes no frontend, MCP or e2e file (all passed at 5183828a7), and the backend packages outside those listed.

CI on this HEAD had not finished when I last looked: 14 checks passed, 16 were pending (including `backend (0)` and `(1)`), none had failed. V166 and V167 are still unused on origin/main.

### Phase 1: Spec Review — FAIL (CR A)
### Phase 2: Code Review — FAIL (CR A, CR B)
### Phase 3: UI Review — N/A for this delta (no UI file changed; previous PASS stands)

### Overall: FAIL

### Change Requests

**A. `BigQueryReader.scala:133`: a table's `type` goes into the error text unredacted.** `s"BigQuery table mode reads base tables only (this is a $other); …"` copies a string from a 200 response. It does not pass through `send`'s scrub.
- Probe: a `tables.get` reply of `{"type":"<token>"}` returned `Left(BigQuery table mode reads base tables only (this is a ya29.EVAL-ACCESS-TOKEN-0123456789); use query mode)`.
- This breaks the literal spec line "Error text SHALL NOT include the key or an access token". It also makes the new comment at line 46 untrue ("no path that builds a message from a response can carry the token"). The text is unbounded in length too.
- Fix: name only known types (`VIEW`, `EXTERNAL`, `MATERIALIZED_VIEW`, `SNAPSHOT`) and say "not a base table" for anything else. Add a red-first test.

**B. `BigQueryTypes.scala:63`: parsing is not bounded by input length.** `new JavaBigDecimal(raw.trim)` runs before the precision check, and its cost grows with the square of the digit count.
- Probe, one cell: 100,000 digits took about 0.1 s, 500,000 took 2.3 s, 1,000,000 took 9.4 s, and 2,000,000 took 37 s. INT64, FLOAT64 and TIMESTAMP behave alike.
- Rows are converted in `fetchInUnit` after the read has finished, so the 30 s deadline does not cover this time.
- Lines 56-57 claim "each type is bounded", which holds for exponents but not for length.
- Fix: return `None` from `parsed` when `raw.length` exceeds a fixed limit (for example 1000, above the 800 digits `numeric` accepts). Add a long-digit case to `BigQueryTypesBoundsSpec`.

Probe source and output: `/home/matt/Development/helio/.concertino/scratch/HEL-527/eval/EvalCycle3ProbeSpec.scala` and `c4-probe.txt`.

### Critical Path
This is the third and last budgeted execution cycle. Only A and B stand between this HEAD and a pass. Recommendation: approve one narrow extra round limited to those two fixes and their tests. Because neither can be triggered through any route I know of, accepting them as recorded risks is also a reasonable human decision. If so, correct the two code comments and the spec wording rather than leaving them untrue.

### Non-blocking Suggestions
- **A token can reach a backend log line.** `RestRequestIssuer.scala:169` logs the JSON parser exception, which quotes the response body; my probe's unparseable 200 put the token in the log. That line predates this PR and is shared with REST and Sheets, so it is a follow-up candidate (MINOR), not a change request. The driver's scaladoc (`BigQueryConnectorDriver.scala:91`, "Nothing here logs … a token") does not hold for this case.
- A malformed row cell (not an object) makes `fetchInUnit` return a failed Future (`DeserializationException`) rather than a `Left`, because rows are mapped outside `withReader`'s recover. The message contains no data.
- FLOAT64 and NUMERIC turn a zero with an exponent beyond ±400 (`0E2147483647`) into null. INT64 and TIMESTAMP treat it as zero.
