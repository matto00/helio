## Why

The authenticated MFA routes (`GET /api/auth/mfa`, `POST /api/auth/mfa/enroll`, `/enroll/confirm`,
`/backup-codes/regenerate`, `/disable`) are mounted inside the shared `authenticate` block, which admits a session
cookie or a Personal Access Token. A leaked PAT can therefore start or confirm enrollment, regenerate backup codes, or
disable MFA on the account, which defeats the second factor the account owner chose. HEL-1858 closed the same gap for
API token create/revoke; this closes it for MFA (owner ruling 2026-12-06, Platform Readiness security queue).

## What Changes

- Every authenticated `/api/auth/mfa/*` route answers `403` with an `ErrorResponse` body
  ("Managing MFA requires signing in") to an unscoped PAT caller (a scoped PAT is already refused earlier by
  `AuthDirectives.confineScopedToken` with `403 Forbidden`, unchanged), and reads or writes nothing either way: no `user_mfa` or
  `mfa_backup_codes` change, no `last_used_step` advance, no backup code consumed, no audit event.
- The check is decided from `AuthenticatedUser.tokenId` alone, before any repository call and before the request
  body is parsed, so the answer is the same whatever the body and whatever the account's MFA state.
- A session caller is unchanged on every route.
- Out of scope: the public `POST /api/auth/mfa/verify` (unauthenticated; HEL-499 lockout untouched), `/api/tokens`,
  any client change (no web or helio-mcp client calls these routes with a PAT).

## Capabilities

### New Capabilities

### Modified Capabilities
- `totp-mfa-enrollment`: adds a requirement that the authenticated MFA routes take a session; a PAT caller gets `403`
  and nothing changes.

## Impact

- Backend: `services/auth/MfaService.scala` (session-only guard, one new `ServiceError.Forbidden` producer),
  `api/routes/auth/MfaRoutes.scala` (guard ahead of body parsing).
- Tests: a new route-level spec through the full `ApiRoutes` tree with a real minted PAT and a real session;
  `ExistenceNotLeakedRows.scala` pin and the archived `forbidden-classification.md` row updated together; the HEL-483
  PAT-confirm audit test in `AuditMutationInstrumentationRefreshSpec` rewritten to assert the refusal (design.md D6).
- Docs: `CLAUDE.md` key-endpoint note for the MFA routes. No schema, migration, frontend or helio-mcp change.
