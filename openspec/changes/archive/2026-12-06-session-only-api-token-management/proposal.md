## Why

A Personal Access Token (PAT) can mint more PATs and revoke tokens, and a PAT can be created with no expiry. A leaked
connector token can therefore mint a non-expiring PAT that survives revoking the original (Nov 24 security review).

## What Changes

- `POST /api/tokens` and `DELETE /api/tokens/:id` require a session: a PAT caller gets `403` and nothing is written.
- `GET /api/tokens` stays PAT-readable in this change (the deployed helio-mcp consent callback depends on it; owner
  ruling 2026-12-06). It becomes session-only in a follow-up after the next MCP deploy.
- `expiresInDays` defaults to 90 when absent and is capped at 365: a larger value is `400`, never clamped.
- A Flyway migration caps every existing PAT with no expiry, or an expiry past `now() + 365 days`, to
  `now() + 365 days`. No token is expired by the migration.
- helio-mcp's liveness probe (`checkPat`) calls `GET /api/auth/me` instead of `GET /api/tokens`. That route already
  exists in prod and lists no tokens, so there is no backend-before-MCP release order.
- helio-mcp scripts and test stubs that minted or revoked PATs with a PAT, or stubbed `/api/tokens` for liveness, move
  to a session or to `/api/auth/me`.
- Settings' API tokens list shows each token's expiry, since Settings tokens now expire.
- `McpRefreshFamilyRoutes` is unchanged: it is PAT-only by design (HEL-1713).

## Capabilities

### New Capabilities

- `api-token-lifecycle`: who may create/revoke PATs, the default and maximum expiry, and the cap on existing PATs.

### Modified Capabilities

- `mcp-connector-oauth`: the PAT liveness check uses a read-only endpoint that lists no tokens.
- `settings-api-tokens-ui`: the token list shows each token's expiry.
- `mcp-verify-harness`: the verify harness runs under the token it is given and no longer mints or revokes one.

## Non-goals

- An `mcp` token scope (owner ruling: standalone follow-up).
- Making `GET /api/tokens` session-only (follow-up after the next MCP deploy).
- PAT access to the MFA routes (follow-up triage at Delivery).
- Changing the consent page's 90-day PAT, deploying helio-mcp, or cutting a release.

## Impact

Backend: `ApiTokenService`, `RequestValidation`, `ApiTokenProtocol`, a new migration, `schemas/auth/`. helio-mcp:
`oauth/patCheck.ts`, `testing/httpHarness.ts`, `scripts/verifyFixtures.ts`, `scripts/measureHttpMemory.ts`, docs.
Frontend: `ApiTokensSection.tsx`, `types/apiToken.ts`. Docs: CLAUDE.md, `docs/agent-native.md`, helio-mcp README.
