## Skeptic Report — final gate (round 4, skeptic-final-4.md)

Reviewed HEAD `3757064383fa8e01899013d86b2372c1d582461d` against the live base `d8f5cd794360ad8fe6ae9d74d32b9a1ab4e45104` (`resolve-review-base.sh`, main, origin; still origin/main after a second fetch). I read the production diff before the earlier reports.

The code is ready to merge. Two things remain, and neither needs a commit: 13 e2e jobs were still pending at my last look, and one line of the PR body is now false.

### Before merge

1. **CI must finish.** At my last look every backend, frontend, docker, security and CodeQL job was green, 13 e2e shards were pending and none had failed.
2. **Correct the PR body's backend test line.** It says "at 1688a8cc6; no backend file changed since". The merge of main changed 53 backend files. evaluation-7 has the counts measured at this HEAD.

### What I verified (with evidence)

**The merge**
- Its remerge diff is empty, so it is git's automatic merge with nothing added by hand.
- Between `ce8cb2118` and the merge, only three review reports changed.
- Exactly the four named files changed on both sides. I read both sides of each:
  - `build.sbt` keeps both dependencies, the `commons-pool` exclusion and the heap helper.
  - `SourceReadLimits` takes one comment from main and the BigQuery row cap from us. No limit value moved.
  - The README and the API contract do not contradict each other.
- The runtime classpath, exported at this HEAD, holds the same 255 jars as the committed list. google-auth is at 1.27.0 and parquet-hadoop at 1.13.1.
- Migrations: V167 follows V165, and main adds none.

**The connectors side by side**
- One backend run covered the BigQuery, Sheets, object-format, Parquet, CSV, SQL guard, limits, teardown and credential specs: 62 suites, 1108 passed, 0 failed.
- On the running app, one user held BigQuery sources, a Sheets connector and a CSV source.
  - The CSV source, read through the loader HEL-578 changed, previewed and ran correctly, including a quoted comma.
  - The BigQuery source ran and failed only on Google's refusal of my made-up key.
- HEL-578's object parser has no route yet, so its specs are the only way to exercise it.

**Secrecy**, with a throwaway key made at run time
- No response held the key, its id or `PRIVATE KEY`. I probed create, infer, test, list, preview, refresh, sample, rename, config edit, pipeline create and pipeline run.
- The backend log had 0 matches for the key material. Token failures log only the exception class.
- By reading: each BigQuery request carries the token-redaction attribute, and returned error text is scrubbed again.

**Endpoint and guards**
- A foreign `token_uri`, a commented `DELETE` and `EXPORT DATA` each gave a 400 on create, infer and test.
- By reading: the scope and token endpoint are pinned; the dry run fails closed on a missing statement type or estimate; the real query sends `maximumBytesBilled` of 1073741824.
- I fetched Google's live discovery document (revision 20261203). It lists `statementType` and `totalBytesProcessed` on the query response, and `cloud-platform.read-only` on all four methods the connector calls. The PR's scope reasoning is right.

**Atomic writes and deletes**
- Refused creates left no credential row, and deleting one source removed only its own key.
- Deleting the user left no credential or source rows. The insert-failure and teardown specs pass.

**Acceptance criteria and constraints**
- Each criterion traces to code and a passing spec. Paging, the row cap and truncation are in `BigQueryReader` and `fetchInUnit`.
- C101 to C106 hold. No live BigQuery read exists anywhere, and the PR says so.

**Other gates I ran**
- Frontend jest for sources, connectors and toasts: 80 suites, 719 passed. helio-mcp: 2 suites, 12 passed.
- e2e hel527 and hel2181: 7 passed.
- Typecheck, format:check and the schema, migration, cloud-run and openspec checks: exit 0.

**UI**
- I looked at the 1440 px form in both themes, the 390 px form in light and the 390 px picker in dark. The layout matches the rest of the modal and the selected read mode is visible. There were no console errors.
- Evidence, under `/home/matt/Development/helio/.concertino/runs/HEL-527/evidence/.concertino/sk4/`: `light-1440-form.png`, `dark-1440-form.png`, `light-390-form.png`, `dark-390-picker.png`, `probe.log`.

**Not checked by me:** the full backend, frontend and e2e suites, a production or Docker build, root eslint, and any mutation. For mutations I relied on the committed red runs; the BigQuery production code has not changed since round 3. I did not read a Sheets source, which needs a real grant; its specs pass.

### Verdict: CONFIRM

### Non-blocking notes

I judged the four known notes and none blocks:
- **Two comments in `SourceReadLimits.scala`** say "a REST or SQL source". Stale wording only.
- **Slow file then fast file:** the slow file's text wins. Key files are a few KB, and the text box shows what will be sent.
- **Malformed row cell gives a failed Future.** Google would have to break its own format, and nothing secret is involved.
- **Zero with a huge exponent becomes null for floats.** BigQuery does not send that form.
