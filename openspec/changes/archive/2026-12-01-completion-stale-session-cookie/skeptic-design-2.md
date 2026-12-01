## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD b781a193998cf12d126e1e9150fa253191a1c8f9 (planning artifacts untracked; no code changes yet).

### What I verified (with evidence)

- **Round-1 CR1 (e2e regression URL): addressed.** D4 and task 1.2 now target `/home`. The live tree confirms
  this works. `shellRouting.ts:13` serves `app.html` for any path other than `/`. `AppRoutes.tsx:112-117` puts
  `/home` under `ProtectedRoute`. With a stale cookie, `rehydrateAuth` gets a 401 from `/api/auth/me` and sets
  `unauthenticated` (`authSlice.test.ts:75-81`). `ProtectedRoute.tsx` then renders `<Navigate to="/login">`. So the
  regression ends on `/login` both on main and after the fix.
- **Round-1 CR2 (M3 failability): addressed.** D5 now names only the replace variant. I traced it. Once
  `completionIdentity` replaces `optionalAuthenticate`, a stale cookie on `GET /api/dashboards/<id>/panels` reaches
  `PublicDashboardRoutes` with `None`. A non-public dashboard then answers 404 instead of today's 401, so the named
  regression goes red. M1, M2 and M4 also map to tests that can fail. M4 (`Some(u)` to `None`) turns the
  foreign-session refusal into an anonymous success.
- **Origin of the 401, D2 directive shape:** the claims are true. `AuthDirectives.scala:99-108`: `optionalAuthenticate`
  answers `Success(None)` with a `complete` 401. `identity` and `resolveIdentity` (l.52-71) are private, and the new
  directive can reuse them. `confineScopedToken` (l.143-167) passes an unresolvable PAT through as `None`, so the
  "revoked PAT on lookup -> 200" case can be reached.
- **Mount location:** the claim is true. `ApiRoutes.scala:955-964` holds the old mount inside `optionalAuthenticate`,
  under `pathPrefix("api")` (l.922).
- **D3 mount as written breaks both routes.** See CR1. `ConnectorCompletionRoutes.scala:53` and `:64` match the full
  paths `path("connectors" / "completion")` and `path("connectors" / "completion" / "lookup")`. D3 wraps this
  unchanged class in `pathPrefix("connectors" / "completion")` and says its "code is unchanged".

### Verdict: REFUTE

### Change Requests

1. **D3's path gate consumes the path the inner routes need, so neither completion route would ever match.**
   - Pekko's `pathPrefix` consumes what it matches. Inside the D3 gate, the unmatched path is empty (submit) or
     `/lookup` (lookup).
   - `ConnectorCompletionRoutes.routes` still matches the full `path("connectors" / "completion")` (l.53) and
     `path("connectors" / "completion" / "lookup")` (l.64). Both reject.
   - D3 also removes the class from the `optionalAuthenticate` concat, so these requests reach no completion route.
     A stale-cookie request falls through to `optionalAuthenticate` and still gets 401. A no-cookie request falls
     through to `authenticate` and gets 401 too. Implemented literally, the design breaks anonymous completion
     outright.
   - **Required revision:** in D3 and task 2.2, specify the non-consuming matcher
     `pathPrefixTest("connectors" / "completion")` as the gate, keeping `ConnectorCompletionRoutes` unchanged. The
     alternative is to state that the route class's inner paths are changed to be relative, but that contradicts
     "code is unchanged" and touches the `CompletionTokenNoLogSinkSpec` surface. The first option is the narrow one.
   - Add one line to D3 saying the gate does not consume the path, so a later reader does not "simplify" it back.

### Non-blocking notes

- With `pathPrefixTest`, the round-1 note still applies: a string prefix also admits `/api/connectors/completionX`.
  That case is harmless, because the inner `path` rejects and the request falls through.
- D4's "stale cookie + invalid token -> byte-identical to the no-cookie refusal" is a good test. Make it compare
  status and body against an actual no-cookie request in the same spec, not against a hard-coded literal.
- Task 2.3's "verify by grep" should name the grep: no `inside \`authDirectives.optionalAuthenticate\`` text left in
  `ConnectorCompletionRoutes.scala`, and the l.37-38 scaladoc should no longer say "passes through to
  `authenticate`" without also mentioning `optionalAuthenticate`.
