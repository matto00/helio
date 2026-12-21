## Context

Verified on `5fc21aba1` (main, 2026-12-18); round 2 incorporates the design-gate skeptic's round-1 findings
(`skeptic-design-1.md`), each re-checked against the tree.

- A Sheets source is a `rest_api` source on a connector with `config {authType: "oauth2", oauthProvider:
  "google_sheets"}` and base URL `https://sheets.googleapis.com/v4` (`domain/connectors/README.md` "Worked example",
  `GoogleSheetsSourceConfig.normalize`). The request is derived from `parameters {spreadsheetId, tab, range}` only in
  `SourceService.validateRestCreate` (`:140`). `/api/sources/infer` (`SourceInferTestOps.inferRest`) does NOT
  normalize, so the REST "Preview schema" step cannot preview a Sheets source.
- `POST /api/sources` that inserts then fails to read answers `CreateSourceResponse(source, inferredSchema = None,
  fetchError = Some(..))`: the source EXISTS after a fetch error (`CreateSourceEnvelope`). There is no companion
  DataType (removed by HEL-904); the envelope is `{source, inferredSchema?, fetchError?}`.
- Connector config storage: create stores the client's raw config with the server-owned `implicit`
  (`ConnectorEntityService.scala:91`); PATCH replaces `config` wholesale, carrying only `existingImplicit`
  (`:120-124`). `ConnectorAuthShape.encode` rewrites config only in `ConnectorCompletionService.scala:68` and
  `ImplicitConnectorConfig.scala:32`.
- Brand layer: `ConnectorBrand`, `ConnectorBrandRegistry`, `GET /api/connector-brands`,
  `schemas/sources/connector-brand-response.schema.json`, `FALLBACK_CONNECTOR_BRANDS`,
  `shared-test-fixtures/connector-brands/brands.json`, `SourceBrandPicker`. The main `connector-brands` spec pins
  "exactly 7 brands, all generic". `AddSourceModal` keeps `brandId`, derives `sourceType` from the brand's kind, and
  shows the "Preview schema" footer for every kind not in an exclusion list (`:103-125`).
- Create sites: `CreateConnectorModal.tsx:86` hardcodes `kind: "rest_api"` and is reached from `ConnectorsPage` and
  from `ConnectorSelectField` (Add source REST form). `InlineConnectorSetup.tsx:86` also hardcodes it, but it is the
  proposal-review inline credential form, rendered by `PipelineProposalReview.tsx:82` and
  `CombinedProposalReview.tsx:156` from an `UnresolvedConnectorRef` draft; it is not in the Add source chain.
- `AddSourceModal` hosts: `App.tsx:240` and `SourcesPage.tsx:259` (redux `sources.addModalOpen`),
  `CreatePipelineModal.tsx:231` and `AddRootModal.tsx:129` (local state + an `onCreated` chain).
- Grant routes (`GoogleSheetsOAuthRoutes`): start `{authorizationUrl}` / `503 GOOGLE_SHEETS_UNAVAILABLE` / `403 SESSION_REQUIRED`;
  status `GET`; disconnect `DELETE` (`204`). The callback redirects to `HELIO_APP_URL` + `/?googleSheets=<status>`.
  That landing never reaches the SPA: `/` is the static landing page (`firebase.json`; dev/preview via
  `shellRouting.ts`), whose script `location.replace("/home")`s a signed-in user and drops the query; the SPA's own
  `/` route also `Navigate`s to `/home` without the search. `/home` is an SPA route (`AppRoutes.tsx:129`) behind the
  protected wrapper, and HEL-1709 made sign-in return to the exact URL with its query.
- `GOOGLE_SHEETS_REDIRECT_URI` is read in `Main` and absent from `cd-backend.yml`'s flags line (`:105`); it stays absent (driver ruling 2026-12-21, D9).
- HEL-527 (`origin/feature/bigquery-service-account-connector/hel-527`, `a9b8a1bff`, unmerged) adds a `bigquery` kind
  with its own form, footer exclusion and helio-mcp tool; edits the brand registry, fixture, fallback list,
  `brandIcons`, `AddSourceModal(.brands.test)`, `write.ts`, `connector-brand-response.schema.json` (adds
  `service_account`) and the main `connector-brands` spec (7 -> 8 brands).

Corrections to the driver brief (claims checked):
- "Mock Google with the existing override hooks": they are spec seams (`ApiRoutes.scala:207`: "Main passes only
  `GOOGLE_SHEETS_REDIRECT_URI`; a spec passes its own token client"). A running app cannot be pointed at a mock
  Google without a new production surface. See D7.
- "In prod the grant answers 503 until the owner's console steps are done": true only until the deploy that carries
  fold-in 4 (superseded 2026-12-21: nothing sets it, so start stays 503 in prod). Setting `GOOGLE_SHEETS_REDIRECT_URI` turns start on; see Risks.
- "Lands where they were" was not achievable with the shipped callback target; D12 changes it.
- The ticket's two Linear comments could not be read by the orchestrator (no comment-list tool); fold-ins 1 and 4 are
  taken from the driver brief's restatement.

## Goals / Non-Goals

**Goals:** the six fold-ins of `ticket.md`, brand-generic so HEL-527's merge is mechanical.

**Non-Goals:** backend read-path changes beyond brand plumbing and D12's redirect path; a Flyway migration; Google
Cloud, Secret Manager, prod, a release, a helio-mcp deploy; generic REST OAuth2 (HEL-595); a Sheets source EDIT form
(leftover (a), backend, listed); making `/api/sources/infer` normalize Sheets parameters.

## Decisions

**D1. `config.brand`, at the real sites.**
- `ConnectorAuthShape` gains `brand: Option[String] = None`; `write` emits it only when present; `read` takes it only
  as a string. This keeps it through the two re-encode sites (`ConnectorCompletionService`, `ImplicitConnectorConfig`).
- Create (`ConnectorEntityService.create`): a `config.brand` must name a registry brand whose kind equals the
  connector's kind, else `400`; if that brand declares an `oauthProvider` (D2), `config.authType` must be `oauth2` and
  `config.oauthProvider` must equal it, else `400`. A generic brand id is not stored (normalized away).
- PATCH (`update`): carries the existing stored `brand` into the replacement config exactly as it carries
  `existingImplicit` when the request omits it; a request that sends a different brand is validated as at create.
- Proof (round 3: the completion path never sees a branded connector, `skeptic-design-2.md` CR2, so it is not a
  proof site): `ConnectorAuthShapeSpec` reads verbatim pre-change config strings (HEL-822, HEL-1717, HEL-504 shapes)
  and asserts the PARSED shape equals the expected one with `brand = None`, and that re-encoding adds no `brand` key
  (it does add `defaultHeaders`/`implicit`, as today); a `brand` round-trip through `parse`/`encode` with two mutants
  (drop `brand` on write; drop it on read) shown red; route specs for create-400 (unknown, kind mismatch, provider
  mismatch), the response exposing `config.brand`, and PATCH-keeps-brand with a mutant removing the carry-over shown
  red.

**D2. Brand of a connector, one function, used everywhere.** Add optional `oauthProvider` to `ConnectorBrand` (case
class, wire, schema, fixture, frontend type). Frontend `brandOfConnector(connector, brands)`: `config.brand` if set
and known; else the brand whose `oauthProvider` equals `config.oauthProvider`; else the generic brand of the
connector's kind. The connector picker and the MCP tool both filter with it, so a HEL-504-era Sheets connector (no
stored brand) appears under Sheets and NOT under REST API.

**D3. Create sites take a `ConnectorBrand`.**
- Add source chain: `AddSourceModal` resolves the selected brand object once -> the brand's form -> `ConnectorSelectField
  brand=` (filters with D2) -> `CreateConnectorModal brand=`.
- `CreateConnectorModal brand=`: uses `brand.kind`; pre-fills `brand.defaultBaseUrl`, read-only when the brand declares
  an `oauthProvider`; limits `ConnectorCredentialField` to `brand.authTypes` (no credential field and an empty
  credential for `oauth2`); writes `config.brand` (non-generic) and `config.oauthProvider` (when declared).
- Callers with no brand pass the generic `rest_api` brand: `ConnectorsPage`, and `InlineConnectorSetup` via its two
  callers (`PipelineProposalReview`, `CombinedProposalReview`) through a `brandForDraft(draft, brands)` helper that
  returns the generic brand of the draft's kind (drafts carry no brand today). `InlineConnectorSetup` itself takes
  `brand` and uses `brand.kind`. Tests: `InlineConnectorSetup` creates with the passed brand's kind; both review
  callers pass the generic brand.
- No `brand.id === "google_sheets"` branch in any create site.

**D4. Per-brand form registration, generic.** `AddSourceModal` reads an optional `BRAND_FORMS[brandId]` entry
`{Form, ownsFooter: boolean}` before the by-kind chain. An `ownsFooter` entry suppresses the modal's "Preview schema"
footer (the predicate checks the entry, not an id) and renders its own create action. Sheets registers
`{GoogleSheetsSourceForm, ownsFooter: true}`. HEL-527's `bigquery` stays a kind branch; whichever lands second takes
the other's additive lines. Brand-kind test (fold-in 1): the "form follows the brand" test uses a non-generic brand
of kind `sql` (`acme_db`); it asserts that tile is checked and the SQL form shows. Mutant: the selected-brand lookup
replaced by `brands.find(b => b.kind === <kind of brandId>)` -> red; revert.

**D5. Sheets form and create.** `GoogleSheetsSourceForm` (under `sources/ui/forms/`): spreadsheet, tab, range
(`FormField`/`TextField`, DESIGN.md tokens), a pure `parseSpreadsheetId(input)` (id regex = the backend's
`^[A-Za-z0-9_-]+$`; URL `/spreadsheets/d/<id>`), the connector picker (D3; the picker's create path makes the Sheets
connector with no credential), the grant panel (D6), and its own Create button. Create calls the existing REST create
service (`createRestSource`) with `config.parameters` (`RestApiConfigBody.parameters` already exists). No preview step. Outcomes:
- success with `inferredSchema`: same success path as REST create (toast, list refresh, `onCreated(source.id)` — the
  prop takes a source id, `AddSourceModal.tsx:43` — close);
- `fetchError`: the source exists, so the form does NOT offer Create again. It shows "Created, but the sheet could not
  be read yet:" followed by the server's `fetchError` text as-is (HEL-504 already curates and token-redacts it), the
  same pattern as `EditSourceSettings.tsx:110`; it refreshes the source list, calls `onCreated(source.id)` and offers
  Close.
- Grant detection (round 3, `skeptic-design-2.md` CR3): the form never parses `fetchError` text. It trusts only
  `GET /api/google-sheets/oauth`: `connected: false` -> Connect shown, Create disabled. After a create with a
  `fetchError`, the form re-reads the status; `connected: false` adds the Connect action under the message. A REVOKED
  grant (grant row present, refresh refused by Google) still reads `connected: true`; its `fetchError` text (HEL-504's
  reauthorization message) is shown as-is, and the form always offers "Reconnect Google Sheets" (a start call) next to
  any Sheets `fetchError`, which covers revocation without recognising it. Connect and Reconnect from this state save
  the created source, not the form values (D6), so the return never offers Create for it again.

**D6. Grant panel, return and reopen.**
- `googleSheetsGrantService.ts` (`status`, `start`, `disconnect`) + `useGoogleSheetsGrant`. Statuses: not connected ->
  Connect; connected -> Disconnect + create enabled; start `503 GOOGLE_SHEETS_UNAVAILABLE` -> "Google Sheets is not
  available yet"; `403 SESSION_REQUIRED` and any other error -> one curated generic message; no raw server text.
- Start: on `{authorizationUrl}`, save one record under one sessionStorage key, then `window.location.assign(url)`. Two shapes:
  - before a create: `{returnPath: pathname + search, brandId, values, savedAt}`, `values` being the source name, the
    selected connector id, spreadsheet, tab and range;
  - from the created-but-unreadable state (D5): `{returnPath, createdSource: {id, name}, savedAt}`, with NO values.
- Return (round 4, after `skeptic-design-3.md`): nothing opens the modal by watching a flag flip.
  - `useOAuthReturn` (own file, one line in the authenticated shell; `App.tsx` is at 390 lines) reads `googleSheets`
    from the URL, removes it with `replace`, reads and deletes the saved record (ignored when older than 15 minutes).
    It consumes the landing ONCE per load through a ref guard (`OAuthCallbackPage`'s `calledRef` is the precedent), so
    StrictMode's second effect run does not take the "nothing saved" path. With `values` it dispatches
    `setAddSourceReopen({brandId, values, returnPath, notice, savedAt})` and navigates to `returnPath`. With
    `createdSource` it only navigates and shows the outcome notice naming that source ("Google Sheets connected. Refresh
    <name> to read it."): no form reopens, so Create is never offered again for a source that exists.
  - `addSourceReopen` is new `sources` state, separate from `addModalOpen`. Both redux hosts (`App.tsx` and
    `SourcesPage`, whose mutual exclusion on `/sources` stays) render the modal when `addModalOpen || <addSourceReopen's
    pathname is the current pathname>`, through one shared selector/helper. The open is DERIVED, so `SourcesPage`'s
    StrictMode cleanup, which sets `addModalOpen` false in the same effect flush, cannot close it.
  - `AddSourceModal` reads `addSourceReopen` from the store for its initial brand and values (state initializers); no
    host passes props for it. The saved values apply once, at the modal's mount: switching tiles and back shows an empty
    Sheets form, like any other tile switch today.
  - Clearing: `addSourceReopen` is cleared ONLY when the modal closes (a user close, or the close that follows a
    successful create) or when the user leaves `returnPath` after reaching it. A create that answers `fetchError` does
    NOT clear it: after a return it alone keeps the modal mounted, and D5's "Created, but..." state must stay visible.
    The 15-minute expiry applies only to a reopen that has not yet matched its route (a saved route that redirects
    elsewhere); it never closes an open form.
  - A failed callback status with a `createdSource` record shows that status's curated message, not the connected one.
  - Tests use `renderApp({ strictMode: true })` (`frontend/src/app/test/AppFixtures.tsx`; `App.strictMode.test.tsx` does
    NOT wrap in StrictMode) and START at the landing `/home?googleSheets=connected` with a saved record, not at a
    preloaded `/sources`: round trip to `/sources` and to another route, close clears, navigate-away clears, stale
    ignored, created-source record opens no form; and: land with saved values, create answers `fetchError` -> the modal
    stays open with the message, the server text and Reconnect and no Create, then Close clears the state.
  - Ownership (commit security review, 2026-12-20): the saved record is per user. The module registers a
    `registerSessionReset` hook that removes the key, listed in `STORAGE_KEYS_CLEARED_BY_HOOK` (never `..._KEPT`), and is
    loaded eagerly by the shell so the hook exists after the full page load back from Google. The record also stores
    the user id; `takeReturnRecord` deletes and ignores a record of another user or with no id (an expired session,
    where `clearAuth` never ran). The landing is consumed only once the signed-in user is known, so a valid record is not
    lost while auth loads. `addSourceReopen` in the store is reset on sign-out like the rest of the slice.
  A status -> message map covers every callback status
  (`connected`, `access_denied`, `invalid_state`, `exchange_failed`, `scope_not_granted`, `no_refresh_token`,
  `storage_unavailable`, `unavailable`, `signed_out`); unknown -> generic. No saved state -> stay on `/home`, show a
  short notice. A signed-out landing goes through login and back to `/home?googleSheets=...` (HEL-1709). The saved record is gone by then: rehydrate answers signed out, `clearAuth` runs the session resets and deletes it, so the user sees the curated message and re-enters the form.
- "Where they were" for nested hosts: from `CreatePipelineModal` / `AddRootModal`, the return restores the route and
  the Add source step (App-level host, Sheets tile, values) but NOT the parent pipeline/root modal or its `onCreated`
  chain; the reopened modal says so in one line ("Finish adding the source, then return to your pipeline"). Spec
  scenario states this. On `/sources` the reopened modal is `SourcesPage`'s own instance (same derived open).

**D6a. A create that ends after the form is gone.** `GoogleSheetsSourceForm` keeps a mounted ref (set on every mount, cleared on
unmount, so StrictMode ends true). A create that ends with the form gone (another tile, modal closed, or closed and reopened) is
said by toast only, refreshes the source list, and does not call `onClose` (it would close the user's new modal), `onCreated`
(the host would advance, and `AddSourceModal` would mark the other tile's name as a created source) or `setSelectedSourceId`
(the selection would change behind the user). Typing on the other tile stays. A fetchError is a `warning` toast with the server's text as is.

**D7. Live proof without a production hook.** Real backend, in the UI: no grant (`connected: false`, Create disabled),
`503` (lane backend without `GOOGLE_SHEETS_REDIRECT_URI`, the default), disconnect `204`. Real backend through the API
only (Playwright request context, since the UI disables Create without a grant): a Sheets connector + source create
with no grant answers the created source and a `fetchError`. Browser-level `page.route` stubs only for the Google
legs: start answering `{authorizationUrl}` = the app's own `/home?googleSheets=connected` (D12's real target), then status
`connected: true`; one stubbed create success and one stubbed create with a `fetchError` (the read-failure state).
The callback's redirect target itself is proven by the backend route spec (D12). No env-driven hook is added.

**D8. MCP tool.** Input `{name, spreadsheetId, tab, range}` (the ticket's names); `spreadsheetId` accepts an id or a
Sheets URL. `helio-mcp/src/tools/googleSheetsSource.ts`, one registration line in `write.ts`, API calls in
`helioApi/sources.ts` (or a sibling if that file would pass ~400 lines). Flow: list connectors -> reuse one whose
`config.authType` is `oauth2` and `config.oauthProvider` is `google_sheets` (a direct match, no brand-list fetch: it is
the same set D2 derives to the Sheets brand; oldest first if several) -> else create one named "Google Sheets"
(`oauth2`, `oauthProvider` `google_sheets`, `brand` `google_sheets`, pinned base URL, no credential) -> create the
source with `parameters` -> return the backend envelope `{source, inferredSchema?, fetchError?}` through `guarded()`,
the same shape `create_rest_data_source` returns. Grant note: when the envelope has a `fetchError`, the tool reads
`GET /api/google-sheets/oauth` (allowed for token callers; only start is session-only — the executor verifies with a
route spec or the route code) and, on `connected: false`, adds a note that the grant is made in the Helio web app; it
never parses the `fetchError` text. No-token guarantee, as it actually holds: the backend never puts a grant
token in any response (tokens live encrypted in `connector_credentials`; `RestTokenRedaction` scrubs upstream error
text); the tool adds no field and passes no credential. Test: a fake API whose responses plant a sentinel token
string in places a careless implementation could echo (connector list `credentialId`, an error message) asserts the
tool result never contains it or any `credential`/`token`/`accessToken`/`refreshToken` key; plus registration,
reuse-vs-create (second call reuses, no duplicate), URL -> id, description text, and the description-cap test.

**D9. Deploy wiring (superseded by driver ruling 2026-12-21: Google Sheets ships OFF).** `cd-backend.yml` is NOT changed
(`git diff origin/main -- .github/workflows/cd-backend.yml` is empty) and `GOOGLE_SHEETS_REDIRECT_URI` stays unset in
production; a separate ticket will put it back behind a config object. Unset, the tile and form show, Connect answers
"Google Sheets is not available yet" (the `503`) and Create stays disabled. REWRITE the helio-env-vars row: optional,
unset in production for now, what happens when unset, and the console steps that must be done before it is ever set.
Update helio-api-contract (connector `brand`, brand `oauthProvider`, callback target). PR body: owner console steps
(before the variable is ever set).

**D10. HEL-504 leftovers.** Probe each and record in `leftovers.md`: (a) config PATCH / inline roots / proposals not
rebuilt from parameters - backend, list (and say what `EditSourceSettings` shows for a Sheets source today);
(b) Edit modal masked placeholder - FIX for every credential-less auth type (`oauth2` and `none`); (c) bearer->oauth2
PATCH keeps a credential row - backend, list; (d) no `Main`-level shared-provider test - backend, list.

**D11. Logo.** Read Google's published brand terms for product icons before adding any asset; record URL, date and
the rule found in `LogoUsage.Checked` and `leftovers.md`. Official asset, unmodified, only if a third party may show it
in an "add a source" list; otherwise a generic lucide icon, said plainly. No redrawn or recoloured SVG.

**D12. Callback lands in the SPA.** `GoogleSheetsOAuthRoutes.redirectTo` targets `/home?googleSheets=<status>`
(was `/`). `google-sheets-oauth-grant` spec MODIFIED; the HEL-492 route specs that assert the `Location` updated
(red first); a frontend test mounts the real `AppRoutes` (as `connectMcpReturnTo.test.tsx` does) and proves
`/home?googleSheets=connected` keeps its query through the protected wrapper, signed in and signed out -> login -> back.

## Risks / Trade-offs

- **Turning the flow on (superseded 2026-12-21: not at this release).** Nothing sets the variable, so prod keeps the
  curated 503 "not available yet" state. Whoever sets it later must first do the owner console steps, or Connect sends
  users to a Google error page.
- **HEL-527 lands first (driver, 2026-12-20; PR #1537).** This lane therefore adapts: once it is on `origin/main`, merge
  main BEFORE writing overlapping code (if it has not landed when execution starts, begin with the parts it does not
  touch: groups 1, 4 and the grant service, and merge before groups 2, 3, 6). After the merge: the list is 8 generic
  brands followed by `google_sheets`; tile-count tests, the fixture and the `connector-brands` MODIFIED delta are
  re-based on the merged spec text (7 -> 8, `bigquery`, `service_account`); `bigquery` keeps its by-kind form branch
  and its own credential path (it stores no `Connector` row, so D3's create sites never see it). Its branch at
  `a9b8a1bff` predates HEL-504, so check that the merged main still has HEL-504's `oauth2` frontend type,
  `ConnectorRow` label, `EditConnectorModal` handling and the README Sheets example.
- **HEL-527 shared files:** `ConnectorBrandRegistry.all`, `brands.json`, `FALLBACK_CONNECTOR_BRANDS`,
  `brandIcons.tsx`, `AddSourceModal.tsx` (+ footer predicate), `AddSourceModal.brands.test.tsx` (tile counts),
  `connector-brand-response.schema.json`, main `openspec/specs/connector-brands/spec.md` (brand count and list), and
  helio-mcp `write.ts`, `sourcesSlice.ts`, `dataSourceServiceCreate.ts` and the connectors README.
- **Nested hosts** lose their parent modal across the redirect (D6 states it).
- **sessionStorage** is per-tab: a consent completed in another tab lands with nothing saved (handled).
- **File length.** `AddSourceModal.tsx` 313 lines, `sourcesSlice.ts` 300: growth past ~400 forces a split here.
