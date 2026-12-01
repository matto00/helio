## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD b781a193998cf12d126e1e9150fa253191a1c8f9 (planning artifacts untracked in the change dir).
Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=bug/completion-stale-session-cookie/HEL-1923`.

### What I verified (with evidence)

- **Prior CRs addressed.**
  - R1 CR1 (e2e regression URL): D4 now targets `/home`. `AppRoutes.tsx:117` mounts `/home` inside the protected
    tree, and `shellRouting.ts` serves `/` as the static `index.html`. So the stale-cookie regression on `/home` can
    be green on main.
  - R1 CR2 (M3 failability): D5 names the replace variant only. Under it, `GET /api/dashboards/<id>/panels` with a
    stale cookie would get `None` and reach `PublicDashboardRoutes` (a 404 or 200, not 401), so the 401 regression
    goes red. The mutation can fail.
  - R2 CR1 (consuming gate): D3 and task 2.2 now require the non-consuming `pathPrefixTest("connectors" /
    "completion")` and explain why. `ConnectorCompletionRoutes.scala` l.53/l.64 match the full
    `path("connectors" / "completion" ...)`, so a non-consuming gate is correct. The no-cookie lookup/submit cases in
    D4 catch the mistake if anyone reverts it.
- **Origin of the 401 confirmed.** `AuthDirectives.scala`'s `optionalAuthenticate` maps `Success(None)` to
  `complete(401)`, and `ApiRoutes.scala:955-964` mounts `ConnectorCompletionRoutes` inside it. That matches design.md
  Context.
- **D2 is feasible as written.** The private `identity` chain (cookie first, then a `helio_pat_` bearer) is shared,
  so `completionIdentity` can be one more `identity.flatMap` with no new resolution path. `findValidSession` filters
  `expiresAt > now`, so an expired session row resolves to `None` and the "expired-session cookie" test case
  exercises the same path as a random cookie.
- **D3 placement holds.**
  - The new branch sits inside `requireCsrfHeader`, `rateLimit` and `confineScopedToken`, so those protections are
    unchanged.
  - `confineScopedToken` returns `None` for any cookie and for a non-resolving PAT, so it does not interfere.
  - Fall-through for `GET .../lookup` works. `post` rejects with a `MethodRejection`, `malformedBodyHandler` leaves it
    unhandled, and `concat` continues to `optionalAuthenticate`, which returns 401. Today's behaviour is preserved,
    and the D4 regression test pins it.
  - `/api/connectors/<id>/completion-token` does not match the gate, because its second segment is an id.
- **The client side needs no change.** `httpClient.ts` always sends `X-Helio-Requested-With: 1`, so a stale-cookie
  POST passes `requireCsrfHeader`. `ConnectorCompletionPage` is mounted outside `ProtectedRoute`
  (`AppRoutes.tsx:109`). The interceptor exempts only `/api/auth/me` and `/api/auth/mfa`, so a 401 from the lookup is
  the only redirect trigger on this page, as the design claims.
- **The e2e selectors exist.** "Bearer token value" is at `ConnectorCompletionPage.tsx:72` and "Credential
  submitted" at l.87. The URL shape `/connectors/complete?token=` matches `hel1010-completion-token-transport.spec.ts:41`.
- **The test fixtures exist:** `HelioRouteTest`, `CompletionTokenApiFixture`, `ConnectorCompletionLookupApiSpec`,
  `CompletionTokenNoLogSinkSpec` and `ConnectorCompletionServiceSpec`.
- **Mutations M1, M2 and M4 are each failable:**
  - M1 and M2 make the stale-cookie lookup/submit return 401.
  - M4 turns a foreign session into an anonymous caller, so the foreign-session refusal test goes red.
- **AC coverage:**
  - AC1 (form reachable) is covered by the D4 e2e and the backend stale cases.
  - AC2 (the token still authorizes, nothing weakened elsewhere) is covered by the invalid-token and foreign-session
    cases and the `/api/dashboards` and `/api/dashboards/<id>/panels` 401 regressions.
  - AC3 (red on main as `.txt`) is covered by tasks 1.1 and 1.2.
- **No placeholders.** A grep for TODO/TBD across proposal, design, tasks and specs found nothing.
- **Contract.** The change has no API shape change, so no schema delta is needed. The spec delta adds a requirement
  to `connectors/connector-completion-token`, which exists. `request-authentication`'s "Protected routes require a
  valid session" is scoped to `/api/dashboards` and `/api/panels` (spec.md l.49-50), so the delta does not
  contradict it.

### Verdict: CONFIRM

### Non-blocking notes

- Backend spec, task 1.1: send `X-Helio-Requested-With: 1` on every stale-cookie POST. Without it,
  `requireCsrfHeader` answers 403 on main and after the fix, and the red would come from CSRF rather than
  `optionalAuthenticate`. The tasks expect "red with 401", so check the status code in the red transcript.
- A non-matching request under the gate with a stale cookie now runs two session lookups (`completionIdentity`, then
  `optionalAuthenticate`). This is harmless and confined to the `/api/connectors/completion*` prefix.
- Optionally, cross-reference the new requirement from `request-authentication`'s "Unknown or expired session cookie
  returns 401" scenario. Its WHEN clause is unscoped when read alone, though the parent requirement scopes it.
