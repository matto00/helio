## Standing Constraints

- [C1] Existing specs moved to a Sheets-on resolver or to owner-tier users change only set-up; if any expectation in them would have to change, that is a finding to explain to the orchestrator, never a test edit.
- [C2] One shared tier-lookup helper for every route/service that needs the caller's or owner's tier; no per-route ad-hoc user loads.

## 1. Red first (commit before implementation)

- [x] 1.1 Resolver unit spec (D2, D10): on/off/one-tier, override on/off/`none`/malformed, missing setup -> off + one warning, `HELIO_APP_URL` warning (D2a), unique names, every declared flag in `all`
- [x] 1.2 Route specs with Sheets off / on for all / on for owner only (D3, D4, D5, D8, D10), each with a free and an owner user: `/me`, brands, grant start/status/callback (incl. no app origin), disconnect 204, connector create/update, source create, refresh of an existing Sheets source that keeps its rows, scheduled run and grantee refresh, all built through `GoogleSheetsTokenWiring.build`
- [x] 1.2a Payload-consistency route spec: with a non-default resolver, register, login, MFA verify (required: reachable via `LoginLockoutRoutesSupport`) and beta redeem answer the same `features` as `/me` (D2)
- [x] 1.3 Seam fixtures (`shared-test-fixtures/feature-flags/`, normalised `/me`, brands, FEATURE_OFF body) and a frontend jest test through the real fetch -> authService -> slice -> `useFeature` path and the real brand fetch into the picker (D10)
- [x] 1.4 `useFeature` missing-key unit test (no user, no `features`, `{}`) (D10)
- [x] 1.5 Stored Sheets connector not offered under REST API jest case (D7a)
- [x] 1.6 helio-mcp test of the Sheets tool against the real `403 FEATURE_OFF` body (D10)
- [x] 1.7 New e2e `e2e/hel2216-feature-flag-sheets-tile.spec.ts` (free: no tile before/after load; owner after reload: tile) (D9)
- [x] 1.8 Run each red, save the runner output verbatim as `.txt` under the change directory, commit it

## 2. Backend

- [x] 2.1 `domain/features`: `FeatureFlag`, `FeatureFlags` (Sheets off for every tier), `FeatureFlagResolver` with override parsing and readiness (D1, D2)
- [x] 2.2 `FeatureFlagWiring`: build the resolver once from `sys.env` and Sheets readiness, the `HELIO_APP_URL` warning; pass the same instance to `ApiRoutes` and `GoogleSheetsTokenWiring.build`; keep `Main.scala` under ~400 lines (D2, D2a)
- [x] 2.3 `UserResponse.features` filled by `UserResponseAssembler`, resolver a required parameter at all four construction sites (D7, D2)
- [x] 2.4 Brand filter: `ConnectorBrand.feature`, `ConnectorBrandRegistry.visible`, served by `GET /api/connector-brands` (D8)
- [x] 2.5 Grant routes: start/status 403, callback `unavailable` redirect (503 with no app origin), disconnect unchanged (D4, D6)
- [x] 2.6 Connector create/update and source create refusals via `ServiceError.AuthRefused` -> 403 FEATURE_OFF (D4)
- [x] 2.7 Gate built inside `GoogleSheetsTokenWiring.build` (resolver + owner-tier lookup required), keyed on the connector owner's tier (D3, D5)
- [x] 2.8 Move the existing Sheets/brand specs to an explicit Sheets-on resolver as set-up, no expectation changed; list them in the PR (D2b)

## 3. Frontend

- [x] 3.1 `User.features` type and `useFeature` hook; missing = off (D7)
- [x] 3.2 Remove Sheets from `FALLBACK_CONNECTOR_BRANDS`; fallback test against the all-off fixture (D7, D8)
- [x] 3.3 Gate the Sheets form entry, grant panel and grant-return handling on `useFeature("googleSheets")` (D7)
- [x] 3.4 A stored connector whose brand/provider is not visible resolves to no brand; update the `ConnectorSelectField` invariant comment (D7a)

## 4. helio-mcp

- [x] 4.1 Sheets tool reports the `FEATURE_OFF` refusal as a tool error with no further calls; update its description, `NO_GRANT_NOTE` and `helio-mcp/docs/google-sheets-tool.md` (D4, D12)

## 5. e2e, CI, deploy

- [x] 5.1 `scripts/e2e-backend.sh`: `HELIO_FEATURE_FLAGS=googleSheets=owner` and a placeholder redirect URI on every start path; confirm CI (`ci.yml`, `e2e-slow.yml`, `.github/actions/e2e-setup`) uses it (D9)
- [x] 5.2 hel514/hel2181 specs that need the tile use owner users via `setUserTierForTest`; lane procedure in each spec header (D9)
- [x] 5.3 Add `GOOGLE_SHEETS_REDIRECT_URI` to `.github/workflows/cd-backend.yml` and `infra/deploy-backend.sh` (D11)

## 6. Contracts and docs

- [x] 6.1 `schemas/auth/user-features.schema.json` (standalone) (D7); add `FEATURE_OFF` to the `code` enum and description of `schemas/auth/auth-error-response.schema.json` and validate `sheets-feature-off.json` against it (D4)
- [x] 6.2 `.claude/skills/helio-api-contract/SKILL.md`: `features`, `FEATURE_OFF`, Sheets refusals, brand filter
- [x] 6.3 `.claude/skills/helio-env-vars/SKILL.md`: `HELIO_FEATURE_FLAGS`; `GOOGLE_SHEETS_REDIRECT_URI` now set by both deploy paths
- [x] 6.4 `docs/feature-flags.md` plain-language how-to (toggle, prod off without release with the exact command and the CD/deploy-backend.sh interaction, missing setup and the `HELIO_APP_URL` exception, lane e2e procedure, add a flag, delete when live), linked from `CONTRIBUTING.md` (D12)

## 7. Verify

- [x] 7.1 Green runs of section 1 plus the mutation checks in D10, each recorded
- [x] 7.2 Full gates: lint, typecheck, format, frontend + helio-mcp jest, backend testFull in shards, the hel514, hel2181 and hel2216 e2e specs
- [x] 7.3 No file created or grown past ~400 lines
