## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed commit `25f9bb12f9c2a983ccd4634b95e39dba6ddc8861` against live base `b77e9a699bcdd045ebde7594eebf11f323c90427`.

### Phase 1: Spec Review — PASS

- Row cap, path, match, mode and format are editable in the app, over the API and through helio-mcp. Bucket, region, endpoint and key are
  refused by name with any value, alone or beside an editable key; the credential link is copied from the stored source, never from a payload.
- A changed value re-reads once with create's requests; an unchanged one reads nothing. Schema, preview and run agree after a raised cap.
- Schema, API contract skill, connectors README and helio-mcp changed in the same diff. No scope creep: the REST/SQL preview drop is planned (D9).

**Ticket line 3, open with the driver (facts only, not decided here).** The delta spec asks that the analysis OR the run names what is
missing, and the design gate confirmed that text; the code meets it. What happens when a used column vanishes:

| Step | Analysis | Run |
| --- | --- | --- |
| select | warning names the column | succeeds, the column is absent |
| rename, sort | warning | succeeds, the step does nothing |
| cast | warning | succeeds, the column is null |
| compute | error "Unknown field: amount" | succeeds, the result is null |
| filter | warning | succeeds with 0 rows |
| groupby | warning | succeeds with one group whose key is null |

- Source: the executor's `probe-steps.txt` in scratch; I read it and did not repeat it. The committed test covers `select` only, for both vendors.
- In the running app the pipeline editor shows the warning on the step, under "Check before running (these don't block runs)"
  (`.concertino/runs/HEL-2316/evidence/.concertino-eval/eval-pipeline.png`).
- The source page says only how many pipelines read the source and that they use the new settings on the next run. It does not say that a
  column a step uses has gone, so a user who does not open the pipeline is not told.
- The missing-column handling is the engine's; this diff changes no step code.

### Phase 2: Code Review — PASS

**Gates.** `gate-run.sh check` answered REUSE for all 16 records (key `86962892`), so each log still matches its recorded hash. I read the
totals: lint, format, typecheck, helio-mcp types and build passed; jest 1,444 + 14,317 passed; backend shards 0 to 9 all 0 failed, 0 aborted.
`e52da8f2e..HEAD` changes only `tasks.md`.
My own runs: `eval-spot-jest` (10 suites, 146 tests, passed), `eval-schemas` (passed), and `check:openspec`, `check:test-rules`,
`check:tokens`, `check:scala-quality` (all clean).

**The GCS `..` key with 0 requests: cause found; neither a flake nor a product defect.** One of the faults planted together removed
`GcsConnectorDriver.validateConfig` from `SourceConfigValidation.gcs`. I planted that fault alone, once, and got the same failure:

- Clean code: `{"objectKey":".."}` is refused with `400` "Cannot tell the object format from its name", 0 requests.
- With the fault: the edit is saved, then the read's own copy of the same check stops it before any request, so an accepted edit has 0.
- Logs: `.concertino/runs/HEL-2316/evidence/.concertino-eval/eval-probe-clean.txt` and `eval-probe-fault.txt`. Fault and probe removed; tree clean.

The same probe with `format: "csv"` lets `..` and `.` through. Their requests are `/storage/v1/b/my-bucket/` and
`/storage/v1/b/my-bucket/o/`: stored host, stored bucket. Edit and create share the check that accepts these keys, so an edit adds no reach.

**Reworded texts.** I read every one in the diff. Each is true: neither BigQuery nor Snowflake has a config edit, and neither has a root
selector. Recognition holds: `BigQueryTotalMessage` and `BigQueryPageMessage` keep their matched prefixes, the Snowflake limits are matched by
value, and `QueryNamesTooLongMessage` was added to `FileSourceMessages.isMessage`. The unit check covers all seven limit texts and went red when
that addition was removed. The estimate, base-table and duplicate-column texts were not limit errors before and are not now.
No other text I found for these kinds advises something impossible.

### Phase 3: UI Review — PASS

Port 7748, private database `helio_hel2316` (confirmed by finding the new user there), own Chromium.

- GCS and S3 forms in dark and light at 1280 and 390: no overflow, no clipped content, no duplicate ids. GCS loaded fresh at 768 and 320, and
  both kinds resized to 1100: no overflow. (Both showed 3 px measured directly after a live resize to 768 and 320; the fresh GCS loads had 0.)
- Fixed settings are plain text with the reason. All controls have names. The form opens from the keyboard.
- An empty path is refused in the form. A `400` shows on the form and stores nothing. A saved edit whose read failed keeps the form open with
  the error, and the header then shows the new path. Preview works afterwards.
- With PATCH and preview answered by the browser route: body `{"config":{"rowCap":5}}`, old preview rows gone, notice toast shown.
- No console or page errors on either form in all eight kind/theme/width cases (form opened, choice changed, empty path refused).
  The pipeline page logged only failed requests: `404` (no schedule), `502` and `422` (reads with a deliberately missing key).
- Not shown: a successful save against a real bucket. The fakes in the backend specs cover it, as the design says.

Rows created (private database only): `helio_hel2316/db6de3b9-ff4b-45c6-9b6a-1377d56a09ac` (user),
`helio_hel2316/ab772d4b-fc6b-46d9-a89a-f00c824c0251` and `helio_hel2316/6663ba2f-d427-4287-b625-96800437659f` (data-source),
`helio_hel2316/2923a72e-aac6-4c6c-aa07-4bdc57922c9c` (pipeline). Servers stopped with `stop-servers.sh`.

### Overall: PASS

### Non-blocking Suggestions

1. `ObjectSourceKeyBoundSpec.scala`, GCS `assertStaysInBucket`: the comment says a one-file `..` reaches the HTTP stack's collapse, but every
   such case is refused first (no format). Add a case with `format: "csv"` so the comment is exercised, or correct the comment.
2. The planted-fault runs are only in `.concertino/scratch/HEL-2316/` (`mutations-backend.txt`, `mutation-gcs-encode.txt`,
   `mutations-frontend.txt`, `mutation-mcp.txt`). Neither `evidence/` nor `changed-files.md` holds or names them. Copy them before scratch is swept.
3. `messages.md` names `BigQueryConnectorDriver.estimateMessage`; the method is `overCapMessage`.
4. `design.md` D10 still says "`analyze` and the run name a step whose column is gone". The run names nothing; correct it once the driver answers.
