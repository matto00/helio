## Why

Helio has no feature flags. Google Sheets is on or off only as a side effect of whether `GOOGLE_SHEETS_REDIRECT_URI` is
set, and while it is unset users still see a Sheets tile that says "not available yet". The owner wants one backend
config object that turns any feature on or off per user group (the existing tiers free, beta, owner), so work can ship
before it is released, with the frontend only checking a plain on/off answer.

## What Changes

- New backend config object: every flag in one place, each with a name, a one-line description and the tiers it is on
  for. Toggling a feature for a tier is a one-line edit of that object.
- A resolver that answers each flag for a tier, turns a flag that is on but whose setup is missing into "off" with one
  startup warning, and applies an optional environment override (`HELIO_FEATURE_FLAGS`) so a feature can be turned off
  in production without a release.
- `UserResponse` (`GET /api/auth/me`, login, register, OAuth, MFA verify, beta redeem) gains `features`, a map of flag
  name to boolean for the signed-in user.
- Google Sheets is the first flag, **off for every tier**. While off for the acting user: the grant's start, status and
  callback routes are refused, creating or updating a Sheets connector or a source on one is refused, and every Sheets
  read (preview, refresh, scheduled run) of a connector whose owner has the flag off fails with one clear message.
  Disconnecting a grant and deleting a Sheets connector or source always work. Existing Sheets sources and their rows
  are kept.
- `GET /api/connector-brands` returns only the brands whose flag is on for the caller (the one filter point), and the
  frontend's fallback brand list no longer carries Google Sheets, so the Sheets tile is not shown.
- The frontend reads `features` from the signed-in user and renders the Sheets form, grant panel and return handling
  only when `features.googleSheets === true`; a missing flag is off.
- helio-mcp gets the same answer through the same refusal: its Sheets tool surfaces the backend's refusal message.
- `GOOGLE_SHEETS_REDIRECT_URI` is added to `.github/workflows/cd-backend.yml` so turning Sheets on later needs only the
  flag (plus the owner's Google console steps). **Deploy-workflow change:** the next release sets this variable in
  production; the flag (off) keeps Sheets unreachable.
- A plain-language how-to for adding, toggling and deleting a flag.

## Capabilities

### New Capabilities
- `feature-flags`: the per-tier flag config object, its resolution (readiness, environment override), the `features`
  map on the signed-in user, and the frontend's flag check.
- `google-sheets-feature-flag`: Google Sheets behind its flag: refused routes and reads while off, kept data, hidden
  tile, MCP refusal, and the production deploy variable.

### Modified Capabilities
- `connector-brands`: `GET /api/connector-brands` returns only the brands whose flag is on for the caller.

## Impact

- Backend: new `domain/features` package (config object, resolver), `UserResponseAssembler`/`UserResponse`,
  `ConnectorRoutes`, `ConnectorBrand`/`ConnectorBrandRegistry`, `GoogleSheetsOAuthRoutes`, connector and source create
  paths, the Sheets token source, `Main`/`ApiRoutes` wiring.
- Frontend: auth user type, a `useFeature` hook, `connectorBrands.ts` fallback, the Sheets form/grant/return components.
- helio-mcp: Sheets tool refusal handling.
- Contracts: `schemas/auth/` (user features), `.claude/skills/helio-api-contract/SKILL.md`,
  `.claude/skills/helio-env-vars/SKILL.md` (`HELIO_FEATURE_FLAGS`, `GOOGLE_SHEETS_REDIRECT_URI`).
- CI/deploy: `.github/workflows/cd-backend.yml` (adds `GOOGLE_SHEETS_REDIRECT_URI`); the e2e backend environment turns
  Sheets on so the existing HEL-514 e2e specs keep running.
- No migration.
