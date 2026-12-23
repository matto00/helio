## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed: ticket.md, proposal.md, design.md, tasks.md, specs/{feature-flags,google-sheets-feature-flag,connector-brands}/spec.md,
skeptic-design-1.md, skeptic-design-2.md and the driver brief (p2216.txt), against the tree at HEAD
81bce1272faa2d648ce0387bcb8d55b66ef457e1 (the planning artifacts are untracked; there is no code change yet).

### What I verified (with evidence)

**Round-2 change requests, checked against the artifacts and the tree, not against the mapping table:**

- **CR-A (defaults one layer above the assembler): resolved.** D2 "No default for the assembler" now says outright that
  `AuthService`/`MfaService`/`BetaAccessRoutes` may default the resolver. It makes the guard a payload-consistency route spec
  (Sheets on for owner only, through `ApiRoutes`) that checks register, login, MFA verify and beta redeem against `/me`. The
  D10 mutation list has the matching item ("give AuthService/BetaAccessRoutes/MfaService a default resolver at one production
  site"), and task 1.2a covers it. I confirmed the four assembler sites: `ApiRoutesCoreWiring.scala:249`, `BetaAccessRoutes.scala:39`,
  `AuthService.scala:73`, `MfaService.scala:36`. MFA verify can be reached in a route harness: `MfaService` is wired in
  `ApiRoutesCoreWiring.scala:261` when `mfaRepo` is present, and `LoginLockoutRoutesSupport`/`LoginLockoutRoutesSpec` already
  drive the MFA routes. So the hedge "(if reachable)" can be dropped (see notes).
- **CR-B (`FEATURE_OFF` contract): resolved.** `schemas/auth/auth-error-response.schema.json` does have a closed `code` enum
  (17 codes, no `FEATURE_OFF`). D4 "Contract" and task 6.1 add the code to the enum and the description, and validate the
  `sheets-feature-off.json` fixture against the schema. The D10 mutation "drop FEATURE_OFF from the enum" fails that validation.
- **Round-2 notes taken:** D4 now uses `AuthRefused(AuthRefusal(kind, "FEATURE_OFF", message))` with a new 403 kind. D10
  mocks at the axios layer. D9 requires a reload after `setUserTierForTest`. D4 says `FEATURE_OFF` is checked before
  `SESSION_REQUIRED`. D4 covers editing an existing Sheets source. D2 "Proof that `Main` passes the real resolver" covers
  the last note with the e2e owner step (on the real `Main` with the override). That step can pass only if `Main` wires the
  override-bearing instance.

**Round-1 requests remain resolved (spot-checked against the tree):**

- `GoogleSheetsOAuthRoutes.callback` (lines 80-97) has the shape D4.2/D6 describe. The `503` comes first when there is no
  origin or `!service.available`; `sessionRedirectIdentity` then yields `SignedIn(user: AuthenticatedUser)` with no tier, so the
  caller's-tier lookup in D3 is needed and is planned. `unavailable` is already an existing redirect status (line 87).
- Start (lines 37-48) checks `SESSION_REQUIRED` first today. D4 reverses that order on purpose and pins it.
- `scripts/e2e-backend.sh:70` is the single launch line, `lane-start` is at :93, and CI reaches `start` through
  `.github/actions/e2e-setup/action.yml:65`. D9's one edit covers every path, as claimed.
- `setUserTierForTest(userId, "beta" | "owner")` exists at `e2e/support/historySeed.ts:66`.
- `GET /api/connector-brands` serves `ConnectorBrandRegistry.all.map(ConnectorBrandResponse.fromDomain)`
  (`ConnectorRoutes.scala:30`). The wire type is the separate `ConnectorBrandResponse` (`jsonFormat8`), so adding
  `feature: Option[FeatureFlag]` to the domain `ConnectorBrand` does not leak onto the wire. D8's single filter point is
  `ConnectorBrandRegistry.visible`, which replaces `.all` at that one call site. `ConnectorEntityService` already holds
  `brands` and applies `ConnectorBrandRules` at create (:62) and update (:131), which are D4.3's refusal points.

**Fresh checks on the artifacts' own merits:**

- **Ticket "Done when" items, each traced:** config object with name, description and tiers (D1, 2.1); the existing tiers
  (D1); a one-line toggle (D1); the backend decides and refuses (D3, D4, 2.5-2.7); plain on/off on the user, with no
  client-side rules (D7, 2.3, 3.1); MCP gets the same refusal (D10, 4.1); Sheets off for all and tile hidden (D1, D7, D8,
  3.2, 1.7); how-to naming which lines to change, plus delete-when-live (D12, 6.4); tests for on, off and one group (D10,
  1.2-1.7).
- **Agent notes and driver "settle in design" items, each with a findable decision:** whose tier decides (D3: the caller's
  for own-work routes, the connector owner's for every read, which matches `accessTokenFor(connector.ownerId, ...)`);
  existing source (D5); env override yes, documented in helio-env-vars (D2, 6.3); on-but-setup-missing (D2, plus the
  recorded and warned `HELIO_APP_URL` deviation D2a); frontend missing = off (D7, missing-key test); contracts in schemas/
  and helio-api-contract (6.1, 6.2); the deploy-workflow change listed plainly with flag-off safety (D11).
- **Driver premise corrected with evidence:** Sheets is a brand, not a connector type. The tiles come from
  `/connector-brands` (HEL-2181), so the brand list is the one filter point. This is consistent with the tree.
- **Seam test** (driver requirement): normalised real `/me` and brand bodies, compared byte for byte on the server side
  and fed through axios -> `authService` -> slice -> `useFeature` on the client. It covers off, on for all and owner-only.
  For MCP, the design states that MCP decides nothing and gives it the off fixture plus the existing success tests. That
  is a stated and defensible reading of "through helio-mcp".
- **No placeholders:** no TODO, TBD or "figure out later" in design.md or tasks.md. No migration is needed and none is
  planned. **Scope:** nothing beyond the ticket. Percentage rollouts, per-user flags, an admin UI and new tiers are all
  excluded.
- **Internal consistency:** proposal, design, tasks and the spec deltas agree. One small gap is noted below.

### Verdict: CONFIRM

Both round-2 change requests are actually resolved in the artifacts, not just reworded. Every round-1 resolution I
spot-checked still holds against the tree. The design is specific enough to implement without guessing.

### Non-blocking notes

- D2 / task 1.2a: drop "MFA verify (if reachable)". It can be reached (`LoginLockoutRoutesSupport` already builds an MFA
  route harness), and D10's `MfaService` mutation is caught only if MFA verify is in the payload-consistency spec. Make
  that case required.
- `specs/google-sheets-feature-flag/spec.md` "Sheets routes refused while off" says the callback "SHALL redirect ...
  `googleSheets=unavailable`" unconditionally. D4.2/D6 say it answers `503 GOOGLE_SHEETS_UNAVAILABLE` when there is no app
  origin or the service is unavailable. Add that clause to the spec so the archived spec matches the behaviour and the
  route spec's no-origin case.
- D3/D4: the callback, start and status routes, and `ConnectorEntityService` all need a tier lookup by user id, because
  `AuthenticatedUser` and `RedirectIdentity.SignedIn` carry no tier. Prefer one small shared helper (resolver plus user
  lookup -> `Boolean`) over four ad-hoc lookups, and say in the PR where it lives.
- Owner-tier e2e users (D9) may change other tier-dependent behaviour in the hel514 specs, such as limits. If a hel514
  expectation moves, that is a finding to explain, not a fixture to edit.

### Follow-ups for triage (raise only; not filed)

- None.
