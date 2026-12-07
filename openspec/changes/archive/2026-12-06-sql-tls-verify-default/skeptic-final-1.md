## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `354d8978252d0a5e9904301f9391ca3af97734e7`. That is the merge of origin/main `ce2c79bf0` onto `3b111d664`. The base was
resolved live with `resolve-review-base.sh` and equals `ce2c79bf0c82b37f8653fc88d91c93a86771869a` (also fetched live, `origin/main` =
`ce2c79bf0`). evaluation-2.md reviewed `3b111d664`, not the merged HEAD, so I re-ran the relevant gates on the merged HEAD myself.

Persisted evidence:
- Gate output and measurements: `/home/matt/Development/helio/.concertino/runs/HEL-1864/evidence/.concertino/scratch/HEL-1864/skeptic-final/merged-head-gates.txt`
- Screenshots, same directory:
  - `01-detail-insecure-light.png`: misnamed. It is the DARK theme, detail panel with the settings form closed.
  - `02-settings-open-dark.png`
  - `03-settings-open-light.png`
  - `04-create-form-insecure-light.png`

### What I verified (with evidence)

**AC1: the default is verify-full / VERIFY_IDENTITY.**
- `SqlTls.properties` (SqlTls.scala:69-92) is the only TLS mapping:
  - Postgres verify: `sslmode=verify-full`, plus Helio's `SqlTlsPgSslFactory`, which wraps `SSLSocketFactory.getDefault`, so it uses the
    JVM trust store, as owner ruling 3 requires. It also sets a hostname verifier that throws a typed exception.
  - MySQL verify: `sslMode=VERIFY_IDENTITY` and `fallbackToSystemTrustStore=true`, with no `allowPublicKeyRetrieval`.
- `buildJdbcUrl` lost the MySQL `useSSL=false&allowPublicKeyRetrieval=true` query (SqlConnectorDriver.scala:77-83).
- The default lives in one place: `SqlTlsMode.Default = Verify` (SourceConfigs.scala).
- Absent or null on the wire means verify. An unknown stored value also reads as verify (fail closed).
- Live probe on the lane backend:
  - `POST /api/sources` without `tlsMode` stored `"tlsMode":"verify"`.
  - `"off"` got 400 `tlsMode must be "verify" or "insecure"`.

**Chokepoint.**
- `grep DriverManager|buildJdbcUrl|connectionProperties|HikariConfig` over backend main finds one user-SQL opener: `SqlConnectorDriver.connect`,
  at line 164.
- The only other `DriverManager` use is `PipelineRunNotifyBus`, which is Helio's own DB and out of scope.
- The TLS Properties are set first. The keys set after them (user, password, socketFactory, loginTimeout, maxResultBuffer,
  maxAllowedPacket) do not collide with any TLS key.
- The database name pattern still stops URL parameter injection. A host carrying `?`/`/` fails the connect-time egress resolution, which
  fails closed.

**No credential before verification.**
- `SqlTlsMysqlSpec` asserts that no HandshakeResponse arrives on any verify refusal: a self-signed server, a server without `CLIENT_SSL`, and a
  trusted certificate for another host.
- `SqlTlsPostgresSpec` covers the same for Postgres.
- Every case passed on the merged HEAD (below). I read the fake server (FakeMysqlTlsServer.scala): the flags are set only after a real packet
  read, so the assertions are not vacuous.

**AC2: per-source opt-out, with warnings in the UI and MCP.**
- `tlsMode` is accepted on:
  - `POST /api/sources` (live: 201, stored `insecure`);
  - inline and proposal roots (shared `SqlSourceConfigPayload`, `jsonFormat9` in both codecs);
  - config PATCH (`SqlEditable` contains `tlsMode` and is not shaping).
- Live config PATCH results:
  - `insecure` → 200, no `inferredSchema`/`fetchError`.
  - `null` → `verify`.
  - `7` → 400.
  - `host` → 400 "cannot be changed".
- Owner only: `SourceConfigEditService.patch` runs `findByIdOwned` before any key logic, so a grantee gets the existing 404 for every key,
  `tlsMode` included.
- helio-mcp:
  - `create_sql_data_source`, `update_data_source`, `create_pipeline` and `add_root` forward `tlsMode` and carry `tlsWarning`.
  - The full `list_data_sources` item carries it too.
  - `sqlTls.test.ts` and `updateDataSource.test.ts` pass: 52/52.
- `shared-test-fixtures/sql-tls/warning.json` pins the warning text to the owner's exact wording, in both the frontend and MCP.
- Curated refusal: `SqlTls.RefusedMessage` names `tlsMode` and `"insecure"`.
  - `SqlTlsRoutesSpec` and `SqlTlsAnalyzeProposalRoutesSpec` cover it over HTTP.
  - `SqlTlsRunStatusSpec` covers run, dry run, sample, previews, refresh and infer.
  - All passed on the merged HEAD.
- The evaluator reports mutations A/B/C. I did not repeat them. Their targets are unchanged by the merge: `git diff 3b111d664 354d89782`
  touches no TLS file.

**AC3: existing connectors migrated, with the owner decision recorded.**
- The ticket's owner rulings record "grandfather-flagged".
- `V155__sql_sources_tls_mode_grandfather.sql` sets `tlsMode: "insecure"` where `source_type = 'sql'`, the config is a jsonb object, and no
  `tlsMode` exists yet. It is bracketed by `NO FORCE` / `FORCE ROW LEVEL SECURITY`.
- `'sql'` is the stored kind (DataSource.scala:98, :262).
- `SqlSourcesTlsModeGrandfatherMigrationSpec`:
  - It runs Flyway to 154, then all migrations, as a NOSUPERUSER NOBYPASSRLS role with FORCE RLS on.
  - It asserts that both old rows get `insecure`, `rowCap` is kept, an existing `verify` is untouched, csv is untouched, and FORCE is restored.
  - It passed on the merged HEAD.
- The lane DB's `flyway_schema_history` shows 155 applied.

**Migration version.**
- V155 is free on `origin/main`: its highest is V154, and there are 0 V155 files in `git ls-tree origin/main`.
- No open PR adds V155-V159: I scanned `gh pr diff --name-only` for every open PR.
- `node scripts/check-migration-versions.mjs` passes on the working tree, and so does `--ref HEAD` (exit 0 both).

**Merge interaction (HEL-1862, HEL-1996, HEL-2004).**
- The merge brought assistant `test_connection` gating, the migration-version script, `SourceRowsDeadlockSpec` and
  `ProposalRestPaginationCarryoverSpec`. Of the merged-in test files, only the assistant ones build SQL configs, and they mock `SourceService`.
- The assistant `test_connection` SQL branch (AssistantToolExecutor.scala:209-219) decodes `SqlSourceConfigPayload`, which is now
  `jsonFormat9`, so `tlsMode` is carried. It calls `sourceService.testSql`, which runs `toDomainChecked` and then `ConnectionTest.run`
  through the same `connect` chokepoint and `SqlConnectionProbe` TLS arm that `SqlTlsRoutesSpec` proves over `POST /sources/test`.
- `VerifiedConfig.Sql` compares the whole payload, including `tlsMode`. A config tested under verify therefore cannot be proposed as insecure
  without a fresh `test_connection` (fail closed).
- On the merged HEAD I ran `testOnly` over 47 suites: every TLS spec, every assistant spec, the merged-in specs, and the config-edit specs.
  Result: 470 succeeded, 0 failed, 0 aborted, 0 canceled. `SqlConnectorTlsSpec` therefore ran rather than cancelled.
- The merge brought no frontend, MCP, schema or fixture changes besides `frontend/package-lock.json`.
- Frontend `src/features/sources` jest, after `npm ci`: 57 suites, 546 tests, all pass.

**MySQL server without TLS, under insecure.**
- `SqlTlsMysqlSpec` "insecure should send a plaintext HandshakeResponse to a server without TLS" passed on the merged HEAD. The fake
  advertises no `CLIENT_SSL`, and `plaintextResponse` is set only when a >32-byte HandshakeResponse is read.
- This proves the claim at the protocol boundary that design D6 promised. No real MySQL was used (C15).

**Secrets.**
- The new refusal log lines are fixed strings (SqlConnectorDriver.scala:256-258, SqlConnectionProbe.scala:37-39). No cause or config is
  interpolated.
- No `.p12`/`.pem`/`.key`/`.crt` file is in the diff.
- The evidence files have no private-key or certificate content. `SqlTlsTestCerts` passes a test-runtime store password to `keytool` and never
  prints it.
- The live API responses show `"password":"***"`.

**UI: the two deferred notes, judged in the running app at port 7296, both themes.**
- The warning shows twice while settings are open (screenshots 02 dark, 03 light). I measured 2 `.sql-tls-warning` nodes, one inside
  `.edit-source-settings` and one in the panel.
  - This is NOT a defect against the approved design. The spec delta `sql-connection-tls/spec.md:99-101` requires the warning "on the source
    detail panel whether or not its settings form is open, in the source's settings form". That reading went through five design-gate rounds.
  - The duplication is also defensible: the panel copy reports the saved state, and the in-form copy follows the unsaved toggle.
- The panel warning sits flush under Save/Cancel. Measured: form bottom = Save row bottom = panel warning top = 644.78 px, a 0 px gap. As a
  control, with a verify source and the form open, the next sibling `.source-detail-panel__empty-schema` sits 12 px below via its own
  `margin-top`.
  - This is a real but minor spacing blemish.
  - It is inherited, not introduced. The warning reuses the REST `pagingWarning` treatment that D5 mandates ("same pattern and tokens"), and
    `source-detail-panel__paging-warning` has the identical `margin-bottom`-only box in the identical slot after `EditSourceSettings`
    (SourceDetailPanel.tsx:248-270, SourceDetailPanel.css:239-250). A REST source with a paging warning shows the same 0 px adjacency today.
  - Fixing only the TLS copy would make the two warnings inconsistent. The right fix is to both warnings together, as polish. It does not block.
- Token use: `SqlTlsWarning.css` uses only `--space-*`, `--app-warning-surface`, `--app-text`, `--app-radius-sm` and `--text-xs`.
  - Icon plus text, `role="status"`.
  - Readable in light (warm wash) and dark (amber wash): screenshots 01/02 dark, 03/04 light.
- Create form (screenshot 04, light): "Verify TLS certificate (recommended)" is on by default, and turning it off shows the warning. It uses
  the shared `Toggle`.
- Console: no errors, other than the two 400s I provoked on purpose with bad PATCH bodies.

### Verdict: CONFIRM

### Non-blocking notes
- **Warning spacing.** `.source-detail-panel__paging-warning` and `.sql-tls-warning` both sit flush (0 px) under the open settings form's
  Save/Cancel row. A shared follow-up could fix both together, for example by giving the warning a `--space-3` gap when it follows the form.
  - Inside the settings form, `.sql-tls-warning`'s `margin-bottom: var(--space-3)` stacks on the column gap. That leaves about 28 px between
    the warning and "Row cap", against about 8 px between the toggle and the warning. A `className` override that drops the margin inside
    `.edit-source-settings__tls` would even it out.
- **Assistant.** The assistant's `test_connection` tool description (AssistantProposalToolSchemas / golden JSON) still lists the SQL config as
  `{..., rowCap?}` without `tlsMode`. Design D5 kept the assistant prompt out of scope (HEL-1862 ownership).
  - The behaviour is safe either way: an absent value means verify, and a refusal names the opt-out.
  - The assistant can nonetheless choose `"insecure"` on the user's behalf after reading the curated refusal. The owner then sees the warning
    on the created source.
  - Worth naming in the PR body or a follow-up.
- **Test coverage.** No test pins the spec scenario "Grantee cannot change tlsMode" for the `tlsMode` key specifically. It holds by
  construction (`findByIdOwned` runs before any key handling) and is covered by the generic config-PATCH ownership tests.
- **Evaluator evidence.** evaluation-2.md certified `3b111d664`. This report is the merged-HEAD (`354d89782`) verification of the
  TLS/assistant/migration surfaces. I did not re-run the full 8-shard backend suite on the merged HEAD; the merge touched no file this change
  edits.
- **Gate defect check.** No report I drilled into discloses unsound evidence-directory mtimes. No claim here rests on mtime ordering.
