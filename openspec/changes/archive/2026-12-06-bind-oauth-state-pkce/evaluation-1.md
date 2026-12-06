## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: `c7ca28c33460a3ee6161ab6b668160c480154fb3` (commits ec894925b, 3f50b33fa, c7ca28c33). Diff base resolved live:
`17e458bdb04f9cb1b3ab0cf402c59e23c2f60bf6`.

### Phase 1: Spec Review — PASS

- AC1 (HttpOnly cookie, hash stored, mismatched state refused): `OAuthBindingCookie` + `oauth_states.binding_hash`
  (SHA-256 of the nonce), with the binding inside the single `DELETE ... RETURNING code_verifier` predicate. Met.
- AC2 (PKCE S256): `code_challenge`/`code_challenge_method=S256` on both kickoffs; `code_verifier` on the real exchange
  (`GoogleOAuthTokenExchangeSpec` observes the posted form on a local stub server). Met.
- AC3 (callback from a different browser refused): `GoogleOAuthBindingRoutesSpec` (no cookie, other start's cookie,
  legacy kickoff's cookie: 400, no exchange, no session, legitimate state still usable). Also reproduced live at :7289
  (start with credentials, then the callback with `credentials: 'omit'` -> `400 Invalid or missing OAuth state parameter`).
- Folded nits: `LoginThrottle.lockoutMessage` comment corrected; `CorsExposeApiBase.newRoutes` pinned to
  `RateLimitConfig(120, 60)`. See Change Request 1 for the sibling spec.
- All tasks checked and match the code. No HEL-1858 or HEL-1987 file touched. Contract schema added, schema-drift
  check green (171 checked).
- C1 honored: `CapabilityTokenNoLogSinkSpec`'s assertions are byte-for-byte unchanged; the diff only adds the binding
  nonce to `canaries` and a well-formed `helio_oauth_binding` cookie to the forced NUL-state callback; no callback-local
  `handleExceptions` (the callback only wraps `setCookie(clear)`). The spec passes in the full suite (shard 6).
- C2 honored: `evidence/samesite-probe-output.txt` is a real Chromium 140 run: a `Set-Cookie` on a credentialed
  cross-site fetch response stored only the `None; Secure` cookie, which was then sent on the cross-site sub-path
  callback (server-side positive control records the raw `Cookie` header), not on `/other-path`, and the `Lax` control
  was stored and sent only same-site. The probe's attribute string matches the route test's assertions. The script
  in the change dir is identical to `.concertino/runs/HEL-1857/evidence/samesite-probe.cjs`.
- HEL-1856 refusals intact: `GoogleOAuthRefusalRoutesSpec`, `AuthErrorSeamSpec`, `RegisterGoogleHintRoutesSpec` green
  (they now go through the binding via `googleCallback`); `OAuthCallbackPage`/`authErrorCodes` untouched; the PKCE spec
  additionally asserts 403/409 still clear the cookie.
- Minor artifact drift (non-blocking): the `tokenEndpoint` hook is listed in files-modified.md but not in design.md.

### Phase 2: Code Review — FAIL

Gates (run by me, in WORKTREE_PATH, at the reviewed HEAD):
- `npm run lint` exit 0; `npm run format:check` clean; `npm run typecheck` clean; `npm run check:schemas` in sync.
- `npm test`: root 127 suites / 1288 tests passed; frontend 1103 suites / 11414 tests passed.
- `npm --prefix frontend run build`: success.
- `sbt testFull`, full suite in 8 shards (`HELIO_TEST_SHARD_INDEX=0..7`, `HELIO_TEST_SHARD_COUNT=8`): 0 failed,
  0 aborted in every shard. Canceled tests are all env-gated measurement specs, none touched by this diff:
  `LoginTimingMeasurementSpec` (shard 4, gated on `HELIO_LOGIN_TIMING=1`, from HEL-499), `OutputFilteredMetricMeasurementSpec`,
  `SqlReadHeapSpec` x2, a 192 MB heap measurement and three `HELIO_MEASURE=1` report-only tests.
- **The executor's unidentified "canceled 1" in the services shard is `LoginTimingMeasurementSpec`** (it lives in
  `com.helio.services.auth`; `assume(enabled, "set HELIO_LOGIN_TIMING=1 ...")` at line 62). It is opt-in measurement,
  pre-existing, unrelated to this change, and does not matter.
- `RATE_LIMIT_REQUESTS_PER_WINDOW=3 sbt "testOnly com.helio.api.ApiRoutesCorsExpose*"`: 13 passed,
  1 failed: `ApiRoutesCorsExposeRunGuardSpec` "...at exactly its budget + 1 (dry runs count, admit no row)". Reproduced.

Point-by-point on the orchestrator's questions:

- **`tokenEndpoint` hook (OAuthRoutes.scala:55):** a `protected def` returning a constant; nothing derived from the
  request reaches it, and only a subclass in code can change it. It cannot be steered by request input. Acceptable.
- **MFA assertion narrowed (GoogleOAuthRoutesCallbackSpec.scala:242-243):** sound in substance. The callback now
  legitimately emits the clearing `helio_oauth_binding` Set-Cookie on every response (D5), and `helio_session` is the only
  session cookie (`SessionCookies.Name`, CookieConfig.scala:36/46), so "no session issued before MFA" is still asserted.
  But the test is still named "...with no Set-Cookie, instead of a session" (line 192), which is now false (CR 3).
- **`GoogleOAuthRoutesSupport` `override val Get` (GoogleOAuthRoutesSupport.scala:301-320):** it does not hide a
  regression of the binding itself: the binding specs build their cookies explicitly and never call
  `extractStateFromLocation`, mutations M1/M2/M3 turned them red, and a legacy kickoff that stopped setting the cookie
  would turn the legacy specs red. It does, however, make two old specs' meaning depend on test order: `boundNonce` is a
  trait-level `var` that is never reset, so "return 400 when state is invalid (forged / never issued)"
  (GoogleOAuthRoutesSpec.scala:113) reaches the DB lookup with a stale cookie when it runs after the access_denied tests,
  but short-circuits on "no cookie" (never reaching the lookup it is named for) when run alone or reordered. Both paths
  answer 400, so the test passes either way and silently changes what it proves (CR 2).
- **`ApiRoutesCorsExposeRunGuardSpec` and the folded nit (explicit decision):** literally **outside** the nit: the owner
  named `CorsExposeApiBase.newRoutes` and its "two request-count checks", and this spec does not use that base
  (`DraftSaveApiFixture` -> `TwoUserRlsApiFixture.rateLimitConfig = RateLimitConfig.fromEnv()`, line 111). It is also
  **not** a fix-in-PR rule 1 item (not a lint, scan or file-length finding, and not caused by this PR). But it is the same
  defect class in a sibling HEL-1990 spec ("rows 7 and 8"), found while doing the nit, and fixing it is one line through
  an existing `protected def` hook, so CONTRIBUTING.md Follow-ups **rule 2** (1-2 rounds goes in the current PR, "especially on
  the same code") puts it in this PR rather than a follow-up (CR 1).

Other checks:
- Canonical code-quality [mechanical] rules: no inline FQNs found in the diff; no file created or grown past ~400 lines
  (largest touched: `AuthService.scala` 353, unchanged; `OAuthRoutes.scala` 235; `GoogleOAuthRoutesSupport.scala` 225).
- Security: nonce and verifier are 256-bit `SecureRandom`; only the nonce hash is stored; wrong binding deletes nothing
  (no third-party burn of the victim's state); `IssuedOAuthState.toString` redacts; `no-store` on both kickoffs; the
  frontend accepts only an `https://accounts.google.com/` URL from start, so a tampered body cannot redirect elsewhere.
- Error handling: missing state or cookie short-circuits without a DB call; exceptions still reach
  `TopLevelErrorHandlers` (HEL-1861 path preserved).
- Frontend: `useGoogleSignIn` is a clean extraction shared by Login/Register; in-flight ref + `pageshow` reset; the
  401 exemption is narrowly scoped. Tests cover start, the 401/500/network/malformed fallbacks, the pending guard and
  the bfcache reset, each with a recorded mutation.

### Phase 3: UI Review — PASS

Servers started with `start-servers.sh` on the lane DB (`PASS servers`) and stopped with `stop-servers.sh`.
Confirmed page on port 7289, no open dialog, before each check.
- /login and /register render; the Google button keeps its accessible name ("G Continue with Google") and is a native
  `<button>` (keyboard operable).
- Live start: `POST /api/auth/google/start` with the CSRF header -> 200, `Cache-Control: no-store`, consent URL on
  `accounts.google.com` with `code_challenge_method=S256`, a 43-char challenge and a state; binding cookie not visible to
  `document.cookie` (HttpOnly). (The shared browser holds another lane's `helio_session` for localhost, so a start
  without the header is 403: the CSRF rule working as designed.) I did not click through to Google (no external call).
- Refused callback: `/auth/callback?code=x&state=forged-state` lands on `/login?error=oauth_failed` showing "Google
  sign-in failed". Console shows only the expected resource-load lines (400 callback, the signed-out 401 `/auth/me`);
  no JS exceptions.
- Pending/disabled style (rendered by setting `disabled` on the button, since a real click navigates to Google):
  opacity 1 -> 0.55, `cursor: not-allowed`, in both themes. It reuses the existing `.auth-secondary-btn:disabled` rule
  (DESIGN.md section 5 secondary recipe, same treatment as `.auth-submit:disabled`); the hover fill is already gated by
  `@media (hover: hover)` and `:not(:disabled)`. No new token or style. [mechanical] rules satisfied; visual judgment
  is the skeptic's.
- Breakpoints: 1440 (light, /register), 768 (no horizontal overflow), 375 (dark, /login): no layout breakage.
- Evidence (written directly to the durable run evidence dir):
  `/home/matt/Development/helio/.concertino/runs/HEL-1857/evidence/eval1-login-dark-google-disabled.png`,
  `/home/matt/Development/helio/.concertino/runs/HEL-1857/evidence/eval1-register-light-1440-google-disabled.png`.

### Overall: FAIL

### Change Requests

1. `backend/src/test/scala/com/helio/api/ApiRoutesCorsExposeRunGuardSpec.scala`: add
   `override protected def rateLimitConfig: RateLimitConfig = RateLimitConfig(120, 60)` (import
   `com.helio.services.ratelimit.RateLimitConfig` at the top), with a one-line reason matching `CorsExposeApiBase`'s. Verify
   with `RATE_LIMIT_REQUESTS_PER_WINDOW=3` exported that all six `ApiRoutesCorsExpose*` specs pass (today: 13/14, this
   spec's row-7 test fails because the general `/api` limiter refuses request 4 before the run guard). Basis:
   CONTRIBUTING.md Follow-ups rule 2 (one round, same code), not the fix-in-PR rule 1.
2. `backend/src/test/scala/com/helio/api/routes/auth/GoogleOAuthRoutesSupport.scala`: make the implicit cookie
   order-independent. Reset `boundNonce = ""` at the start of every test (e.g. in `cleanDb()`, which each callback test
   already calls first), and give "return 400 when state is invalid (forged / never issued)"
   (GoogleOAuthRoutesSpec.scala:113) an explicit well-formed cookie (e.g. from a fresh legacy kickoff read through
   `extractStateFromLocation`) so it always reaches the state lookup it is named for. Keep "return 400 when state is
   missing" as is. Confirm by running GoogleOAuthRoutesSpec's forged-state test alone (`testOnly ... -- -z "forged"`).
3. `backend/src/test/scala/com/helio/api/routes/auth/GoogleOAuthRoutesCallbackSpec.scala:192`: rename the test so it no
   longer says "with no Set-Cookie" (e.g. "...with no session cookie, instead of a session"). Optionally tighten line 243
   to assert the only Set-Cookie names are exactly `helio_oauth_binding` (the clear), which is stronger than "not
   helio_session" and still true.

### Non-blocking Suggestions

- `GoogleOAuthStartSeamSpec.scala`: the class Scaladoc and `info("measured HEAD status for a signed-out start: ...")`
  describe the red run at 17e458bdb; at this HEAD the line prints 200 under a "HEAD status" label. Reword so the 401
  fact is attributed to the pre-change tree (it is recorded in `evidence/red-1-assertion-red.txt`).
- `GoogleOAuthTokenExchangeSpec.scala`: `null.asInstanceOf[AuthService]` is an untyped escape hatch; a one-line comment
  saying the exchange never touches the service would document it.
- `CapabilityTokenNoLogSinkSpec.scala:165`: use `OAuthBindingCookie.Name` instead of the literal (assertions untouched).
- design.md: mention the `tokenEndpoint` test hook so the planning artifacts list it.
