## Context

- `ApiTokenRoutes` (`api/routes/auth/ApiTokenRoutes.scala`) is mounted at `api/ApiRoutesTree.scala:297` inside
  `authDirectives.authenticate`, which admits a session cookie or a PAT. `AuthenticatedUser.tokenId` is `Some` exactly
  when the caller authenticated with a PAT (`domain/model/UserAndTokenModels.scala:34`).
- `McpRefreshFamilyService` already refuses a session caller with `ServiceError.Forbidden` by matching on
  `user.tokenId` (HEL-1713). That is the precedent for a credential-type rule enforced in the service.
- `RequestValidation.validateCreateApiTokenRequest` (line 131) rejects only `expiresInDays < 1`;
  `ApiTokenService.create` (line 67) maps an absent value to no expiry. Authentication already honours `expires_at`
  (`ApiTokenRepository.scala:49,67`).
- helio-mcp `oauth/patCheck.ts` probes `GET /api/tokens`; it is called by the consent callback
  (`oauth/routes.ts:108`, which refuses to issue a code on anything but `live`) and the `/mcp` liveness gate
  (`httpApp.ts:163`, where only `rejected` revokes).
- `GET /api/auth/me` (`ApiRoutesTree.scala` authenticated block) is read-only, is in prod today, answers `401` for
  a revoked or expired PAT, and `confineScopedToken` answers a scoped PAT `403` there, the same as on `/api/tokens`.
- `api_tokens` has `ENABLE` + `FORCE ROW LEVEL SECURITY` with an owner-only policy (`V42__api_tokens.sql:30-37`).
  Prod Flyway runs as the non-bypassing `helio` role (MISTAKES.md, "RLS policies never run in dev or CI"), so a
  plain `UPDATE api_tokens` in a migration does not cap the target rows in prod: it updates zero rows or raises a
  policy error (the policy reads `current_setting('app.current_user_id')` without `missing_ok`). `V117` is the
  precedent: `NO FORCE` around the update, then `FORCE` again (the table owner then bypasses its own policy).

## Goals / Non-Goals

**Goals:** session-only PAT create/revoke; 90-day default and 365-day maximum; cap existing PATs; liveness via a
read-only, non-token endpoint; Settings shows expiry; seam proof that helio-mcp still works against the real routes.

**Non-Goals:** `mcp` scope; session-only `GET /api/tokens`; MFA routes; any deploy or release (owner rulings
2026-12-06, see ticket and proposal).

## Decisions

**D1. Enforce in `ApiTokenService`, not by re-mounting the routes.** `create` and `revoke` return
`ServiceError.Forbidden("Creating or revoking API tokens requires signing in")` when `user.tokenId.isDefined`, before
validation or any repository call, so no row or audit event is written. `list` is unchanged. Alternative: a new
`authenticateSessionOnly` directive and a split mount. Rejected: it needs a second mount point for one path prefix
and diverges from the HEL-1713 precedent; the service check also covers any future caller of the service.
`ServiceResponse` already maps `Forbidden` to `403` with an `ErrorResponse` body.

**D2. Default and maximum as named constants.** `ApiTokenService.DefaultExpiryDays = 90` and
`ApiTokenService.MaxExpiryDays = 365` (companion object). Validation adds
`req.expiresInDays.exists(_ > MaxExpiryDays)` → `Left("expiresInDays must be at most 365")` (message built from the
constant). `create` uses `req.expiresInDays.getOrElse(DefaultExpiryDays)`. `CreateApiTokenResponse.expiresAt` stays
`Option[String]` on the wire (list responses still carry `null` for legacy rows until the migration runs, and the
frontend type already allows it); the JSON schema `schemas/auth/` documents `maximum: 365` and the default.

**D3. Migration caps existing PATs, RLS-safe.** New `V<next>__cap_api_token_expiry.sql` (provisional V153; re-take
the next free number from `origin/main` immediately before the final gate):
`ALTER TABLE api_tokens NO FORCE ROW LEVEL SECURITY;`
`UPDATE api_tokens SET expires_at = now() + interval '365 days' WHERE expires_at IS NULL OR expires_at > now() + interval '365 days';`
`ALTER TABLE api_tokens FORCE ROW LEVEL SECURITY;` with a header comment citing V117 and naming the 365 constant.
No GRANT change is needed (no new object). Proof: a probe on the lane-private DB that runs the migration body as a
non-superuser, non-`BYPASSRLS` role that owns `api_tokens` (ownership changed only on the lane DB, restored after),
showing the target rows capped, plus the red run of the same body without the `NO FORCE` line, in which the target
rows are not capped (0 rows updated or a policy error; record whichever occurs, do not manufacture either).

**D4. Liveness probe moves to `GET /api/auth/me`.** Only the path in `patCheck.ts` changes; the status mapping and
body-drain stay. No new backend endpoint, so the new probe works against today's prod and there is no release order
for this change. Stubs that answered `/api/tokens` for liveness (`src/testing/httpHarness.ts:69`,
`scripts/measureHttpMemory.ts:32`) answer `/api/auth/me` instead; tests asserting the probed path are updated.

**D5. The verify harness stops minting.** The only PAT-bearer callers of `POST`/`DELETE /api/tokens` are
`helio-mcp/scripts/verifyFixtures.ts:54,126` (`mintRunToken`, teardown revoke), driven by `scripts/verify.ts` with
`HELIO_PAT` and reached by `verify:isolated` through `isolatedRun.ts:307`; every other caller uses a session cookie
(design-gate round 1). Decision: `verify.ts` no longer mints or revokes a per-run token; it runs the MCP server under
`HELIO_PAT` directly. `mintRunToken` and the token branch of `teardown` are removed; the pipeline/source ledger
teardown is unchanged. The isolated runner already mints its bootstrap PAT with the throwaway session and revokes it
with that session, confirming `401` (`isolatedAuth.ts` `mintBootstrapPat`/`revokePat`), so no token outlives an
isolated run. Alternative rejected: passing a session cookie to `verify.ts` through the environment (a session
secret in a child process's environment, and `npm run verify` has no session to pass). `mcp-verify-harness` gets a
MODIFIED delta. Proof: red is the unmodified harness against the modified backend failing with
`mint token failed: HTTP 403`; green is `npm run verify:isolated` exiting 0 with teardown and bootstrap revoke
confirmed, both saved as evidence.

**D6. Settings shows expiry.** `ApiTokensSection.tsx` renders each token's `expiresAt` with the same date formatting
it uses for `createdAt`, "Expired" for an `expiresAt` in the past (the list returns expired rows), or "Never expires"
for `null`. DESIGN.md tokens/typography only; no new component.

**D7. Seam proof against the real routes.** (a) A backend spec through the full `ApiRoutes` tree with a real minted
PAT and a real session: PAT `POST`/`DELETE /api/tokens` → `403` with no row change and no audit event; session → `201`/
`204`; PAT `GET /api/tokens` → `200`; PAT `GET /api/auth/me` → `200`, revoked/expired PAT → `401`, scoped PAT → `403`;
PAT `POST /api/mcp-refresh-families` → `201`. (b) helio-mcp `e2e/oauthConnector.ts` run against the lane backend
(real consent-equivalent session mint, callback probe, tool call, refresh, revoke → tool error then `401`), output
saved as evidence. Because `GET /api/tokens` stays PAT-readable, a stale `dist/` with the old probe would pass (b)
too, so `npm run build` runs immediately before (b) and the evidence records that the built `dist/oauth/patCheck.js`
contains `/api/auth/me` and no `/api/tokens`. Both red first: (a) against unmodified routes shows `201`/`204` for the
PAT calls. `CredentialSurfaceEnumerationSpec.scala:108`'s justification string for `patCheck.ts` is updated to name
`GET /api/auth/me`, and `ApiTokenAuthSpec.scala:57-68` (no-`expiresInDays` create stores NULL) flips to the 90-day
default by asserting the date, never by loosening.

## Risks / Trade-offs

- `GET /api/tokens` stays PAT-readable (metadata only) until the follow-up; accepted by owner ruling.
- Users whose scripts mint PATs with a PAT break; intended. Docs (`docs/agent-native.md`, helio-mcp README,
  `scripts/agent/README.md`, CLAUDE.md) state that tokens are created in Settings or with a session.
- A legacy never-expiring connector or script PAT now expires 365 days after deploy; nothing expires at deploy.
- File length: `ApiTokenService.scala` (144), `RequestValidation.scala` (179), `ApiTokensSection.tsx` (183) stay well
  under 400; new spec files are split if they pass ~400 lines.

## Planner Notes

- Self-approved: D1 placement (service, HEL-1713 precedent); D6 (Settings tokens now expire, so hiding expiry would
  surprise users); D3's provisional V number. Product values (90/365, cap, probe, scope deferral) are owner rulings.
- Follow-ups for Delivery triage (owner pre-ruled standalone for the first two): `mcp` scope; session-only
  `GET /api/tokens` after the next MCP deploy; PAT access to `/api/auth/mfa/*`.
- Release order for the PR body: none required by this change; helio-mcp's new probe targets a route already in prod.
