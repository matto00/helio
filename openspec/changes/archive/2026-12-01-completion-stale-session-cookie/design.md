## Context

See proposal.md (Why). Where the 401 originates, verified on main (b781a1939):

- Backend: `ApiRoutes.scala` (~l.955) mounts `ConnectorCompletionRoutes` inside `authDirectives.optionalAuthenticate`.
  `AuthDirectives.optionalAuthenticate` (`AuthDirectives.scala` ~l.99) `complete`s `401 {"message":"Unauthorized"}`
  when a credential is present but resolves to `None` (or the lookup fails). It is a `complete`, not a rejection, so
  the completion routes are never reached. This is the origin.
- Frontend: `httpClient.ts` `setupAuthInterceptor` reacts to any 401 outside `/api/auth/me` and `/api/auth/mfa` with
  `auth/clearAuth` + `navigate("/login")`. It is the symptom's second half, not its cause: with no 401 from the
  completion routes it never fires. `ConnectorCompletionPage` is already outside `ProtectedRoute`; the boot-time
  `GET /api/auth/me` rehydration 401s for a stale cookie but is exempt from the redirect.
- `ConnectorCompletionService.describePending`/`complete` already take `Option[AuthenticatedUser]`: `None` means an
  anonymous completion (allowed, recorded `completedBy = "anonymous"`), `Some(u)` must be the owner.

## Goals / Non-Goals

**Goals:** a stale/invalid credential on the two completion operations behaves as no credential; nothing else moves.

**Non-Goals:** clearing the cookie; changing the interceptor; changing `optionalAuthenticate`; a foreign-but-valid
session (still refused by design, `connector-completion-token` spec "An authenticated non-owner cannot complete").

## Decisions

**D1. Fix in the backend, at the mount, not in the shared directive or the client.**
Alternatives rejected:
- Change `optionalAuthenticate` to map invalid -> `None`: weakens every optional-auth route (public dashboards,
  uploads) and contradicts `request-authentication`'s "Unknown or expired session cookie returns 401". Rejected.
- Exempt the completion URLs in the client interceptor: the lookup still 401s, so the page shows its error state
  instead of the form (no dead-end redirect, but no form either). A client retry without credentials cannot work
  in local dev: the Vite proxy makes the API same-origin, and same-origin requests carry cookies regardless of
  `withCredentials`. Rejected.
- Clear the cookie (`Set-Cookie` expiry) on the completion response: a product call the fix does not need. Not done.

**D2. A new directive, `AuthDirectives.completionIdentity: Directive1[Option[AuthenticatedUser]]`.**
Resolves identity through the same private `identity` chain as `authenticate`/`optionalAuthenticate` (cookie first,
then `helio_pat_` bearer), but maps `Success(None)` (present but unknown/expired/revoked) to `provide(None)`.
`Failure(_)` (the session lookup itself failed, e.g. a DB error) stays `401` exactly as `optionalAuthenticate` does:
that is not a stale credential and the narrow fix does not need it. `Success(Some(u))` -> `Some(u)` unchanged, so the
service's owner check still applies to a valid session. The directive's scaladoc states it is for the completion
mount only. `optionalAuthenticate` and `authenticate` are not edited.

**D3. Mount: a path-gated branch ahead of `optionalAuthenticate`, inside `confineScopedToken`.**
In `ApiRoutes.routes`' `concat`, add between `pathPrefix("auth") {...}` and `authDirectives.optionalAuthenticate`:
`pathPrefixTest("connectors" / "completion") { authDirectives.completionIdentity { userOpt => new ConnectorCompletionRoutes(connectorCompletionService, userOpt).routes } }`
and remove `ConnectorCompletionRoutes` from the `optionalAuthenticate` concat. The gate MUST be the non-consuming
`pathPrefixTest`, never `pathPrefix`: `ConnectorCompletionRoutes` matches the full `path("connectors" / "completion" ...)`,
so a consuming gate would leave nothing for it to match and every completion request, anonymous included, would fall
through to 401 (skeptic-design-2 CR1). The no-cookie lookup/submit cases in 1.1 (and the existing
`ConnectorCompletionLookupApiSpec`) catch that mistake. The path gate comes FIRST so no request outside the
`/api/connectors/completion*` prefix (non-consuming test) pays an extra session lookup (Pekko's string matcher is a prefix match, so e.g.
`.../completionX` enters and falls through harmlessly). CSRF, rate limiting and scoped-token
confinement still wrap it (unchanged outer directives). `ConnectorCompletionRoutes`' code is unchanged; its stale scaladoc (l.16-24, "inside `optionalAuthenticate`"), the
ApiRoutes comment at the old mount and the `connectorCompletionService.ts` header comment are updated to the new mount.
Fall-through is preserved: a non-matching method/path under the prefix (e.g. the removed `GET .../lookup`) rejects
out of the new branch and continues to `optionalAuthenticate` then `authenticate`, so today's response for it (401
with no or a stale cookie) is unchanged. The route class's `malformedBodyHandler` only converts entity rejections,
so a `MethodRejection` still propagates.

**D4. Red first, two layers.**
- Backend `ConnectorCompletionStaleSessionApiSpec` (real `ApiRoutes` tree via `HelioRouteTest` +
  `CompletionTokenApiFixture`, as `ConnectorCompletionLookupApiSpec` does): stale cookie (random value never in
  `user_sessions`; an expired-session-row case was NOT implemented: the harness's stub `UserSessionRepository` cannot represent an expired row, and an unknown token and an expired row reach `completionIdentity` as the same `Success(None)`, the expiry filter in `SlickUserSessionRepository.findValidSession` being untouched) x {lookup -> 200 shape, submit ->
  204 + completed anonymous}; stale cookie + invalid token -> byte-identical to the no-cookie refusal; a revoked/unknown
  `helio_pat_` bearer on lookup -> 200 (uniform with D2); a no-cookie lookup -> 200 and submit -> 204 (pins the anonymous path through the new mount); a valid owner session still works; a valid foreign session
  still refused. Regressions (must stay green on main AND after): the same stale cookie on an optional-auth route
  (`GET /api/dashboards/<id>/panels`) and an authenticated route (`GET /api/dashboards`) -> `401 {"message":"Unauthorized"}`;
  `GET /api/connectors/completion/lookup` with a stale cookie -> 401.
- Playwright `e2e/hel1923-completion-stale-session.spec.ts`: mint a pending Connector via an authenticated request
  context, add a stale `helio_session` cookie to a fresh browser context, open the completion link: the
  `Bearer token value` field renders, URL never becomes `/login`, submit shows `Credential submitted`. Regression in
  the same file: the same stale cookie on the protected SPA route `/home` still ends on `/login` (not `/`: `/` is the
  static landing page, `shellRouting.ts`, which never redirects on a cookie; skeptic-design-1 CR1).
- Both red on main, committed as `.txt` before implementation (C12).

**D5. Mutations (each must turn a named test red, transcripts committed):**
M1 mount reverted (completion back under `optionalAuthenticate`) -> stale lookup/submit tests red.
M2 `completionIdentity` maps `Success(None)` to 401 -> same red.
M3 `completionIdentity` substituted for `optionalAuthenticate` on the optional-auth branch (the replace variant only;
a gate-less wrap placed ahead of `optionalAuthenticate` is behaviour-equivalent and not failable, skeptic-design-1 CR2)
-> the `GET /api/dashboards/<id>/panels` regression test red. M4 `completionIdentity` maps `Some(u)` to `None` -> foreign-session refusal test red.

## Risks / Trade-offs

- [A revoked PAT on a completion call is now anonymous] -> the token alone authorizes completion for anonymous callers
  already (spec "An unauthenticated completion is permitted"); no capability is added.
- [A stale cookie plus a VALID PAT is now anonymous instead of 401] -> the cookie wins in `resolveIdentity`, so the PAT is never consulted; harmless because the completion token authorizes the request and no capability is added.
- [Stale cookie survives the visit] -> unchanged from today on every other route; recorded as a non-goal.
- [`CompletionTokenNoLogSinkSpec` walks the real route tree] -> must stay green; executor runs it.

## Migration Plan

None. No schema, no config. Rollback is reverting the commit.

## Planner Notes

- Self-approved: no product call needed. The fix neither clears the cookie nor adds a sign-in prompt, so the
  escalation the driver brief reserved for those does not apply.
- Self-approved: lenient mapping covers PAT as well as cookie (one identity chain, D2); a cookie-only variant would
  need a second resolution path for no user-visible gain.
- `openspec/specs/request-authentication` is not modified: its 401 scenarios name `/api/dashboards`/`/api/panels`
  and stay true; the regression tests pin them.
