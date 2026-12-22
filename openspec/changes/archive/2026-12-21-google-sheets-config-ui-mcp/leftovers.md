# HEL-514 leftovers (pass A, 2026-12-20)

## Logo check (task 2.1) -- DONE 2026-12-20, by the orchestrator through a fetch agent (the executor has no web access)

Pages read 2026-12-20:
- https://partnermarketinghub.withgoogle.com/brands/google/branding-guidelines/how-to-show-googles-brand/ says: "To use a Google
  product icon in your work, create a Partner Marketing Hub account to find assets and request permission through our approval form."
- https://partnermarketinghub.withgoogle.com/brands/google/use-cases/product-co-branding/ says: "Use plain text. For example, you could
  say your product or service "works with," "is compatible with," or "integrates with" a Google product." and "Use product icons only
  when necessary."
- No page read gave a Sheets icon download, or clear-space or recolouring rules for product icons. The Drive developer page waives
  pre-approval for the Drive logo only.

Rule found: a third party needs permission through Google's approval form to use a product icon. Helio has none. Decision (D11): the
`google_sheets` brand ships the generic lucide `Sheet` icon with `LogoUsage.NoThirdPartyMark` (`FileSpreadsheet` is CSV's). No Google
asset is added, so task 2.4's asset is not shipped. The tile text names the product in plain text, as the co-branding page asks.

## HEL-504 leftovers (D10, task 7.3), probed against the tree at `a7ba9e3e5` + this branch

**(a) Config PATCH, inline roots and proposals are not rebuilt from `parameters` -- backend, NOT fixed here (listed for the PR).**
`GoogleSheetsSourceConfig.normalize` has exactly one caller, `SourceService.normalizeForConnector`, reached only from
`validateRestCreate` (`SourceService.scala:140`, `:265`). `SourceConfigEditService.plan` (the `PATCH` config path) edits the keys of
`RestEditable` (which include `endpoint`, `queryParams`, `rootSelector`, `parameters`, `rowShape`) and validates with
`SourceConfigValidation.rest`, with no normalize step. So editing `parameters` on a Sheets source stores the new values but leaves the
derived `endpoint`/query untouched, and editing `endpoint` is not refused by this path. The proposal path (`ProposalRestApiConfig` ->
`toRestApiConfigPayload`) and inline roots go through the same payload/validation, not through `normalize`.
What `EditSourceSettings` shows for a Sheets source today: the generic REST edit form (`EditSourceSettingsRest.tsx`: endpoint, method,
query parameters, headers, body, root selector, parameters, row shape, pagination), with nothing Sheets-specific. A Sheets EDIT form is
a non-goal of this change (design.md Non-Goals).

**(b) Edit connector modal masked placeholder -- FIXED here (task 5.4).** The masked `••••••••` placeholder is now shown only when a
credential can exist (`canRotate`: not `none`, not `oauth2`). Tests: `EditConnectorModal.oauth2.test.tsx` (red run
`evidence/red-54-edit-modal.txt`, green `evidence/green-5-and-54.txt`).

**(c) A bearer connector PATCHed to `oauth2` keeps its credential row -- backend, NOT fixed here.** `ConnectorEntityService.update`
refuses leaving `oauth2` (`leavesOAuth`) but allows entering it, and `connectorRepo.update(id, name, baseUrl, config, ...)` writes the
config only; `credential_id` and the encrypted row stay. Read from the code, not reproduced against a database.

**(d) No `Main`-level test of the one shared token provider -- backend, NOT fixed here.** `GoogleSheetsTokenWiring` is referenced by
`Main` and by `GoogleSheetsSourceFlowSpec`, which builds its own wiring; nothing boots `Main`.

## Owner console steps (for the PR body)

Driver ruling 2026-12-21: Google Sheets ships OFF in the next release. `GOOGLE_SHEETS_REDIRECT_URI` is NOT set by `cd-backend.yml` (this change
leaves that file as on main); a separate ticket will turn the flow on behind a config object. These are the steps to do BEFORE the variable is
ever set, in any environment. Not done by this lane (no Google Cloud, Secret Manager or prod access).

1. On the Google OAuth client already used for sign-in (`GOOGLE_CLIENT_ID`), add the authorized redirect URI
   `https://api.helioapp.dev/api/google-sheets/oauth/callback`.
2. On the OAuth consent screen, add the scope `https://www.googleapis.com/auth/spreadsheets.readonly` (a sensitive scope), and complete
   Google's verification for it.
3. Make sure the Google Sheets API is enabled in the same Google Cloud project.
4. Confirm the backend service already has the Google client id and secret and `HELIO_APP_URL` (the flow is off without any of them).
5. Only then set `GOOGLE_SHEETS_REDIRECT_URI` (for now nothing sets it). **Setting it turns Connect on**: before steps 1-2 are done, Connect
   sends users to a Google error page instead of the "not available yet" state. While it is unset the tile and form show, Connect says
   "Google Sheets is not available yet" and Create stays disabled.

## Notes from pass A

- Group 1 needed only a way to inject a brand with an `oauthProvider`: `ConnectorEntityService` takes `brands` (default
  `ConnectorBrandRegistry.all`), so no registry entry, fixture, tile or logo was added in pass A.
- The D12 frontend test (`googleSheetsReturnLanding.test.tsx`) was green on arrival: `/home` already keeps its query. It is a guard, not a
  red; the red for D12 is the backend `Location` specs (`evidence/red-4.txt`).
- There is no connector JSON Schema under `schemas/` (the connector `config` is an open object), so 1.2's "`schemas/` connector schema"
  has nothing to change; the brand-response schema is pass B.
