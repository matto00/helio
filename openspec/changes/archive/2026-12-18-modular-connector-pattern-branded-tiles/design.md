## Context

### Current map (verified against the tree at cad3fc26e; corrected by design gate round 1)

- **Driver contract**: `domain/connectors/ConnectorDriver.scala` — `ConnectorDriver[Config]` (`testConnection`,
  `inferSchema`, `fetch`), `ConnectorMetadata`, `FetchOutcome`, `ConnectorResolveContext`. Implementations:
  `RestApiConnectorDriver` (class, 383 lines) and `SqlConnectorDriver` (object, 397 lines).
- **Run path bypasses SPI `fetch`**: `domain/engine/EngineSourceLoadOps.scala:105` calls
  `RestApiConnectorDriver.fetchInUnit`, `:123` calls `SqlConnectorDriver.fetchPooled`. SPI `fetch` serves infer/test.
- **HTTP transport pieces**: `RestRequestIssuer`, `RestRequestComposer`, `RestRetry`, `RestRateLimit`, `RestPagination`,
  `RestPagedFetch`, `PagingEarlyStop`, `RestResponseReads`, `RestRowEstimate`, `TemplateInterpolator`,
  `ConnectionTestFailure` (test deadline), `LargeReadGate`/`DefaultReadPools`/`ReadReservations`, SSRF guard
  (`ContentSourceSupport`).
- **SQL transport pieces**: `SqlConnectionPool`, `SqlPoolRegistry`, `SqlPooledAccess`, `SqlQueryGate`,
  `ReadOnlySqlGuard`/`ReadOnlySqlLexer`, `SqlReadOnlyTxn`, `SqlReadCaps`, `SqlRowReader` (deadline), `SqlRowsClaim`,
  `SqlTls`, `SqlEgressSocketFactories`, `SqlConnectionProbe`. Rows pool: `SourceRowsPool`.
- **Format and flattening today**: root selection and row shaping sit in the connector package (`RestRootSelector`,
  `RestApiConnectorDriver.toRows`, `SqlConnectorDriver.toRows`); nested-JSON flattening is in the engine
  (`domain/engine/JsonFlattener`, `PipelineRowJson`).
- **Where auth lives**: REST — the stored `Connector` (`connectors` table; `config` JSONB read by `ConnectorAuthShape`:
  `authType` none|bearer|api_key, `apiKeyName`, `apiKeyPlacement`, `defaultHeaders`, `implicit`); the secret is
  encrypted in `connector_credentials`; `RestConnectorResolver` joins them per read. SQL — on the source's own config
  (`user`, `password`, redacted via `HasSecrets`); no stored Connector. File kinds and `dataset` have no auth.
- **Registration end to end**: `ConnectorRegistry.all` → `DataSourceKind.All` → `GET /api/connector-types`
  (`ConnectorRoutes`/`ConnectorProtocol`) and helio-mcp `list_connector_types` → per-kind payload in
  `DataSourceProtocol` + `schemas/sources/data-source.schema.json` → `SourceService` and engine loaders → frontend
  `SourceTypeToggle` → `AddSourceModal` form switch → helio-mcp `create_*_data_source`.
- **Stored-Connector create sites (all hardcode `rest_api`)**: `CreateConnectorModal`, `InlineConnectorSetup`, and
  `ConnectorSelectField` (embeds `CreateConnectorModal` in the REST source form); helio-mcp `create_connector`.

Driver claims: all listed files exist; V162 is the highest migration; none is needed here.

## Goals / Non-Goals

**Goals:** name the three layers in code and docs; one declarative brand entry per tile; accessible tiles; an OAuth
slot; a sync-marker seam on the real read path; zero behaviour change for REST/SQL reads and stored rows.

**Non-Goals:** any new connector or third-party logo; OAuth flows; incremental sync; moving driver files; migrations.

## Decisions

**D1 Transport is a declared value, not a file move.** `ConnectorTransport` (sealed `Http`, `Sql`, `File`, `Manual`;
wire `http|sql|file|manual`); required `transport` on `ConnectorMetadata`. README maps transport → files. Object
storage is documented as the next transport, not declared. Rejected: sub-package moves (churn, no behaviour gain).

**D2 Auth vocabulary.** `ConnectorAuthType` (sealed `None`, `Bearer`, `ApiKey`, `Basic`, `OAuth2`; `wire`,
`implemented` false only for `OAuth2`). `basic` today means SQL user/password. `ConnectorAuthShape` and every create
path are untouched; `ConnectorMetadata.authKind` keeps its strings.

**D3 Brand entry.** `ConnectorBrand(id, displayName, kind, transport, authTypes, icon: BrandIcon, defaultBaseUrl:
Option[String], logoUsage: LogoUsage)`; `BrandIcon = Generic(key) | Logo(assetKey)`; `LogoUsage = NoThirdPartyMark |
Checked(guidelinesUrl, checkedOn: LocalDate, notes)`. Seven generic brands, picker order, id = kind:
`rest_api` (icon `globe`; none, bearer, api_key), `csv` (`file-spreadsheet`; none), `dataset` (`table`; none),
`sql` (`database`; basic), `text` (`file-text`; none), `pdf` (`file`; none), `image` (`image`; none). Invariants: ids
unique; kind exists with the same transport; `Logo` ⇒ `Checked`. `logoUsage` never goes on the wire.

**D4 Wire.** `GET /api/connector-brands` in `ConnectorRoutes` (authenticated, beside connector-types);
`ConnectorBrandResponse` `{id, displayName, kind, transport, authTypes, icon: {type, key}, defaultBaseUrl?}`; schema
`schemas/sources/connector-brand-response.schema.json`; seam fixture `shared-test-fixtures/connector-brands/brands.json`.
The backend route spec asserts the response equals it; the frontend keeps a production constant
`FALLBACK_CONNECTOR_BRANDS` (`features/connectors/connectorBrands.ts`) that a jest test pins to the fixture (the
`sqlTlsWarning.ts` pattern; production code never imports `shared-test-fixtures/`). helio-mcp gets no brand tool;
`list_connector_types` gains `transport` (description + `apiTypes`).

**D5 Tiles.** Shared `TileRadioGroup` (`frontend/src/shared/ui/`): `role="radiogroup"` of `role="radio"` buttons,
roving tabindex, arrows move and select (as `SegmentedRadioGroup`); look modelled on the existing card radiogroups
(`CanvasStylePicker`, texture swatches, Appearance type cards): wrapping grid, tokens only, accent checked state,
shared focus ring, decorative icon. `features/connectors/brandIcons.tsx`: key → lucide icon, unknown → `Plug`; later
logos live in `frontend/src/assets/connector-logos/` and map in the same file.

**D5a Selection is a brand id; mounted once.** `AddSourceModal` holds `brandId` (default `rest_api`) and derives
`sourceType = brand.kind`; the five branches keep switching on `sourceType`. The picker moves out of the five branches
to one mount at the top of the configure step, above the name field (a deliberate order change: choose the source,
then name it — how other apps do it; it also stops the CSV→Manual, Manual→SQL, SQL→Text remount that drops focus).
`SourceTypeToggle` becomes `SourceBrandPicker` props `{brands, value: brandId, onChange(brandId)}`; brands load once
in the modal. Only `/api/connector-brands` is requested (the HEL-1774 modal budget is at 91 of 90).

Layout: the configure step renders `<div class="add-source-modal__stack">` (existing class, `gap: var(--space-4)`)
holding the picker field and then the current branch element (the REST/CSV/SQL `<form>` or the dataset/text/PDF/image
stack), so picker → first field is the same 16px field gap every field pair already has; no new spacing rule. The
first tab stop of the configure step becomes the checked tile (stated in the PR body).

Service: `listConnectorBrands()` replaces `listConnectors()` in the same module,
`frontend/src/features/sources/services/connectorService.ts`; `listConnectors` and the frontend `ConnectorMetadata`
type lose their only caller and are removed (comments at `pipelineServiceAccess.ts:84` and `connectorEntityService.ts:2`
updated). Every test file that stubs this module today swaps its `listConnectors` stub for `listConnectorBrands` (the
HEL-1600 network guard fails an unmocked request, and most stubs spread `jest.requireActual`): `App.test.tsx`,
`App.navigation`, `App.phoneSheet`, `App.shellCreate`, `App.strictMode` (via `AppMockFactories`'
`connectorServiceMock()`), `CreatePipelineModal.test.tsx`, `SourcesPage.test.tsx`, `AddSourceModal.pagination`,
`AddSourceModal.restApi`, `AddSourceModal.test.tsx`, the picker's own test, and `AddSourceModalMockFactories`.

**D6 Add Connector create sites unchanged.** Only REST is stored today. Future step (README): when a second HTTP brand
ships, `AddSourceModal` passes the selected brand to `RestApiForm` → `ConnectorSelectField` (filters connectors to
`config.brand` = brand id, generic REST shows unbranded ones) → `CreateConnectorModal`/`InlineConnectorSetup` (pre-fill
`defaultBaseUrl`, limit `ConnectorCredentialField` to the brand's auth types, write `config.brand`).

**D7 Sync marker on the real path.** `SyncMarker` (sealed `Since(Instant)`, `Cursor(String)`); trailing
`syncMarker: Option[SyncMarker] = None` on SPI `fetch`, `fetchInUnit`, `fetchPooled` and every override/fake; the two
engine calls pass `syncMarker = None` explicitly (HEL-606 reads it from the source). Guards on `fetchInUnit` (local
fake server records the request) and `fetchPooled` (query text and rows). `SqlConnectorDriver.scala` is 397 lines: if
it passes ~400, extract a cohesive piece (e.g. `toRows`/row mapping) behaviour-preserving in this change; extracted
code must not add a new direct caller counted by `SqlDirectCallerInventoryGuardSpec`.

**D8 Stored shape.** None changed; no migration. A future `config.brand` must be added to `ConnectorAuthShape` (its
`encode` rewrites `config` from known keys) with a read-back test of existing rows (README warns).

**D9 Google Sheets, worked (README; not built).** (1) brand `google_sheets`: kind `rest_api`, `Http`, `OAuth2`,
`Logo("google-sheets")`, `defaultBaseUrl https://sheets.googleapis.com/v4`, `Checked(<Google guidelines URL>, date)`;
(2) SVG in `assets/connector-logos/` + one `brandIcons` line; (3) brand-aware create per D6; (4) OAuth token issuance
and refresh (HEL-595) behind `OAuth2`; (5) format: Sheets answers `values` (header row + row arrays), which
the REST row shaping does not map to objects — the Sheets ticket adds a row-shape option to the REST source config
applied in `RestRootSelector.rows`, the one function both run paths (`fetchInUnit` and the paged path, via
`toRowsEither`) and the preview reach (the source-format boundary today, in the connector package; `toRows` has no
production caller). `rows(json, rootSelector)` takes no config today, so that ticket widens it and its call sites.
Nested flattening stays in `JsonFlattener`. HTTP retries, rate limits, timeouts are inherited from the HTTP transport.

## Risks / Trade-offs

- Brands beside kinds can drift: kind/transport invariant test plus the shared fixture.
- The picker moves above the name field and becomes radios: every locator using role button/group on it changes
  (tasks list each site); the contrast-guard exemption `[add-source-modal__type-btn]` (`finish.ts:75`) stays while
  `SqlTab`/`UnstructuredSourceForm` still use that class; the tiles must pass the guard with no exemption.

## Planner Notes

- Self-approved: no package moves (D1), no Add Connector tile step (D6), no MCP brand tool (D4), picker-first order.
- Split considered and rejected (design gate round 1 agreed: a backend-only PR ships an unused route).
