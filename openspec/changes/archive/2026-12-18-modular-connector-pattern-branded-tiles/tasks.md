## Standing Constraints

- [C0] Red first (driver C12): write the Tests-group tests first, record and commit the raw red run as .txt before any
  implementation code, then implement. The task order below is grouping, not execution order.

### Backend

## 1. Backend: transport, auth vocabulary, sync marker

- [x] 1.1 Add `ConnectorTransport` (Http/Sql/File/Manual, `wire`) in `domain/connectors/` (design D1)
- [x] 1.2 Add required `transport` to `ConnectorMetadata`; set it on all 7 registry entries (REST, SQL companions too)
- [x] 1.3 Add `transport` to `ConnectorMetadataResponse` and its format (`ConnectorProtocol`)
- [x] 1.4 Add `ConnectorAuthType` (None/Bearer/ApiKey/Basic/OAuth2, `wire`, `implemented`) — no caller changes (D2)
- [x] 1.5 Add `SyncMarker` (Since/Cursor) and trailing `syncMarker: Option[SyncMarker] = None` on SPI `fetch`,
  `RestApiConnectorDriver.fetchInUnit`, `SqlConnectorDriver.fetchPooled`, every override and test fake; ignored (D7)
- [x] 1.6 `EngineSourceLoadOps` REST and SQL loads pass `syncMarker = None` explicitly
- [x] 1.7 If `SqlConnectorDriver.scala` passes ~400 lines, extract a cohesive piece behaviour-preserving (D7)
  (the three refusal exceptions moved to `SqlRefusalExceptions.scala`; the driver is 379 lines)

## 2. Backend: brand layer and route

- [x] 2.1 Add `ConnectorBrand`, `BrandIcon`, `LogoUsage`, `ConnectorBrandRegistry.all`: 7 generic brands, D3 auth types
- [x] 2.2 Add `ConnectorBrandResponse` + format in `ConnectorProtocol` (no `logoUsage` on the wire) (D4)
- [x] 2.3 Mount `GET /api/connector-brands` in `ConnectorRoutes`, authenticated, beside `connector-types`
- [x] 2.4 Add `schemas/sources/connector-brand-response.schema.json` and `shared-test-fixtures/connector-brands/brands.json`
- [x] 2.5 Rewrite `domain/connectors/README.md`: layer map, transport → files, where auth lives (`basic` = SQL today),
  run path vs SPI, format/flattening locations (`RestRootSelector.rows` is the row-shape seam), sync marker, "how to add a connector" (brand-only, new kind, new
  transport), brand-aware create sites (D6), Google Sheets worked (D9), stored-brand warning (D8)

### Frontend

## 3. Frontend: tiles

- [x] 3.1 Add shared `TileRadioGroup` (+ CSS, tokens only, card-radiogroup look) in `shared/ui/`, export it (D5)
- [x] 3.2 Add `features/connectors/brandIcons.tsx` (key → lucide, unknown → `Plug`), `features/connectors/connectorBrands.ts`
  (`FALLBACK_CONNECTOR_BRANDS` constant + type), and `listConnectorBrands()` in `sources/services/connectorService.ts`
- [x] 3.3 Replace `SourceTypeToggle` with `SourceBrandPicker` (`{brands, value: brandId, onChange}`) on `TileRadioGroup`
- [x] 3.4 `AddSourceModal`: hold `brandId`, derive `sourceType` from the brand, load brands once, render one
  `.add-source-modal__stack` holding the picker then the branch element, remove the five per-branch mounts (D5a);
  keep `SqlTab`/`UnstructuredSourceForm` type-btn use
- [x] 3.5 Remove the now-unused `listConnectors` and frontend `ConnectorMetadata`; update the comments at
  `pipelineServiceAccess.ts:84` and `connectorEntityService.ts:2` (D5a)
- [x] 3.6 Swap `listConnectors` stubs for `listConnectorBrands` in every file D5a lists (both mock factories, the five
  App.* tests via `connectorServiceMock()`, CreatePipelineModal, SourcesPage, AddSourceModal.{pagination,restApi,test},
  the picker test)
- [x] 3.7 Document `TileRadioGroup` in DESIGN.md's shared-components list

## 4. Agent surface and docs

- [x] 4.1 helio-mcp: `transport` in `apiTypes` for connector types; name it in `list_connector_types`' description;
  update any golden/snapshot pinning that description (no deploy)
- [x] 4.2 helio-api-contract skill: `GET /api/connector-brands` entry and `transport` on `GET /api/connector-types`

### Tests

## 5. Tests (written first, see C0)

- [x] 5.1 Backend: `ConnectorBrandRegistrySpec` — 7 generic brands in order with D3 auth types; ids unique; kind exists
  with same transport; a `Logo` without `Checked` fails the invariant (mutation: drop the check, test goes red)
- [x] 5.2 Backend: `ConnectorRegistrySpec` — transport per kind; other fields unchanged from pre-change values
- [x] 5.3 Backend: route spec — `GET /api/connector-brands` equals the fixture, 401 unauthenticated; connector-types
  carries `transport`; spi metadata scenarios carry transport
- [x] 5.4 Backend GUARD (cannot go red: `ConnectorAuthShape` is untouched): pre-change row shapes read back unchanged;
  `ConnectorAuthType.OAuth2.implemented == false` (red before 1.4 exists)
- [x] 5.5 Backend: sync-marker guards on the run path — `fetchInUnit` request recorded by a local fake identical with
  and without a marker; `fetchPooled` query and rows identical; engine load passes `None` (mutation-checked)
- [x] 5.6 Frontend jest: `TileRadioGroup` radio semantics, roving tabindex, arrows; fixture icon keys resolve; unknown
  key → fallback; picker 7 tiles in order; brand → form; fetch-failure fallback; CSV→Manual→SQL arrows keep focus;
  the modal requests `/api/connector-brands` and never `/api/connector-types`
- [x] 5.7 Update locators for role radio/radiogroup and the new order: e2e `hel1079:51`, `hel910:116`, `hel968:42`,
  `hel968:67`, `hel2034-button-groups:87`, `hel2010-source-warning-spacing:311`, `hel2034-add-source-suite.ts:33`/`:64`;
  jest `SourceTypeToggle.test.tsx` (4 sites, moved to the new picker's test); tiles pass the contrast guard unexempted
- [x] 5.7a Re-specify (deliberately, same `FIELD_GAP`/`LABEL_GAP` tolerances, not looser) the HEL-2034 rhythm
  measurements in `e2e/support/hel2034-add-source-suite.ts` for the new order: picker → name field (was name → type,
  :75), name field → next element (was type → next, :76-79), Ingestion method from the field above it (:88-94),
  dataset chips-to-hint from the element above the hint (:101)
- [x] 5.8 helio-mcp test: `list_connector_types` passes `transport` through
- [x] 5.9 e2e: Add Source tiles — arrow across CSV→Manual→SQL keeps focus, both themes, 390px no horizontal scroll
  (picker and REST form), lane DB only
- [x] 5.10 Run existing AddSourceModal, Connectors, REST/SQL driver and engine load suites: green, with only the stub
  swap (3.6) and the locator/order updates (5.7, 5.7a) changed
