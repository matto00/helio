## Standing Constraints

- [C1] Never open, search or print a secrets file (.env*, scripts/concertino/.concertino.env, .claude/settings.local.json) or dump an environment.
- [C2] Never call Snowflake or use a real account or key. Fakes bind port 0 on loopback; test keys are generated in the test.
- [C3] The private key never leaves Helio and never appears in a response, log, error, MCP result, commit or command line.
- [C4] No product code before the driver's word on the checkpoint (design.md, "Checkpoint answers").
- [C5] Red first with mutations; the raw red run is committed as .txt, saved whole by the runner.
- [C6] V175 only; its kind list is copied from the newest migration on origin/main again right before the merge. No other migration.
- [C7] `snowflakeSource` is off for every tier.
- [C8] BigQuery specs stay unedited and green when shared code is extracted from BigQuery files.
- [C9] No file this change creates or grows is over about 400 lines.
- [C10] At most 2 workers under `nice -n 19`; `HELIO_TEST_JVM_XMX=2g`; one sbt with `-J-Xmx6g`; lane database `helio_hel542`; edits with Write/Edit only.
- [C12] docs/feature-flags.md names HEL-2288 (samples load on request) as a condition that must be on main before `snowflakeSource` is turned on.
- [C11] No merge before the driver's word; report the PR and how the key is handled before the auditor runs.

## 1. Red first

- [x] 1.1 Write the failing specs of sections 4 and 5 for the guard, account, key, reader and driver; commit the raw red run before the code they test

## 2. Backend

- [x] 2.1 V175 migration; verify the Flyway chain applies on the lane database and a `snowflake` row inserts
- [x] 2.2 `SnowflakeSourceConfig`, `SnowflakeSource`, `DataSourceKind.Snowflake`, `ConnectorAuthType.KeyPair`, metadata in the registry; `ConnectorRegistrySpec` passes
- [x] 2.3 `SnowflakeSqlLexer` and the `snowflake` dialect of `ReadOnlySqlGuard` (D5); guard specs of the other dialects unedited and green
- [x] 2.4 `SnowflakeAccount`, `SnowflakePrivateKey` and the JWT (D6, D7); their specs pass
- [x] 2.5 Extract `CountedRows` and share the string and number prices (D3); BigQuery specs unedited and green
- [x] 2.6 `SnowflakeReplyReader` (Jackson, one row at a time) and `SnowflakeTypes` (D2, D9); specs pass at every chunk split
- [x] 2.7 `SnowflakeHttp` and `SnowflakeStatements` (D1, D2, D4): submit, poll, partitions, cancel; specs pass against the fake
- [x] 2.8 `SnowflakeConnectorDriver` (D3, D4, D5, D10): gate, key, layers, both deadlines; driver spec passes
- [x] 2.9 Payloads, codec, redaction, `SourceCredentialLinks`, schemas; schema-drift check passes
- [x] 2.10 `SourceSnowflakeOps`, config-edit refusal, routes, engine and sample arms, limit-error texts; every `s3` site checked with a fresh `git grep`
- [x] 2.11 Flag, off message, readiness, brand entry; flag and brand specs pass

## 3. Frontend

- [x] 3.1 Types, service, `BRAND_FORMS.snowflake` with `feature`, generic icon, `labelForKind`, list and detail rows; typecheck passes
- [x] 3.2 `SnowflakeForm` (D12) with the cost note, in both themes and at 390 px; its jest spec passes

## 4. Backend tests

- [x] 4.1 Guard: each Snowflake case of the spec, `->>` and `SYSTEM$` inside a string and a comment, accepted queries; one mutation per rule shown red
- [x] 4.2 Account table (accepted, refused, host built); key table (encrypted, PKCS#1, EC, 1024-bit, junk); JWT verified with the public key
- [x] 4.3 Fake Snowflake server: checks headers, body and signature; plays `202`, `429`, `401`, `422`, `408`, `3xx`, gzip partitions, silence, a cut body
- [x] 4.4 Order of requests: test sends only `EXPLAIN`; schema sends only `LIMIT 0`; a run sends `EXPLAIN` first and nothing after a refusal
- [x] 4.5 Deadline and cancel: one cancel per unfinished statement, none after a finished one, a refused and a silent cancel; slots, reservations and rows given back
- [x] 4.6 Limits: row cap plus one, 192 MB, a cell over the limit, a wide row that stops part way, code `391908`, a partition over 8 MiB expanded, rows before metadata; one giant value and a gzip bomb, each with the bytes read and the peak held asserted
- [x] 4.7 Types: every documented wire form, nulls, extreme numbers, duplicate and same-hash names
- [x] 4.8 Key leaks: every response, log line at DEBUG, error and `toString`; key row deleted with the source and by teardown
- [x] 4.9 Flag off: brand hidden, 403 on create, infer, test, edit; an owner without the flag refused with no decrypt and no request
- [x] 4.10 A pipeline over a `snowflake` source runs end to end against the fake

## 5. Frontend and e2e tests

- [x] 5.1 Jest: form body, key cleared after save, cost note, server errors shown; brand fixture seam
- [x] 5.2 e2e `hel542-snowflake-source`: tile absent without the flag, form with it, a bad key gets the curated 400; exact flag maps updated

## 6. Docs

- [x] 6.1 Connectors README (Snowflake section, and the steps "How to add a connector" lacks), helio-api-contract skill, `docs/feature-flags.md`
- [x] 6.2 `docs/snowflake-sources.md`: read-only service user and role, key pair, network policy, cost and schedule arithmetic, automatic reads, what a failed cancel can still cost, limits, what has never run
- [x] 6.3 `first-real-test.md` in this change: the owner's short checklist for the first real account
