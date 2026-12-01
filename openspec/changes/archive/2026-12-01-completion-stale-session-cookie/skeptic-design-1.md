## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD b781a193998cf12d126e1e9150fa253191a1c8f9 (planning artifacts untracked, no code changes yet).

### What I verified (with evidence)

- **Origin of the 401 is correctly identified.** `backend/src/main/scala/com/helio/api/http/AuthDirectives.scala:99-108`:
  `optionalAuthenticate` maps `Success(None)` (present but unresolvable credential) to
  `complete(401, ErrorResponse("Unauthorized"))`, a `complete`, not a rejection. `ApiRoutes.scala:955-964` mounts
  `ConnectorCompletionRoutes` inside that directive, so a stale cookie never reaches the route. Confirmed.
- **Frontend interceptor is the second half, not the cause.** `frontend/src/services/httpClient.ts:24-49` redirects on
  any 401 except `/api/auth/me` and `/api/auth/mfa`. With no 401 from the completion calls it never fires. Confirmed.
- **Other boot-time 401s on the completion page.** `main.tsx` wires the interceptor and `startTabsBrowserTriggers`;
  every request in `tabsBrowserTriggers.ts` is gated on `dashboardTabs.hydrated` (and the dashboard view path), so
  none fire on `/connectors/complete`. `App()` (`app/App.tsx`) dispatches only `rehydrateAuth` -> `GET /api/auth/me`
  (exempt from the redirect; on 401 it dispatches `clearAuth`, whose listeners only reset state). `fetchDashboards`
  etc. live in `AppShell`, which renders only under `ProtectedRoute`; `/connectors/complete` is outside it
  (`AppRoutes.tsx:109`). The page itself calls only the two completion endpoints
  (`connectorCompletionService.ts`). No other redirecting 401. Confirmed.
- **CSRF**: `requireCsrfHeader` (AuthDirectives.scala:179-191) 403s a non-GET with a cookie but no header; `httpClient`
  sends `X-Helio-Requested-With: 1` on every request, so a stale cookie on the POSTs passes. Unchanged by the design.
- **Narrowest fix / no weakening.** D2's new directive reuses the private `identity` chain and changes only
  `Success(None)`; `authenticate`/`optionalAuthenticate` untouched. Placed inside `confineScopedToken`, so a scoped
  PAT on a completion path still 403s (AuthDirectives.scala:153-156, first segment `connectors`) exactly as today.
  Service already accepts `Option[AuthenticatedUser]` with a foreign-owner refusal (`ConnectorCompletionService.scala:109`).
- **D3 fall-through reasoning is correct for Pekko `concat`.** `ConnectorCompletionRoutes.scala:40-47` handles only
  entity/content rejections; a `MethodRejection` (e.g. `GET .../lookup`) propagates, `concat` tries the next
  alternative, `optionalAuthenticate` then completes 401 for a stale cookie (today's response) and, with no cookie,
  rejects into `authenticate` -> 401 (today's response). `Failure(_)` in the new directive completes 401 as
  `optionalAuthenticate` would. Equivalence holds.
- **Expired-session test is realisable.** `SlickUserSessionRepository.findValidSession` filters `expiresAt > now`,
  so a past-`expires_at` row resolves to `None` (the stale path). Fixture/harness (`CompletionTokenApiFixture`,
  `HelioRouteTest`, `ConnectorCompletionLookupApiSpec`) exist as cited.
- **Specs.** `openspec/specs/request-authentication/spec.md:78-82` ("Unknown or expired session cookie returns 401")
  scopes to `/api/dashboards`/`/api/panels`; the delta does not contradict it. No API schema change is needed (no
  request/response shape moves).
- **Landing page vs. SPA at `/`** — see Change Request 1. `frontend/src/landing/shellRouting.ts:12-13` serves
  `index.html` (static landing) for `/`; its only redirect (`frontend/index.html:46-47`) is on the
  `helio.signedIn` localStorage hint, never on a cookie. `e2e/hel1562-landing-page.spec.ts:49-53` pins that a
  signed-out visitor stays on `/` with the landing heading.

### Verdict: REFUTE

### Change Requests

1. **The e2e regression case targets the wrong URL and cannot be green on main.** design.md D4 ("Regression in the
   same file: the same stale cookie on `/` still ends on `/login`") and tasks.md 1.2 ("regression case green") assume
   `/` boots the SPA. It does not: `/` is the static landing page (`shellRouting.ts:13`), which runs no app code and
   redirects only on the `helio.signedIn` hint (`index.html:46-47`); a fresh Playwright context holding only a stale
   `helio_session` cookie stays on `/` (as `hel1562-landing-page.spec.ts:49-53` proves). Retarget the regression to a
   protected SPA route, e.g. `/home` (or `/dashboards`), asserting it ends on `/login`, and update D4 and task 1.2
   to match.
2. **Disambiguate mutation M3 so it is actually failable.** D5 lists M3 as "path gate removed (lenient directive wraps
   the whole branch / replaces `optionalAuthenticate`)". The first variant (a `completionIdentity { ... }`
   alternative with no path gate, still ahead of `optionalAuthenticate`) is behaviour-equivalent: a non-completion
   request's inner routes reject, `concat` falls through to `optionalAuthenticate`, and the stale cookie still gets
   401, so no test turns red. Specify M3 as the replace variant only (`completionIdentity` substituted for
   `optionalAuthenticate` on the optional-auth branch), which reddens the `GET /api/dashboards/<id>/panels`
   regression.

### Non-blocking notes

- `ConnectorCompletionRoutes.scala:16-24` scaladoc ("Mounted beside `PublicDashboardRoutes` inside
  `authDirectives.optionalAuthenticate`", "falls through to `authenticate`") and the comment at `ApiRoutes.scala:958-961`
  become inaccurate after D3; update them (and the `connectorCompletionService.ts:1-6` header comment, which says the
  route is mounted beside `PublicDashboardRoutes`) even though the classes are otherwise "unchanged".
- Pekko string path matchers are prefix matches, not segment-bounded, so `pathPrefix("connectors" / "completion")`
  also enters for e.g. `/api/connectors/completionX`; harmless (inner `path` rejects, falls through), but D3's "no
  other request pays an extra session lookup" is slightly overstated. Appending `/` handling or `pathPrefix(... ) &
  (pathEnd | ...)` is not required.
- The proposal says "a stale cookie survives the visit"; after a successful completion the user still lands on
  `/login` on the next protected page. That is consistent with the ticket's "or a clear, recoverable step".
