# HEL-1858: API tokens: session-only create/revoke, default and maximum expiry

## Description

Found in the Nov 24 pre-release security review.

### Why

* `ApiTokenRoutes` and `McpRefreshFamilyRoutes` are mounted under plain `authenticate` (`api/ApiRoutes.scala:1119-1120`; now `api/ApiRoutesTree.scala:297-298`), so a PAT can mint more PATs.
* `expiresInDays` is optional with no maximum (`api/http/RequestValidation.scala:124`; now line 131).
* The MCP consent page mints an unscoped 90-day PAT (`ConnectMcpPage.tsx:81`), and helio-mcp uses `GET /api/tokens` as its liveness probe (`patCheck.ts:228`; now `helio-mcp/src/oauth/patCheck.ts:25`).
* A leaked connector token can mint a non-expiring PAT that survives revoking the original.

## Acceptance criteria

- [ ] Creating and revoking PATs requires a session; a PAT gets 403.
- [ ] PATs get a default expiry and a server-enforced maximum (for example 365 days).
- [ ] helio-mcp checks liveness against a read-only endpoint that doesn't list tokens.
- [ ] Optional: an `mcp` scope that can't reach token management or admin routes.

## Premise notes (Setup step 2)

- `McpRefreshFamilyRoutes` is PAT-only by design (HEL-1713): a session caller already gets 403, and helio-mcp's `oauth/familyClient.ts` calls it with the connector PAT. It must stay PAT-callable; the AC targets PAT create/revoke.
- Existing PAT-authenticated callers of `POST`/`DELETE /api/tokens` that this change breaks: `helio-mcp/scripts/verifyFixtures.ts` (bootstrap PAT mints and deletes PATs), possibly `helio-mcp/scripts/isolatedAuth.ts`, `helio-mcp/e2e/oauthConnector.ts`; to be re-checked during Execution.
