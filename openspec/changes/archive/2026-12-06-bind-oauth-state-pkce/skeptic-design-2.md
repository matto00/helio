## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 17e458bdb04f9cb1b3ab0cf402c59e23c2f60bf6. The planning artifacts are untracked in the change dir.

### What I verified (with evidence)

- Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=bug/bind-oauth-state-browser-pkce/hel-1857`.
- **Round-1 CR 1 (HEL-1861 guard): resolved.**
  - `CapabilityTokenNoLogSinkSpec.scala:161-162` forces `/api/auth/google/callback?code=...&state=<canary>%00`.
  - `:180-187` assert one handler line per forced path, plus the OAuth callback line explicitly.
  - D9 and task 2.7 give that request a well-formed binding cookie, so the NUL state still reaches the DELETE. They
    also add the nonce to `canaries`, forbid a local `handleExceptions`, and keep the assertions unchanged.
  - The slick DEBUG exemption (`slickExempt = Set(oauthState)`) is unaffected: the nonce never reaches SQL, only its
    hash does.
  - The rule is promoted to standing constraint C1.
- **Round-1 CR 2 (scope of the cookie clear): resolved.** D5, the spec requirement, the scenario and task 1.3 now list
  only the outcomes the route completes itself. `OAuthRoutes.scala` has exactly these completions: the 400s at
  :134-139, 200 plus session cookie at :158, MFA at :162, the refusal status at :165, 502 at :166 and 500 at :171.
  The design exempts escapes to `TopLevelErrorHandlers`.
- **Round-1 CR 3 (probe rigour): resolved as written**, items (a) to (f) are in D4 and task 4.2. The probe is still
  Chromium-only, though, and that hides a real failure mode (CR 1 below).
- **Round-1 CR 4 (both rolling-deploy directions): resolved.**
  - D7 covers both directions: an old row on a new instance gets `400`, and a new state on an old instance gets
    `invalid_grant`, which `isUpstreamOAuthError` (:166) turns into `502`.
  - It states the window in which the binding is not enforced, and D6 names the user-visible effect.
  - The nullable columns do not affect the old INSERT.
- **Round-1 CR 5 (red-first honesty): mostly resolved.**
  - Assertion-red tests are in 1.1 and 1.2. Compile-red tests are in 1.3 and 1.4, each in its own file.
  - The 4.1 mutation "consume by state alone then compare binding" was added.
  - One residual is a non-blocking note below.
- **Folded nits: correctly scoped** (re-checked in round 1). The `RATE_LIMIT_REQUESTS_PER_WINDOW=3` run in 2.9 is a
  good negative check.
- **HEL-1856:** the design changes the 403/409 branch only by adding the cookie clear. Intact.
- **User-visible changes:** D6 names the generic "Google sign-in failed" message for a different browser, the earlier
  of two tabs, and the cutover. The CR 1 regression below is not named.
- **New issue: the SameSite/partitioning analysis.** Code facts:
  - The kickoff is a top-level navigation (`LoginPage.tsx:66` and `RegisterPage.tsx:95`, both
    `window.location.href = ${API_BASE_URL}/api/auth/google`).
  - The callback is an XHR from the SPA (`authService.ts:70`, `httpClient` `withCredentials`).
  - `helio_session` is set on that XHR's response (`OAuthRoutes.scala:158`, and likewise for password login).
  - So the binding cookie is created while the **backend** is the top-level site, and `helio_session` is created while
    the **SPA** is the top-level site.

### Verdict: REFUTE

### Change Requests

1. **D4's cross-site claim is not proven, and the Risk "no new failure class ... same position as `helio_session`" is
   wrong in mechanism.**
   - **The mechanism.** Browsers that partition third-party cookies by top-level site keep a cookie in the jar of the
     site where it was created. Firefox's Total Cookie Protection is on by default. Under it, a cookie set on the
     kickoff's top-level navigation response goes into the backend's first-party jar. The SPA's later cross-site XHR
     to the backend reads the (SPA-site, backend) partition. The `SameSite=None; Secure` binding cookie is therefore
     never sent, and every Google sign-in from such a browser is refused.
   - **Why `helio_session` is unaffected.** It is created inside the SPA's partition, from an XHR response, so it
     keeps working there. This is a new failure class. It applies only when prod really is cross-site, as the ticket
     says: frontend on `helioapp.dev`, API at `VITE_API_BASE_URL`, a secret. If that value is `api.helioapp.dev`, the
     flow is same-site and the issue is moot, but the design asserts cross-site.
   - **Why the probe misses it.** Task 4.2's probe is Chromium-only, and Chromium does not partition unpartitioned
     cookies by default. The probe would pass while Firefox sign-in is broken.
   - **What I could not check.** I could not reproduce this here: no Firefox build is installed under
     `~/.cache/ms-playwright`, and installing one writes into `~`, which needs owner approval. The conclusion rests on
     documented TCP semantics plus the code facts above. It is not an observed failure, so it must be settled by
     evidence, not by argument.
   - **Required.** Revise D4, Risks and task 4.2 to do one of the following:
     - (a) **Move the binding into the SPA's context.** Either the SPA starts the flow with a credentialed XHR that
       sets the cookie and returns the Google URL, which puts the binding cookie in the same partition as
       `helio_session`, or it uses an SPA-held nonce (for example in `sessionStorage`), sent with the callback XHR,
       with only its hash stored in the row. Either way this is a named frontend change. Proposal Impact, task 3.1 and
       the user-visible notes must then be updated.
     - (b) **Keep the top-level cookie** and extend the 4.2 probe to Firefox (TCP default) and WebKit through
       Playwright. Installing those browsers needs owner approval, so that is an escalation. A Firefox "not sent"
       result is a finding under C2, not a skip.
     - (c) **Establish with owner-provided evidence** that prod's API origin is same-site with `helioapp.dev`, and
       restate D4 accordingly. This contradicts the driver's premise, so it is an escalation, not a unilateral
       restatement.
   - In every case, correct the Risks bullet: the binding cookie is not in the same position as `helio_session`.

### Non-blocking notes

- **Task 1.1's "no token exchange" assertion.** If 1.1's file overrides `exchangeCodeForTokenImpl(code: String)` to
  observe calls, that file stops compiling at 2.5, and 2.6 edits it after its red run. Observe the exchange only
  through `GoogleOAuthRoutesSupport` (`:154`, updated in 2.6), or state that the only post-red edit to 1.1's file is
  that signature line.
- D7 is placed after D9/D10 numbering-wise (D8 after D10). This is cosmetic.
- The Slick DEBUG residual (the verifier bound in the INSERT) is still correctly disclosed. Keep the PR mention.
