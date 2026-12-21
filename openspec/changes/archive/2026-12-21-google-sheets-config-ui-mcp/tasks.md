## Standing Constraints

(none yet)

## 0. Lane setup

- [x] 0.1 Create the lane DB `helio_hel514`; `cd frontend && nice -n 19 npm ci`; `npm ci` in `helio-mcp` if its node_modules is absent or stale
- [x] 0.2 Read `CONTRIBUTING.md`, `MISTAKES.md`, `DESIGN.md`, `backend/src/main/scala/com/helio/domain/connectors/README.md`, the archived HEL-2181 / HEL-492 / HEL-504 change dirs, and `skeptic-design-1.md` to `-5.md` (the reasons behind D6 are in -3 and -4; -5 lists executor details)

- [x] 0.3 Merge `origin/main` once HEL-527 (PR #1537) is on it, before groups 2, 3 and 6; re-base the `connector-brands` MODIFIED delta, fixture and tile counts on the merged text; confirm HEL-504's `oauth2` frontend handling survived that merge

## 1. Stored brand (D1)

- [x] 1.1 Red: `ConnectorAuthShapeSpec` parsed-shape read-back of verbatim pre-change config strings (no `brand`, no `brand` key added on re-encode) and a `brand` round-trip; route specs: create 400 (unknown brand, kind mismatch, provider mismatch), PATCH keeps brand, response exposes `config.brand`. Commit the red run as .txt
- [x] 1.2 Implement: `ConnectorAuthShape.brand`; create validation in `ConnectorEntityService.create`; PATCH carries the existing brand like `existingImplicit`; protocol + `schemas/` connector schema (pass A: `config` is an open object on the wire and there is no connector schema under `schemas/`, so nothing to change; validation lives in `ConnectorBrandRules`)
- [x] 1.3 Mutants, each shown red then reverted: drop `brand` on write; drop it on read; remove the PATCH carry-over

## 2. Brand entry, oauthProvider, logo (D2, D11)

- [x] 2.1 Check Google's published brand rules for the Sheets icon; record URL, date, rule in `leftovers.md` ("Logo check")
- [x] 2.2 Red: registry invariant/order test, route byte-equality with the fixture, fallback-list test expecting `google_sheets` and `oauthProvider`
- [x] 2.3 Add optional `oauthProvider` to `ConnectorBrand` + `connector-brand-response.schema.json` + fixture + frontend type; add the `google_sheets` brand (logo + `LogoUsage.Checked`, or generic icon, per 2.1)
- [x] 2.4 (not applicable: no logo ships, the generic `sheet` icon is used; see leftovers.md) Logo asset only if allowed (`frontend/src/assets/connector-logos/` + one `brandIcons.tsx` line); tile legible in both themes

## 3. Brand-aware create sites (D2, D3, D4)

- [x] 3.1 Red: brand-kind test moved to a non-generic `sql`-kind brand; look-up-by-kind mutant shown red, reverted
- [x] 3.2 Red: `brandOfConnector` unit tests (stored, provider-derived, generic); `ConnectorSelectField` filters by derived brand (old brandless Sheets connector under Sheets, not REST); `CreateConnectorModal` with a brand (kind, pinned base URL read-only, auth types limited, no credential for `oauth2`, `config.brand` + `oauthProvider`); `InlineConnectorSetup` with a brand; both proposal-review callers pass the generic brand (`brandForDraft`)
- [x] 3.3 Implement; `ConnectorsPage` passes the generic `rest_api` brand; no brand-id branch in any create site
- [x] 3.4 `AddSourceModal`: resolve the selected brand once; `BRAND_FORMS` `{Form, ownsFooter}` before the by-kind chain; footer predicate reads `ownsFooter`; stay under ~400 lines (split if needed)

## 4. Callback target (D12)

- [x] 4.1 Red: HEL-492 route specs asserting `Location` `<origin>/home?googleSheets=<status>`; frontend test on the real `AppRoutes` proving `/home?googleSheets=connected` keeps its query signed in and through login when signed out
- [x] 4.2 Change `GoogleSheetsOAuthRoutes.redirectTo` to `/home`; update helio-api-contract

## 5. Sheets form, grant UI, return (D5, D6)

- [x] 5.1 Red: `parseSpreadsheetId`; form (fields, `parameters` body, no preview button, read-failure-after-create state showing the server text with Reconnect and no second Create, grant state from the status route only, revoked case, no-grant Connect, 503 curated, other start errors curated, disconnect)
- [x] 5.2 (service, hook, `GoogleSheetsGrantPanel`, `parseSpreadsheetId` and `GoogleSheetsSourceForm`, all in `features/sources/googleSheets/`; the form is NOT yet registered in `AddSourceModal`: pass B2) `googleSheetsGrantService` + `useGoogleSheetsGrant`; `GoogleSheetsSourceForm` with its own Create through `createRestSource`, `onCreated(source.id)`
- [x] 5.3 (done in B1: the two saved-record shapes, the 15-minute expiry, the status message map and their unit tests, in `googleSheetsReturnState.ts`; the form saves the right shape per state; left for B2: `useOAuthReturn`, `addSourceReopen` state, the derived open in both hosts, the StrictMode tests) Red then implement the return (design D6 round 4): the two saved-record shapes; `useOAuthReturn` with a once-per-load ref guard, one line in the shell; `addSourceReopen` state and the DERIVED open in both redux hosts; `AddSourceModal` reads it from the store at mount; it is cleared only on modal close (user close, or the close after a successful create) or on leaving the route, never by a create that answers `fetchError`; the 15-minute expiry applies only to a reopen that never matched its route; status message map for every callback status; tests with `renderApp({ strictMode: true })` starting at `/home?googleSheets=connected`: round trip to `/sources` and another route, created-source return opens no form (connected and failed statuses), create answering `fetchError` after a return keeps the modal open with Reconnect and no Create, close clears, navigate-away clears, nothing-saved, stale (>15 min), nested host
- [x] 5.3b (done in B1: guard red, hook, allowlist entry, eager import in `store/store.ts`, user id in the record, take-by-user, unit tests for sign-out/other user/id-less/same user/null user; left for B2: the `useOAuthReturn` tests that a landing during auth loading keeps the record and that a same-user landing opens the form, which need the hook) Saved return state is per user (design D6 "Ownership"): red = the storage-key guard in `frontend/src/shared/session` failing on `helio.googleSheets.return`; sign-out hook, `STORAGE_KEYS_CLEARED_BY_HOOK` entry, eager load, user id in the record; tests: sign-out clears it, another user's (or id-less) record is not shown and is deleted, the same user gets the form back, a landing during auth loading keeps a valid record
- [x] 5.3a Details from `skeptic-design-5.md`: `AddSourceModal` reads `addSourceReopen` only when it matches the current pathname; "reached, then left `returnPath`" is tracked in the shell (pathname only), not in `SourcesPage`'s cleanup; `ConnectorSelectField`'s empty-state wording comes from the brand
- [x] 5.4 Leftover (b): Edit connector modal hides the masked credential for `oauth2` and `none`; test

## 6. MCP tool (D8)

- [x] 6.1 (done in B1: handler, reuse, URL, envelope, grant note, planted-sentinel and description tests, in `googleSheetsSource.test.ts`; left for B2: the registration test and the registry-wide cap run, which need the `write.ts` line) Red: registration, handler (create vs reuse, second call reuses, URL -> id, envelope passthrough, grant note), planted-sentinel no-secret test, description text and description-cap tests
- [x] 6.2 (done in B1: `googleSheetsSource.ts`, `helioApi/googleSheets.ts` as a new link of the `HelioApi` chain, `tools/spreadsheetId.ts`; typecheck and build check pass; left for B2: the one registration line in `write.ts` and the `server.test.ts` tool list) Implement `googleSheetsSource.ts`, API calls, one registration line in `write.ts`; helio-mcp tests + typecheck + build check (no deploy, no MCP client rebuild)

## 7. Deploy wiring and docs (D9, D10)

- [x] 7.1 (superseded by driver ruling 2026-12-21: Google Sheets ships OFF; `cd-backend.yml` is reverted to match `origin/main` and `GOOGLE_SHEETS_REDIRECT_URI` stays unset in production; the original text follows) Trace the API origin; add `GOOGLE_SHEETS_REDIRECT_URI` to `cd-backend.yml`'s `--update-env-vars`; run any CI guard over that file
- [x] 7.2 (pass A done: env-vars row, api-contract connector `brand` + callback target, README stored-brand paragraph and shape bullet; pass B: brand `oauthProvider` in api-contract, README create-sites and worked example) Rewrite the helio-env-vars `GOOGLE_SHEETS_REDIRECT_URI` row; update helio-api-contract (connector `brand`, brand `oauthProvider`, callback target); update `domain/connectors/README.md` (create sites built, Sheets is a brand, worked example corrected)
- [x] 7.3 `leftovers.md`: probe and record (a)-(d) (with what `EditSourceSettings` shows for a Sheets source today); owner console steps section for the PR body

## 8. Live proof and gates

- [x] 8.1 e2e spec (real backend in the UI for no-grant, 503, disconnect; real backend through the request context for create-with-no-grant fetchError; `page.route` stubs only for the Google legs, a create success and a create fetchError, per D7), desktop and phone widths, both themes, per-test users, lane DB exported
- [x] 8.2 Gates: backend shards for connector/brand/sheets/grant specs, frontend jest for connectors + sources + app routes, helio-mcp tests, lint, typecheck, format, openspec validate
- [x] 8.3 No file created or grown past ~400 lines
