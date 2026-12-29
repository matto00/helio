## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed `a38ee2e75356043ff11b66c08608dec4fd15f5f3` against live base `43f1d4a9e3a4de10d1206ac10af24b73d0ca62d8`.

### What I verified (with evidence)

**Acceptance criteria**

1. *Row cap editable in the app and over the API; the plan says which others and why.* `SourceConfigEditService.patch` now plans `gcs`/`s3`
   through `ObjectSourceConfigEdit` (`rowCap`, `objectKey`, `objectMatch`, `refreshMode`, `format`). In the running app I changed a GCS row cap from
   100 to 50; over the API an access token changed four keys of an S3 source (`200`). `design.md` D1/D2 give the reasons.
2. *Where the credential is used.* My own requests to the running backend, as a session and as an access token: `bucket`, `region`, `endpoint`
   (also beside `rowCap`) and `secretAccessKey` are `400 ... cannot be changed after the source is created; create a new source`; `credentialId`
   and `connectorId` are `400 unknown config field`. The stored bucket, region, endpoint and credential id were identical afterwards (read from
   the database). In code the credential link is copied from the stored source.
3. *Schema, preview and pipelines.* `ObjectSourceConfigEditSpec` checks columns in schema, preview and run after a raised cap, and that an edit
   makes create's requests. `ObjectSourceEditPipelineSpec` has analyze name the lost column, which the second ticket comment accepts.
4. *No impossible advice.* I searched the backend for advice texts ("lower", "narrow", "fewer", "raise", "root selector") and followed those that
   reach `gcs`, `s3`, `bigquery` and `snowflake`. All can be acted on or say a new source is needed; the reworded ones still count as limit errors.

**After the merge of main (HEL-2275): both address rules hold**

- HEL-2275 touches no GCS, S3, object storage, `DataSourceRepository` or `SourceConfigEditService` file (diff of the two bases by name).
- `ConnectorOAuthRemoval` deletes only the credential rows that its own locked grant points at, so a source's key is out of its reach.
- This change writes no Connector row. The `CreateOnly` set of a REST source (`connectorId`, `url`, `auth`) is unchanged and still refused.
- `ConnectorAddressConcurrencySpec`, `ConnectorSignInApiSpec` and `SignInBindingSpec` are in the evaluator's record on this code: 78 passed, 0 failed.

**Gates**

- `gate-run.sh check` answers REUSE for lint, format, typecheck, helio-mcp types, build and test (1,448 + 14,351 passed, 0 failed).
- My run, `skeptic-spot`: 38 suites, 386 tests, passed (edit form, detail panel, sample slice, connectors).
- My planted fault (a late preview answer accepted by source id, not by token) turned exactly three tests red, "drops an answer still on its
  way" for gcs, s3 and rest_api. Restored; tree clean.
- **The failed full suite (16,886 passed, 1 failed): I agree it is a test race and unrelated.** `SqlTlsPostgresSpec` line 62 reads
  `fake.tlsCompleted`, which `FakePgTlsServer` sets on its own thread after `startHandshake()` returns; nothing waits for it. The assertion before
  it, that the client refused the server, passed. No SQL TLS file is in this change, and the spec passed on this exact code in the evaluator's run.
  No full run on this code is wholly green; I accept that on this evidence.

**UI** (port 7748, private database; GCS and S3 beside the SQL form; dark and light; 1280 and 390 px)

- Same header, read-only block, field rhythm, hints, buttons, confirmation and error banner as the SQL form, from shared components and existing
  classes. No CSS file or literal style value was added. A long service-account address wraps at 390 px. The reason the settings are fixed is
  readable in both themes. No console errors.
- Evidence in `/home/matt/Development/helio/.concertino/runs/HEL-2316/evidence/.concertino-eval/`: `skeptic-gcs-dark-1280.png`,
  `skeptic-s3-light-1280.png`, `skeptic-sql-light-1280.png`, `skeptic-gcs-light-390.png`, `skeptic-s3-dark-390.png`, `skeptic-confirm.png`,
  `skeptic-fetch-error.png`.
- Not shown: a successful read of a real bucket (no live bucket allowed); the in-process fakes cover it.

Rows I created: `helio_hel2316/783b60a5-e9eb-47b0-92a0-fbfef257e6d5` (user, with one access token), `helio_hel2316/894d8581-d5dd-4013-87ba-7fd8387ca84d`,
`helio_hel2316/5515b3a7-463e-419d-99c1-3a510b85aa8c`, `helio_hel2316/74dda97d-8b05-4983-91b4-8d0895b2e6f4` (data-source).
Servers stopped with `stop-servers.sh`; nothing listens on 7748 or 10655.

### Verdict: CONFIRM

### Non-blocking notes

- GCS accepts a one-file path of `..` or `.` when a format is stated; the request then goes to the stored bucket's own address. S3 refuses it.
  It never leaves the bucket and create already behaves so, but the S3 refusal would give a clearer message on GCS too.
- `SqlTlsPostgresSpec` lines 62 and 73 can turn any PR's CI red. If it happens on this PR it is the known race. It needs its own small fix.
- `evaluation-2.md` and this report are not committed yet.
