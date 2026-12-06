# HEL-1857: Bind OAuth state to the browser (login CSRF) and add PKCE

## Description

Found in the Nov 24 pre-release security review.

### Why

* `state` is a global DB row (`infrastructure/persistence/auth/OAuthStateRepository.scala`, `issue` /
  `validateAndConsume`). The callback only checks the row exists (`api/routes/auth/OAuthRoutes.scala`,
  `handleCallback`), and the SPA forwards any `code`/`state` from its URL (`OAuthCallbackPage.tsx`).
* An attacker can start a flow, stop before the callback, and send a victim the callback link. The victim is
  signed into the attacker's account, so their uploads, connectors and MCP connections land there.

(Line citations in the original ticket predate HEL-1856/HEL-1861/HEL-499 and were re-derived from main at
17e458bdb; see `.concertino/runs/HEL-1857/evidence/premise-validation.md`.)

## Acceptance criteria

- [ ] Issuing `state` also sets a short-lived HttpOnly, Secure cookie (or stores its hash); the callback rejects a
  `state` that doesn't match.
- [ ] The Google leg uses PKCE (S256).
- [ ] A route or e2e test shows a callback from a different browser is refused.

## Folded scope (owner ruling 2026-12-06, two one-line nits from HEL-1990)

- [ ] `backend/src/main/scala/com/helio/services/auth/LoginThrottle.scala` (`lockoutMessage` doc comment, ~line 92)
  says a cross-origin browser cannot read `Retry-After`; HEL-1990 (9004b57f4) exposed it through CORS. Correct the
  comment.
- [ ] `backend/src/test/scala/com/helio/testsupport/CorsExposeApiBase.scala` (`newRoutes`, ~line 93) defaults
  `rateLimitConfig` to `RateLimitConfig.fromEnv()`, so an exported `RATE_LIMIT_REQUESTS_PER_WINDOW` of 3 or less
  makes two request-count checks ambiguous. Pin an explicit `RateLimitConfig(120, 60)` and keep those specs green.

## Constraints carried from the driver

- Keep HEL-1856's refusals (403 `GOOGLE_EMAIL_UNVERIFIED`, the 409 link refusals) and their frontend messages, and
  HEL-1861's redaction guard, intact.
- The binding cookie must work in prod, which is cross-site (frontend on Firebase Hosting, backend on Cloud Run,
  no proxy). State the SameSite choice for the Google redirect round trip and prove it.
- Avoid HEL-1858's files (`ApiTokenRoutes`, `McpRefreshFamilyRoutes`, `api/ApiRoutesTree.scala`,
  `RequestValidation`, `ConnectMcpPage.tsx`, helio-mcp) and HEL-1987's source-read-limit files.
