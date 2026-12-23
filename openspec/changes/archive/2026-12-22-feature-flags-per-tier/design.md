## Context

Google Sheets (HEL-492/504/514, merged as 44cef5165) is on or off only as a side effect of server settings:
`GoogleSheetsWiring` builds a `GoogleSheetsOAuthConfig` only when `GOOGLE_SHEETS_REDIRECT_URI`, `HELIO_APP_URL` and the
Google client id/secret are all set, and `GoogleSheetsGrantService.available` / `GoogleSheetsOAuthRoutes` answer
`503 GOOGLE_SHEETS_UNAVAILABLE` otherwise. The Add source picker still shows a Sheets tile (the brand is in
`ConnectorBrandRegistry.all` and in the frontend's `FALLBACK_CONNECTOR_BRANDS`), whose Connect says "not available yet".

Facts checked against the tree (premise validation, `.concertino/runs/HEL-2216/evidence/premise-validation.md`):

- `UserTier` (Free, Beta, Owner) is `domain/model/model.scala:75`. `UserResponse.tier` rides every user payload, built
  in one place: `services/auth/UserResponseAssembler.apply` (HEL-1574).
- `AuthenticatedUser` carries only `id`, `source`, `tokenId`: no tier. A route that needs the tier loads the user.
- The picker's tiles come from `GET /api/connector-brands` (HEL-2181), not `GET /api/connector-types`. Sheets is a
  *brand* on the `rest_api` kind, not a connector type, so `connector-types` (which helio-mcp's `list_connector_types`
  reads) never lists Sheets. The driver brief and the ticket said "the connector-types list feeds both the tiles and
  MCP"; that is stale since HEL-2181. The one list to filter is the brand list; MCP reaches Sheets only through its
  dedicated `create_google_sheets_data_source` tool, which calls connector create, source create and grant status.
- Every Sheets read (source create, preview, refresh, scheduled run, a grantee's refresh) resolves its token in
  `RestConnectorResolver.oauthToken`, which calls `ConnectorTokenSource.accessTokenFor(connector.ownerId, ...)`: the
  connector OWNER's id, never the caller's.
- `GOOGLE_SHEETS_REDIRECT_URI` was never on main in `cd-backend.yml` or `infra/deploy-backend.sh`
  (`git log -S` is empty): HEL-514 added and dropped it inside its own PR. So this change *adds* it; the ticket's
  "restore" means the same edit.
- The e2e backend (`scripts/e2e-backend.sh:70`) blanks `HELIO_APP_URL` on purpose (HEL-1715: no e2e backend may build
  an emailed link). CI's e2e job sets `GOOGLE_CLIENT_ID`/`GOOGLE_CLIENT_SECRET` to `placeholder`.

## Goals / Non-Goals

**Goals:** one backend config object of flags per tier; the backend decides and refuses; the frontend only checks a
boolean; Sheets is the first flag, off for everyone, tile hidden; a plain how-to.

**Non-Goals (ticket):** percentage rollouts, per-user flags, an admin screen, an outside flag service, new tiers,
moving existing settings into flags. Also not here: removing the `503 GOOGLE_SHEETS_UNAVAILABLE` path (kept, see D6).

## Decisions

### D1. The config object

New package `com.helio.domain.features`:

```scala
final case class FeatureFlag(name: String, description: String, onFor: Set[UserTier])

object FeatureFlags {
  val GoogleSheets = FeatureFlag("googleSheets", "Google Sheets sources: the Add source tile, the grant and every Sheets read.",
    onFor = Set())  // e.g. Set(UserTier.Owner) to turn it on for the owner only
  val all: Vector[FeatureFlag] = Vector(GoogleSheets)
}
```

Turning Sheets on for owners is the one-line edit `onFor = Set(UserTier.Owner)`. Names are camelCase because they are
JSON keys on the wire. Adding a flag is: one `val` line, one entry in `all`, and the check at each refusal point and
component (D3, D7). A spec asserts names are unique and non-empty.

### D2. Resolution: missing setup, environment override

A `FeatureFlagResolver` is built once at startup from `FeatureFlags.all`, the override and a readiness map, and is the
only thing any route, service or response asks:

- `isOn(flag, tier): Boolean` and `forTier(tier): Map[String, Boolean]` (every declared flag, always present).
- **Override (`HELIO_FEATURE_FLAGS`).** Yes, an environment variable can override the config object, in both directions,
  so production can turn a feature off (or on) by changing one Cloud Run variable, without a release. Format
  `name=tier,tier;name=none` (`none` = off for all). Flags not named keep the object's value. Unknown names or tiers:
  ignored, one startup `WARN` each, boot continues (a typo must not take production down). Each applied override is
  logged once at `INFO` with the resulting tiers. Production sets none, so the config object stays the truth.
  Documented in `.claude/skills/helio-env-vars/SKILL.md`.
- **Missing setup.** A flag may declare a readiness check, given at wiring time (`Map[FeatureFlag, Readiness]`, where
  `Readiness` is `Ready` or `Missing(settingNames)`). If a flag is on for any tier (after the override) and not ready,
  it resolves off for every tier and one `WARN` names the flag and the missing setting *names* (never values).
- **Sheets' setup** for readiness is `GOOGLE_SHEETS_REDIRECT_URI` and the Google client id/secret.
- **Deliberate deviation: `HELIO_APP_URL` (D2a).** The ticket says a flag that is on while its setup is missing behaves
  as off and logs a warning. `GoogleSheetsWiring` also needs `HELIO_APP_URL`, but it is NOT part of Sheets' readiness:
  HEL-1715 forbids `HELIO_APP_URL` on every e2e backend (`scripts/e2e-backend.sh:70`, so no e2e backend can build an
  emailed link), and the hel514 e2e specs need Sheets on (D9). Production always sets it (`cd-backend.yml:105`). So with
  Sheets on and `HELIO_APP_URL` missing, the flag resolves on, the tile shows, and Connect gets the existing curated
  `503 GOOGLE_SHEETS_UNAVAILABLE` ("not available yet"). The "logs a warning" half still holds: one startup `WARN`
  names `googleSheets` and `HELIO_APP_URL` when Sheets resolves on for any tier while `HELIO_APP_URL` is missing. A
  wiring test covers the warning. `docs/feature-flags.md` says this in plain words.

The resolver lives in `domain/features` (pure, no IO) and is unit-tested without a server. `Main` builds it from
`sys.env` (in a small `FeatureFlagWiring`, keeping `Main.scala` under ~400 lines) and passes the **same instance** to
`ApiRoutes`, to `GoogleSheetsTokenWiring.build` (D3) and, through `ApiRoutes`, to every `UserResponseAssembler`.
`ApiRoutes` takes it as a constructor parameter whose default is the config object with every flag ready (so Sheets is
off by default in specs, matching production).

**Existing specs (D2b).** With Sheets off by default, the existing HEL-514/HEL-2181 route specs that exercise Sheets
(`GoogleSheetsOAuth{Start,Callback,Identity}Spec`, `GoogleSheetsGrantConcurrencySpec`, `GoogleSheetsRedirectUriSpec`,
`GoogleSheetsRlsSpec`, `GoogleSheetsConnectorRoutesSpec`, `GoogleSheetsSourceFlowSpec`, `ConnectorBrandRoutesSpec`,
`GoogleSheetsDriverReadSpec`, and any other the executor finds failing for this reason) are moved to an explicit
Sheets-on resolver passed in their set-up (one shared test helper, e.g. `FeatureFlagTestSupport.sheetsOn`). This is
fixture set-up, not a weakened assertion: no expected value in those specs changes. The executor lists every spec so
moved in the PR.

**No default for the assembler.** `UserResponseAssembler` takes the resolver as a required parameter at all four
construction sites (`ApiRoutesCoreWiring`, `BetaAccessRoutes`, `AuthService`, `MfaService`), with no default value, so
login, register, Google sign-in, MFA verify and beta redeem cannot answer different `features` than `/me`. Because
`AuthService`, `MfaService` and `BetaAccessRoutes` default their own optional inputs (`AuthService.scala:37-68`,
`BetaAccessRoutes.scala:26-32`), the resolver they forward may get a default there; so the guard is a test, not only the
signature: a **payload-consistency route spec** runs `ApiRoutes` with a non-default resolver (Sheets on for owner only)
and asserts that register, login, MFA verify (if reachable in the spec harness) and beta redeem each answer the same
`features` as `/me` for the same user. Its mutation (a default resolver at one of those sites) is in D10.

**Proof that `Main` passes the real resolver.** `ApiRoutes` keeps a default (50 construction sites, almost all specs),
so a `Main` that forgot to pass its instance would silently ignore `HELIO_FEATURE_FLAGS` and the readiness check. The
proof is end to end: the e2e backend is the real `Main` with `HELIO_FEATURE_FLAGS=googleSheets=owner` (D9), and the
hel2216 e2e's owner-sees-tile step can only pass if `Main` passed the override-bearing resolver to `ApiRoutes`, the
assemblers and the brand route.

### D3. Whose tier decides

- A request about the caller's own work (grant start/status, connector create/update, source create, `/me`, the brand
  list): the **caller's** tier, loaded by user id (one `UserRepository` lookup; `AuthenticatedUser` has no tier).
- Any **read of a Sheets connector** (source create's first read, preview, manual refresh, scheduled run, pipeline run,
  a grantee refreshing a shared source): the **connector owner's** tier. `RestConnectorResolver.oauthToken` already
  calls `ConnectorTokenSource.accessTokenFor(connector.ownerId, ...)`, so one gate there covers every read path,
  including those with no signed-in viewer, and matches whose Google grant would be used. A tier lookup failure fails
  the read closed with the existing curated "unavailable" message.
- **Where the gate is built (cannot be skipped).** The gate is built INSIDE `GoogleSheetsTokenWiring.build`, the one
  factory `Main` (`Main.scala:226-239`) and the specs already use. `build` gains two required parameters, the resolver
  and an owner-tier lookup (`UserId => Future[Option[UserTier]]`), and its `tokenSource` is only ever the gated one;
  no public constructor path yields an ungated `GoogleSheetsConnectorTokenSource` to production code. `Main` passes the
  same resolver instance it gives `ApiRoutes`. The route-spec refresh, scheduled-run and grantee cases build their driver
  through `GoogleSheetsTokenWiring.build`, so the mutation "drop the gate in `build`" fails them; a spec that wires its
  own fake token source directly is not counted as gate coverage.

### D4. What is refused while Sheets is off (403 FEATURE_OFF)

Body `{message, code: "FEATURE_OFF"}` (the existing `AuthErrorResponse` shape), message "Google Sheets is not available
for your account". Refused, for the caller's tier:

1. `POST /api/google-sheets/oauth/start` and `GET /api/google-sheets/oauth` (status).
2. `GET /api/google-sheets/oauth/callback`: a browser redirect, so not a JSON 403. With an app origin set it redirects
   to `/home?googleSheets=unavailable` (an existing status code) for a signed-in user with the flag off, before touching
   any state; signed-out keeps `signed_out`. With no app origin it cannot redirect and answers the existing
   `503 GOOGLE_SHEETS_UNAVAILABLE`, as today, whatever the flag.
3. Connector create and update whose merged config has `oauthProvider: "google_sheets"` or `brand: "google_sheets"`:
   checked where HEL-514's `ConnectorBrandRules` is applied in `ConnectorEntityService`, before anything is stored.
4. Source create on a connector whose config has that provider: `403` before the source row is written (today a
   create with no grant stores the source and its read failure; with the flag off nothing is stored).

**Always allowed:** `DELETE /api/google-sheets/oauth` (a user can always remove a Google grant), deleting a Sheets
connector or source, listing and reading existing sources and their stored rows. While the flag is off the grant panel
is hidden and status is refused, so disconnect is reachable only through the API; acceptable, because no production
user can hold a grant (the redirect URI was never set in production).

**How the refusal leaves the services:** as `ServiceError.AuthRefused(AuthRefusal(kind, "FEATURE_OFF", message))` with
a new refusal kind (e.g. `FeatureOff`) whose status is `403`, rendered by the existing `AuthRefused` mapping as
`{message, code}`; not by reusing `Unverified` and not as an ad-hoc route branch.

**Contract.** `schemas/auth/auth-error-response.schema.json` has a closed `code` enum (`additionalProperties: false`)
that `AuthErrorSeamSpec` and its siblings check coded refusals against. `FEATURE_OFF` is added to that enum and to the
schema description, and the seam fixture `sheets-feature-off.json` is validated against the schema in the same spec
family.

**Order on start.** The flag check runs first: a caller with the flag off gets `403 FEATURE_OFF` whether it is a
session or a personal access token (`SESSION_REQUIRED` only applies once the feature is on).

**Editing an existing Sheets source while off.** An edit that only changes stored metadata (name, folder) is allowed;
any edit that triggers a read (or changes the connector to a Sheets one) fails through the gate (D3) or is refused by
D4.3/D4.4. Rows are kept either way.

**Why 403, not 404:** the route exists and the user is told plainly; MCP agents and the UI can branch on the code.

### D5. Existing Sheets sources while off: refused reads, data kept

Rows already stored are never touched. A refresh or scheduled run fails through the gated token source with
"Google Sheets is turned off for this account. The source and its data are kept." — the same failure channel every
Sheets read error already uses (HEL-504 D5), so the source shows the message and keeps its last good rows. No Google
request is made. Pipelines and panels reading stored rows keep working.

### D6. The 503 path stays

`GoogleSheetsGrantService.available` and `503 GOOGLE_SHEETS_UNAVAILABLE` stay for "flag on, `HELIO_APP_URL` missing"
(D2a). The flag check runs first on the JSON routes, so with the flag off start and status always answer
`403 FEATURE_OFF`. The callback is the exception described in D4.2 (redirect `unavailable`, or `503` with no app
origin).

### D7. The frontend only checks

- `UserResponse.features: Map[String, Boolean]` (a non-optional map, so spray-json always writes it), filled by
  `UserResponseAssembler` from `resolver.forTier(user.tier)`; schema `schemas/auth/user-features.schema.json`
  (object of booleans), a standalone schema like `user-email-verification.schema.json`. `features` is a `Map`, so
  `check-schema-drift` would look for a `UserFeatures` case class, so the title is listed in that check's `SKIP` set
  (`scripts/check-schema-drift/case-classes.mjs`); the wire-parity guard is the seam test (D10).
- Frontend `User.features?: Record<string, boolean>` and one hook `useFeature(name): boolean` returning
  `currentUser?.features?.[name] === true`. Missing user, object or key = off. The frontend holds flag *names* it
  checks, nothing else: no tiers, no defaults.
- Gated components: the Sheets form/brand-form entry, `GoogleSheetsGrantPanel`, and the grant-return handling in
  `App.tsx` / `useOAuthReturn` (a stale `?googleSheets=` with the flag off is ignored and cleared).
- **Tile.** The brand list is filtered server-side (D8), so the tile comes and goes with the list. The Sheets entry is
  removed from `FALLBACK_CONNECTOR_BRANDS` (what renders before the fetch), so the tile never flashes for a user with
  the flag off. When the flag is on, the tile appears once the list loads.
- **Existing Sheets connectors while off (D7a).** `brandOfConnector` (`brandOfConnector.ts:29-45`) falls back to the
  kind's generic brand when a connector's brand/`oauthProvider` is not in the list, so a stored Sheets connector would be
  offered under REST API in `ConnectorSelectField` (`:93-98`), and picking it is refused server-side (D4.4). Decision:
  an `oauth2` connector (or one with a stored non-generic `brand`) whose brand/provider is not in the visible brand list
  resolves to **no brand** and is offered under no tile. It still appears on the Connectors page (data kept) and can be
  deleted. The `ConnectorSelectField.tsx:93-94` invariant comment is updated to match. Jest case: with the brand list
  lacking `google_sheets`, a stored Sheets connector is not offered under REST API.
- The brand list and `features` refresh only when the user payload or brand list is refetched (a beta redeem returns
  a fresh user; the brand list may stay stale until its next fetch). Accepted: no tier change mid-session matters for
  Sheets while it is off for everyone.

### D8. One filter point for the list

`ConnectorBrand` gains `feature: Option[FeatureFlag]` (Sheets: `Some(FeatureFlags.GoogleSheets)`), and one function
`ConnectorBrandRegistry.visible(isOn: FeatureFlag => Boolean)` is what `GET /api/connector-brands` serves. Nothing else
filters. `connector-types` is unchanged (it never contained Sheets). The shared fixture
`shared-test-fixtures/connector-brands/brands.json` stays "every brand" (the all-on case); a new fixture pins the
all-off list, and the frontend fallback test compares against the all-off fixture.

### D9. e2e: Sheets on for owners only, one backend

- `scripts/e2e-backend.sh` sets `HELIO_FEATURE_FLAGS=googleSheets=owner` and a placeholder
  `GOOGLE_SHEETS_REDIRECT_URI` (the backend's own `http://localhost:<port>/api/google-sheets/oauth/callback`) on the
  backend launch that every start path uses (`start`, which CI's e2e legs reach through `.github/actions/e2e-setup`,
  and `lane-start`), next to the existing `HELIO_APP_URL=`. The executor confirms both paths reach line 70 (or its
  successor) and that `e2e-slow.yml` uses the same path.
- The `hel514-*` and any `hel2181-*` spec that needs the Sheets tile set their user to owner with the existing
  `setUserTierForTest(userId, "owner")` (`e2e/support/historySeed.ts:66`) in set-up, then reload (or set the tier
  before signing in) so `/me` and the brand list are refetched with the new tier. That is test set-up, not a weakened
  assertion; no expectation changes. With `HELIO_APP_URL` still blank, Connect still gets the real `503` and shows "not
  available yet".
- **Off case in a real browser (required).** A new short spec (`e2e/hel2216-feature-flag-sheets-tile.spec.ts`): a
  free user opens Add source and sees no Google Sheets tile, both immediately (fallback) and after the brand list loads;
  the same flow after `setUserTierForTest(..., "owner")` and a reload shows the tile. That is "on for one group only"
  end to end. Per-test users; keep it fast.
- **Lanes.** `start-servers.sh` is rendered (not editable), passes the ambient environment and reuses an already-healthy
  backend, so a lane backend started by it has Sheets off and the hel514 specs fail there, which is a finding, not a
  flake. The procedure for running Sheets e2e in a lane is: `stop-servers.sh`, then
  `DEV_PORT=<dev> BACKEND_PORT=<backend> scripts/e2e-backend.sh lane-start` (with the lane `DATABASE_URL`/`DB_USER`, as
  the driver's C1 exception already prescribes), which applies the override itself. It is written in the header of each
  hel514 spec and of the new spec, and in `docs/feature-flags.md`.

### D10. Tests (red first, committed before implementation)

- **Resolver unit spec**: on/off/one-tier, override (on, off, `none`, malformed → warning, boot continues),
  missing setup → off + exactly one warning, names unique.
- **Route specs** (real `ApiRoutes`, lane DB): Sheets off / on for all / on for owner only, each with a free and an
  owner user: `/me` `features`, brand list, grant start/status/callback, disconnect still 204, connector create,
  source create, and a refresh of an existing Sheets source refused with data kept (token source never called).
  A grantee-refresh case for D3.
- **Seam test.** Fixtures in `shared-test-fixtures/feature-flags/`, one per case (Sheets off; on for all; on for owner
  only, with a free and an owner user):
  - `me-<case>-<tier>.json` holds the real `/me` body with the per-run fields normalised to fixed placeholders (`id`,
    `email`, `createdAt`, and any other per-run field the executor finds), so the `features` object and the body's
    shape are real. The backend route spec builds the real `/me` response, applies the same normalisation, and asserts
    it equals the fixture byte for byte.
  - `brands-<case>-<tier>.json`: the real `/connector-brands` body, byte-equal (it is static per case).
  - `sheets-feature-off.json`: the real `403 FEATURE_OFF` body.
  The frontend jest test loads each `/me` fixture through the **real read path**: a mock at the axios layer (the
  `httpClient` is axios, so not a `fetch` mock) answering the fixture -> `httpClient` -> `authService` -> the auth thunk/slice -> `useFeature("googleSheets")`, and the brand
  fixture through the real brand fetch into the Add source picker; it never writes a user object into the store
  directly. It asserts on/off/owner-only. A drift on either side fails one of the two.
- **Missing key.** A dedicated `useFeature` unit test: a user with no `features`, with `features: {}`, and no user at
  all each answer off. This, not the seam fixtures (which always carry every key), catches "missing defaults to on".
- **helio-mcp.** MCP decides nothing: it forwards the backend's answer. Its coverage is the off case (the Sheets tool
  against `sheets-feature-off.json` returns a tool error carrying the message and makes no further calls) plus the
  existing success-path tests for on; "on for one group" is the backend's decision, covered by the route specs.
- **Mutation checks** named in the PR, each with the test that fails: flip `onFor` to all tiers (resolver + route
  specs); remove the brand filter (brand route spec + seam); drop the gate inside `GoogleSheetsTokenWiring.build`
  (refresh/scheduled/grantee route specs); make `useFeature` default a missing key to `true` (missing-key unit test);
  drop the `HELIO_APP_URL` warning (wiring test); drop the fallback-list change (the hel2216 e2e "before load" step and
  the fallback jest test); give `AuthService`/`BetaAccessRoutes`/`MfaService` a default resolver at one production
  site (payload-consistency route spec); drop `FEATURE_OFF` from the error schema enum (schema validation of the
  fixture).
- **All flags listed.** A spec asserts every `FeatureFlag` declared on `FeatureFlags` is in `FeatureFlags.all` (by
  reflection or an equivalent check), so a flag cannot be declared and silently missing from `/me`.

### D11. Deploy workflow (production-visible)

`.github/workflows/cd-backend.yml` `--update-env-vars` gains
`GOOGLE_SHEETS_REDIRECT_URI=https://api.helioapp.dev/api/google-sheets/oauth/callback` (the value in
`helio-env-vars`). The next release sets it in production. With the flag off (config object, no override), start and
status answer `403`, the callback redirects `unavailable`, `/me` says `googleSheets: false`, and the brand list has no
Sheets brand, so Sheets is unreachable. The PR body lists this plainly. Turning Sheets on later = the owner's Google
console steps (HEL-514 `leftovers.md`) + the one-line flag edit (or the override).

`infra/deploy-backend.sh:128` (the manual deploy) uses `--set-env-vars`, which REPLACES every variable of the revision.
It also gets `GOOGLE_SHEETS_REDIRECT_URI` (same value), so both deploy paths agree. It does NOT get
`HELIO_FEATURE_FLAGS`: production's flags come from the config object.

**Override and deploys** (in the how-to): set it with
`gcloud run services update helio-backend --region=us-west1 --update-env-vars=HELIO_FEATURE_FLAGS=googleSheets=none`
(creates a new revision, no release); a CD release (`cd-backend.yml`, `--update-env-vars`) keeps it; a
`deploy-backend.sh` run (`--set-env-vars`) silently wipes it, and the flags revert to the config object's values.

### D12. Docs

- `docs/feature-flags.md`: plain words, no code reading needed: what a flag is, where the object is, how to turn one
  on or off for a group (one line), how to turn one off in production without a release (the variable, the exact
  command, that CD keeps it and `deploy-backend.sh` wipes it, D11), what "setup missing" does and the `HELIO_APP_URL`
  exception for Sheets (D2a: tile shows, Connect says "not available yet"), how to run the Sheets e2e specs in a lane
  (D9), how to add a flag (which lines), and to delete a flag once its feature is fully live. Linked from
  `CONTRIBUTING.md`.
- `helio-api-contract`: `features` on the user, `FEATURE_OFF`, the Sheets refusals, the brand filter.
- `helio-env-vars`: `HELIO_FEATURE_FLAGS`; update `GOOGLE_SHEETS_REDIRECT_URI` (now set by CD; the flag decides).
- helio-mcp Sheets tool description, its `NO_GRANT_NOTE` (which says "if Connect answers 'Google Sheets is not
  available yet'") and `helio-mcp/docs/google-sheets-tool.md`: off unless the flag is on; the `FEATURE_OFF` refusal.

## Design gate round 1 (skeptic-design-1.md) -> where each change request is answered

1. Gate built inside `GoogleSheetsTokenWiring.build`, same resolver instance: D3 "Where the gate is built", D2.
2. Existing specs on an explicit Sheets-on resolver; assembler resolver has no default: D2b, D2 "No default".
3. Seam fixtures normalised `/me`, real fetch path, missing-key test: D10.
4. Stored Sheets connector resolves to no brand: D7a, spec scenario, task 3.4.
5. e2e `googleSheets=owner`, owner users via `setUserTierForTest`, required off spec, lane procedure: D9.
6. `HELIO_APP_URL` deviation recorded, warned, tested, documented: D2a, D12.
7. `deploy-backend.sh` gets the redirect URI, not the override; override/deploy interactions in the how-to: D11, D12.
8. Callback excluded from D6; no-origin callback answers `503`: D4.2, D6.
Non-blocking notes taken: standalone schema (D7), `AuthRefused` (D4), API-only disconnect (D4), `NO_GRANT_NOTE`
(D12), MCP coverage mapping (D10), stale brand list (D7), all-flags-listed spec (D10).

## Design gate round 2 (skeptic-design-2.md) -> where each change request is answered

- CR-A (defaults around the assembler): payload-consistency route spec + mutation, D2 "No default for the assembler";
  `Main` proof via the hel2216 e2e owner step.
- CR-B (`FEATURE_OFF` contract): enum + description + fixture validation, D4 "Contract", task 6.1.
- Notes: `AuthRefusal` with a new 403 kind (D4), axios-layer mock (D10), reload after `setUserTierForTest` (D9),
  `FEATURE_OFF` before `SESSION_REQUIRED` (D4), editing an existing Sheets source (D4).

## Risks / Trade-offs

- **Env override can turn a feature on in production.** Accepted: it needs a Cloud Run change by someone with deploy
  access, and every applied override is logged at startup. Readiness still applies.
- **Tier lookup per Sheets request/read** adds one indexed user read; Sheets traffic is small. `/me` already loads
  the user.
- **File length.** `Main.scala` is 373 lines: resolver wiring that would push it past ~400 goes in a small
  `FeatureFlagWiring` object instead. Watch `UserResponseAssembler`, `ConnectorEntityService` (235),
  `GoogleSheetsOAuthRoutes`, and every new test file.
- **Shared Playwright browser and lane DB**: per the driver constraints; no migration.
