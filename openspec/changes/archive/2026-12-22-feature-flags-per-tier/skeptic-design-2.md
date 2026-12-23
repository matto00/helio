## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed: ticket.md, proposal.md, design.md (incl. "Design gate round 1 -> where each change request is answered"),
tasks.md, specs/{feature-flags,google-sheets-feature-flag,connector-brands}/spec.md, skeptic-design-1.md and the driver
brief (p2216.txt), against the tree at HEAD 81bce1272faa2d648ce0387bcb8d55b66ef457e1 (planning artifacts untracked; no
code change yet).

### What I verified (with evidence)

**Round-1 change requests, checked against the tree, not the mapping table:**

- **CR1 (gate inside the factory): resolved.** `GoogleSheetsTokenWiring.build` (`services/googlesheets/GoogleSheetsTokenWiring.scala:16-21`)
  is the factory `Main.scala:227` uses, and the only spec that builds a token wiring uses it (`GoogleSheetsSourceFlowSpec.scala:120`).
  D3 now builds the gate inside `build` with two required parameters and forbids an ungated public path. The gate has a working
  failure channel: `RestConnectorResolver.oauthToken` passes the `Left(String)` of `accessTokenFor(connector.ownerId, ...)` through as
  the read error, which is the same channel `GoogleSheetsConnectorTokenSource` already uses for curated messages, so D5's message
  fits without new plumbing.
- **CR2 (existing specs; assembler no default): first half resolved (D2b lists the specs; set-up only, no expectation change).
  Second half literally resolved but not effectively — see CR-A.** The four `new UserResponseAssembler(` sites are confirmed
  (`ApiRoutesCoreWiring.scala:249`, `BetaAccessRoutes.scala:39`, `AuthService.scala:73`, `MfaService.scala:36`). Three of them sit
  INSIDE classes whose constructors use defaulted parameters for every optional collaborator (`AuthService.scala:37-68`,
  9 test construction sites; `BetaAccessRoutes.scala:26-32`; MfaService similarly). The design says nothing about those outer
  constructors.
- **CR3 (seam test): resolved.** `/me` fixtures are normalised bodies; the frontend path goes through `authService` -> slice ->
  `useFeature`; a dedicated missing-key test catches "missing defaults to on". One imprecision: `httpClient` is axios
  (`frontend/src/services/httpClient.ts:12`), so "a mocked `fetch`" will not intercept it (see notes).
- **CR4 (stored Sheets connector under REST API): resolved.** `brandOfConnector` has exactly one production caller
  (`ConnectorSelectField.tsx:97`), so changing it to "no brand" for an unresolvable oauth2/branded connector is contained; D7a,
  a spec scenario and task 1.5/3.4 cover it.
- **CR5 (e2e): resolved.** `scripts/e2e-backend.sh` `lane-start` calls `start` (line 112), and `start` is the one launch line
  (line 70), so one edit covers CI, e2e-slow and lanes. `GOOGLE_CLIENT_ID`/`SECRET` are `requireEnv` at boot (`Main.scala:134-135`),
  so readiness can only miss the redirect URI, which e2e-backend.sh will set. `setUserTierForTest` exists
  (`e2e/support/historySeed.ts:66`) and tier promotion never demotes (`UserRepository.updateReturningGoogleUser`), so an owner
  e2e user stays owner. A required off-case browser spec is named. The lane procedure is written down (spec headers + docs).
- **CR6 (`HELIO_APP_URL` carve-out): resolved.** D2a records the deviation and reason, requires one WARN, a wiring test, docs.
  With redirect URI set and `HELIO_APP_URL` blank, `GoogleSheetsWiring` still yields no config, so Connect gets today's `503`
  (`GoogleSheetsOAuthRoutes.scala:31,46,96`) — consistent with D2a/D6.
- **CR7 (deploy paths): resolved.** `infra/deploy-backend.sh:127` uses `--set-env-vars`; `cd-backend.yml:105` uses
  `--update-env-vars` and sets `HELIO_APP_URL`. D11 adds the redirect URI to both and documents the override's survival/wipe.
- **CR8 (callback vs 403): resolved.** D6 excludes the callback; D4.2 states redirect `unavailable` with an origin and the existing
  `503` without one, which matches the current callback structure (`GoogleSheetsOAuthRoutes.scala:80-97`).

**Fresh checks on the artifacts' own merits:**

- Ticket ACs each map to a decision and task: config object (D1, 2.1), tiers (D1), one-line toggle (D1), backend decides/refuses
  (D3, D4, 2.5-2.7), plain on/off on the user (D7, 2.3), MCP same refusal (D10, 4.1), Sheets off + tile hidden (D1, D7, D8, 1.7),
  how-to incl. delete-when-live (D12, 6.4), tests on/off/one-group (D10, 1.2-1.7). Agent notes: background/shared (D3), existing
  source (D5), env override (D2), restore redirect URI (D11), filter in one place (D8, with the correct brands-not-types premise
  fix), setup-missing (D2), frontend missing = off (D7). No scope drift beyond the ticket.
- No migration is needed; none planned. Correct.
- **Contract gap found:** `schemas/auth/auth-error-response.schema.json` has `code` as a closed `enum` with
  `additionalProperties: false`, and `AuthErrorSeamSpec`/`EmailVerificationSeamSpec`/`PasswordResetSeamSpec` validate coded
  refusals against it. The design emits `FEATURE_OFF` as an `AuthErrorResponse` body (D4) but no task adds `FEATURE_OFF` to that
  enum or validates `sheets-feature-off.json` against the schema (see CR-B).
- D4's "`ServiceError.AuthRefused(AuthErrorResponse(message, "FEATURE_OFF"))`" names the wrong type: `AuthRefused` takes
  `AuthRefusal(kind, code, message)` (`services/auth/AuthRefusal.scala:13`), and the status comes from `AuthRefusalKind`
  (`ServiceResponse.scala:115-118`: `Unverified -> 403`, `Conflict -> 409`). Non-blocking; see notes.
- `UserResponse` has no user schema to extend (`schemas/auth/` holds only standalone pieces such as `user-email-verification`), so a
  standalone `user-features.schema.json` is consistent with the repo.

### Verdict: REFUTE

Two narrow, cheap revisions. Everything else is sound and the round-1 requests are genuinely answered.

### Change Requests

1. **CR-A — close the "no default" one layer up, or test it (D2 "No default for the assembler", task 2.3).** The assembler's
   resolver having no default does not stop login/register/Google sign-in/MFA verify/beta redeem from answering a different
   `features` than `/me`: `AuthService` (`AuthService.scala:37-68`), `MfaService` and `BetaAccessRoutes` (`BetaAccessRoutes.scala:26-32`)
   all use defaulted constructor parameters for optional collaborators, and `AuthService` alone has 9 test construction sites, so the
   predictable implementation is `resolver: FeatureFlagResolver = FeatureFlagResolver.default` on those classes, and a production
   site that forgets to pass it still compiles (for example under the e2e override, login would say Sheets off while `/me` says on).
   Revise D2 and task 2.3 to say either (a) `AuthService`, `MfaService` and `BetaAccessRoutes` take the resolver with no default too,
   or (b) if a default is kept there, a route spec drives a non-default resolver (e.g. Sheets on for owner) through `ApiRoutes` and
   asserts the `features` of the register, login and beta-redeem (and MFA verify, if cheap) bodies equal `/me`'s; name it in D10's
   mutation list ("pass the default resolver to AuthService" -> that spec fails).
2. **CR-B — plan the `FEATURE_OFF` contract delta (D4, D12, tasks 6.x, D10).** `schemas/auth/auth-error-response.schema.json` is
   a closed enum of codes with `additionalProperties: false`; `FEATURE_OFF` is not in it. Add a task: put `FEATURE_OFF` in that
   enum and its description (naming the Sheets routes and connector/source create refusals and their `403`), and validate the
   `sheets-feature-off.json` seam fixture against that schema (as `AuthErrorSeamSpec` does for `shared-test-fixtures/auth-errors`),
   so the contract and the wire cannot disagree. If the design prefers a separate schema for feature refusals, say which and why.

### Non-blocking notes

- D4: the refusal type is `ServiceError.AuthRefused(AuthRefusal(kind, "FEATURE_OFF", message))`. Reusing `AuthRefusalKind.Unverified`
  for the 403 would work but mislabels it; a new kind (e.g. `Forbidden`) mapped to `403` in `authRefusalStatus` is cleaner. Fix the
  sentence so the executor does not hunt for a constructor that does not exist.
- D10 seam: `httpClient` is an axios instance, so mock at the axios layer (an adapter on `httpClient`, or `jest.mock` of
  `services/httpClient` returning `{data: fixture}` as `askService.test.ts` does), not `fetch`. The intent (real
  `authService` -> thunk -> slice -> `useFeature`, never a store write) is clear and unchanged.
- D9: the hel514/hel2181 specs call `registerAndLogin` before any tier change, so the page's first `/me` already says Sheets off.
  After `setUserTierForTest(..., "owner")` they must reload (or refetch `/me` and the brand list) before expecting the tile, as the
  new hel2216 spec does. Worth one sentence in D9 so the executor does not chase a "missing tile" ghost.
- D2: `ApiRoutes`' resolver has a default; nothing tests that `Main` actually passes its `FeatureFlagWiring` instance. A wrong
  `Main` would silently ignore the override and readiness (failing safe for Sheets, but breaking the "off in prod without a
  release" promise in the other direction only if someone turns a flag on via the config object... it would still work; the
  override is what would be lost). Consider no default at `ApiRoutes` or an explicit named argument in `Main` that review can see.
- D4.1 ordering: the start route already refuses a PAT with `SESSION_REQUIRED` before anything else. State whether `FEATURE_OFF`
  is checked before or after that, so the route specs pin one order.
- Source update of an existing Sheets source (tab/range edit) while off is not listed in D4; it will fail its read through the
  gated token source with the D5 message, which is acceptable, but a sentence avoids an evaluator question.

### Follow-ups for triage (raise only; not filed)

- None.
