## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `852d9020d2bb7b5688e408943ba49fbabc028934`. The diff base was resolved live with `resolve-review-base.sh` as `572f9d54a3138c47f324649106d07e102839e8d8` (origin/main, HEL-2185). The spawn-cwd guard printed `READY`. The worktree was clean except for the untracked `evaluation-2.md`.

The merge commit 852d9020d brings in only HEL-2185 (frontend routing and its openspec archive). The HEL-504 work is 8d39ec6d8, a01c97143 and f2fdba6e1.

### What I verified (with evidence)

**Design shape.** The work follows the connectors README, not the ticket's literal file list. A Sheets source is a `rest_api` source whose Connector has `authType: oauth2` and `oauthProvider: google_sheets`. There is no new kind. The proposal states this deviation and the restated DataType criterion. I accept both: they match the brief's rule that the README wins.

**Backend specs, run fresh by me.** I ran `nice -n 19 sbt -J-Xmx3g "testOnly <the 5 HEL-504 specs>"`. Result: exit 0, `Tests: succeeded 71, failed 0`.
- Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-504/evidence/.concertino/scratch/HEL-504/skeptic-final-sbt-sheets.txt`.
- For the wider package runs (domain.*, api.routes.sources.*, services.sources.*, api.protocols.*), I rely on the commands and exit summaries evaluation-2 pasted. The merge since then touched no backend file.

**Frontend.** I ran `npm ci`, then jest on `features/connectors`: 13 suites, 99 tests passed. The output is in scratch as `skeptic-final-jest-connectors.txt`.

**Live run on the lane backend.** I started the servers with `start-servers.sh`, with `DATABASE_URL=jdbc:postgresql://localhost:5432/helio_hel504?user=$USER` exported in the same command. `assert-phase.sh servers` printed PASS. I registered a fresh user, `hel504-skeptic1@example.com`. Results:
- `POST /api/connectors` with oauth2 + google_sheets, the real Sheets base URL and an empty credential returned `201`, `pending:false`.
- `POST /api/sources` with `{spreadsheetId, tab, range}` returned `201`. The endpoint is derived as `/spreadsheets/1AbC-d_9/values/'Q1%20Sales'!A1:C10`, with the three query params, `rootSelector values` and `rowShape header_row`.
  - `fetchError` is "Google Sheets is not connected: connect your Google account, then try again".
  - That message proves `Main` wires a token source into the production driver. Without one, the text would be "...not configured on this server". This partly answers the evaluator's note that no test exercises Main's wiring.
- A client-supplied `method: POST`, `body` and `endpoint .../x:batchUpdate` on create was overwritten to GET with the derived endpoint (201, normalised).
- A bad spreadsheetId returned `400` naming the parameter.
- With no grant, preview and refresh returned `502` with the curated message, not 500.
- A pipeline run over the source returned `422 "Pipeline execution failed"`. The backend log shows `IllegalArgumentException: Google Sheets is not connected...` from `EngineSourceLoadOps.loadInUnit`, so the run reaches the new token path and fails curated, not with a 500.
- PATCHing the source config to POST with a body is accepted as a config edit (D8: edits are not normalised). Every read then fails at the guard with "Google Sheets sources are read-only: only GET requests are allowed" (create envelope `fetchError`, preview 502). No write is possible.
- Connector refusals, each `400` with a named message:
  - a PATCH of baseUrl to another host;
  - a PATCH of authType to `none`;
  - creating an oauth2 connector on another base URL;
  - `PUT /credential`.
- A header-only PATCH that keeps `oauthProvider`, which is exactly what the Edit modal sends, returned `200` and kept the provider.

**AC trace:**
1. *Create reads the range, infers from the header row, stores the schema (restated).* `SourceService.normalizeForConnector` → `GoogleSheetsSourceConfig.normalize`, then `RestRootSelector.rows(..., rowShape)` → `RestRowShape.headerRow`. Covered by `GoogleSheetsSourceFlowSpec`: "read the range ... store the inferred schema" asserts the stored `inferred_schema` names and types and the stored `rowShape`. Met.
2. *Stored per-user token, refreshed on expiry. A missing or revoked grant is the fetch-error envelope, not a 500.*
   - `RestConnectorResolver.oauthToken` → `ConnectorTokenSource` → `GoogleSheetsConnectorTokenSource` → `GoogleSheetsTokenProvider.accessTokenFor(owner)`.
   - The flow spec covers "refresh a token that expires within 60 seconds" and "no grant". The driver spec covers each curated token error.
   - I confirmed the no-grant envelope live, as above. Met.
3. *Read-only.*
   - `GoogleSheetsRequestGuard` (GET, no body, no paging, pinned base URL, provider) runs in the resolver before the token is read and again in `composeRequest`.
   - `joinUrl` always appends to the pinned base, so the host cannot change.
   - The grant scope is `GoogleSheetsScopes.Readonly` (`spreadsheets.readonly`).
   - `git grep` finds no Sheets write call. Met.
4. *No credential in the response.* The connector response has no credential field. `RestTokenRedaction` scrubs the token from upstream error text before it is capped.
   - Driver spec: "replace the access token ... and keep it out of every log line" (log appender on the driver logger).
   - Flow spec: "never put the token in a fetch error, even when Google echoes it".
   - Mutation 5.8 makes both fail. Met.
5. *ScalaTest with the Sheets API mocked.* Local Pekko stub servers plus `StubGoogleTokenClient`; no real Google account. The live run made no Google call (no grant, so the token source short-circuits). Met.
6. *Backward compatible.* `rowShape` is optional, and the stored decode is total ("decode a stored config that has no rowShape, and one with an unknown value"). The bearer error text stays byte-identical ("leave a bearer connector's error text byte-identical"). `ConnectorAuthShape` reads old rows back unchanged. `DataSourceKind` is unchanged. Met.

**Brief items:**
- *Runs in a pipeline.* `GoogleSheetsSourceFlowSpec` "a pipeline run over a Sheets source" submits a real run through `PipelineRunService` and asserts shaped rows and the owner's Bearer token. Mutation 5.7 (`rowShape` dropped in `fetchInUnit`) makes it fail. The live run confirms the run path reaches the token source.
- *One token path.* `GoogleSheetsTokenWiring.build` is the only production construction, called from `Main`. It passes `tokenSource` to the driver and `provider` to `GoogleSheetsSettings.tokenProvider`. The `GoogleSheetsWiring` fallback (`getOrElse new ...`) only runs when no provider is passed, which means specs. It is the same class, not a second mechanism.
- *No brand.* No brand registry entry, SVG or tile in the diff. `ConnectorBrandRegistry` is untouched.
- *OAuth2 flip.* `ConnectorAuthType.OAuth2.implemented = true` is stated (D10) and pinned by `ConnectorAuthTypeSpec`.
- *README correct against the code.* I checked each worked-example step against the named classes: `GoogleSheetsConnectorRules`, `GoogleSheetsSourceConfig.normalize`, `GoogleSheetsRequestGuard`, `GoogleSheetsTokenWiring.build` in Main, `RestRowShape`, `RestTokenRedaction`. They match. One small staleness is listed in the notes.
- *File length.*
  - `RestApiConnectorDriver.scala` went from 392 to 396 lines, so it is under 400.
  - `schemas/sources/data-source.schema.json` went from 397 to 402 lines. That is a JSON contract, not a source file. On main, `panel.schema.json` (404 → 409 via HEL-2028/HEL-2048) and `workspace-context.schema.json` (586) were merged past 400 after the 2026-12-02 rule, so the rule has not been applied to schemas. No other created or changed file is near 400.
- *Red first and mutations.*
  - `evidence/red-run.txt` is raw sbt output in which the new specs fail on assertions against signature-only stubs. It was committed in 8d39ec6d8, before a01c97143.
  - Each mutation file (5.1–5.8 and 6.1) is raw sbt output with the specific named tests failing.
  - Mutation 5.3 (caller instead of owner) fails the token-owner tests, including the run.

**UI (DESIGN.md judgment).** I checked the Connectors page and the Edit modal in dark and light.
- Screenshots:
  - `/home/matt/Development/helio/.concertino/runs/HEL-504/evidence/.concertino/scratch/HEL-504/skeptic-final-edit-sheets-dark.png`
  - `/home/matt/Development/helio/.concertino/runs/HEL-504/evidence/.concertino/scratch/HEL-504/skeptic-final-edit-sheets-light.png`
  - `/home/matt/Development/helio/.concertino/runs/HEL-504/evidence/.concertino/scratch/HEL-504/skeptic-final-testconn-both-dark.png`
- The change is small: one new auth label ("Google Sheets" in the Credential column), no "Replace credential" button, and a new hint string.
- It reuses the existing `FormField` hint and credential-row components with no new styles, and the two themes match.
- The test-connection error for a Sheets connector renders exactly like the existing bearer failure next to it.
- The masked `••••••••` for a connector with no credential is the same pre-existing treatment `authType: none` already gets. It is slightly incongruous next to "holds no credential", but it is not off-pattern for this screen. Not blocking (note below).

**Cleanup.** I stopped the servers with `stop-servers.sh` (`STOPPED ports=5936,8843`), and both ports are free. I started no stub server. My test user, connectors, sources and pipeline are in the lane DB `helio_hel504`, which is dropped at delivery.

### Verdict: CONFIRM

### Non-blocking notes
- The pipeline-run failure for a missing grant surfaces as the generic `422 "Pipeline execution failed"`. The curated text is only in the log and the run record path. This is the existing behaviour for every REST connector failure (`PipelineRunSupport.scala:46`), so it is not a regression. D9's "a run fails named for its source" is therefore not literally true at the HTTP response.
- The README's REST bullet under "Where auth lives" (README.md ~47-49) still lists `authType none | bearer | api_key` without `oauth2`/`oauthProvider`. The paragraph above it is correct.
- The README gives the reason for having no brand as the logo-usage check, while design D2 says it is because a brand entry ships a picker tile (HEL-514). Both are true; the README could cite HEL-514.
- A Sheets source's config can be PATCHed to POST/body. This is refused at every read but persisted as an unreadable config. Normalising or refusing at edit time belongs with the edit UI (HEL-514).
- These evaluator notes stand as they were reported: the masked credential for oauth2 connectors, and a bearer→oauth2 PATCH leaving an unused credential row.
