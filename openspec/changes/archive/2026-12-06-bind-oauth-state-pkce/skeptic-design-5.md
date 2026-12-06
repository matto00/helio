## Skeptic Report — design gate (round 5, skeptic-design-5.md)

Reviewed at HEAD 17e458bdb04f9cb1b3ab0cf402c59e23c2f60bf6. The planning artifacts are untracked in the change dir.

### What I verified (with evidence)

- Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=bug/bind-oauth-state-browser-pkce/hel-1857`.
- **Round-4 CR 1 (skew fallback keyed on the wrong status): resolved.**
  - (a) The trigger is now "any non-2xx, network failure or malformed body". D0, D7, the Migration Plan, the spec
    requirement and scenario, task 1.5 and the 4.1 mutation all use that wording. The design states why: the legacy
    GET is never weaker. On a new backend it binds. On an old backend it is today's flow.
  - I re-derived the old-backend response myself. `ApiRoutesTree.scala:125` mounts `pathPrefix("auth")` with
    `auth.routes`, `oauth.routes` and the MFA verify route. None of them matches `google/start`, so the request falls
    through `connectors/completion` and `optionalAuthenticate` (`:138-143`) to `authenticate` (`:144`). For a
    signed-out caller that is 401. A caller with a valid session would fall through to a rejection instead, which
    "any failure" also covers.
  - (b) Task 1.0 measures that status through the full `ApiRoutes` tree at HEAD, records it as evidence, and 1.5
    cites it. The jest status is therefore measured, not hand-picked. The 4.1 mutation "key it on 404/405 only" must
    be caught by the 401 test.
  - (c) Interceptor: `httpClient.ts:31-41` uses `url.includes(...)` on `error.config.url`. Since `httpClient` uses a
    `baseURL`, that is the relative path, so adding `/api/auth/google/start` to the exemption list works. The
    interceptor still returns `Promise.reject(error)` (`:44`), so the page's catch still runs and falls back.
    `httpClient.ts` is named as a changed file (D6, 3.1). `httpClient.test.ts` exists to host the 1.5 interceptor
    test. The exemption weakens nothing, because the new backend's start is public and never answers 401.
- **Round-4 non-blocking notes: folded.** Task 2.2 maps a NULL verifier to `None`. Task 3.2 names
  `LoginPage.lockout.test.tsx` and `authErrors.seam.test.tsx`.
- **Earlier rounds still hold.**
  - Round-3 CR 2 (the CSRF rule matches `requireCsrfHeader`, and the refusal is tested through the full tree with a
    session cookie). Still stated correctly in D0 and the spec.
  - Round-3 CR 3 (the `navigateTo.ts` seam, factory mocks, frontend mutations, `pageshow` reset). Still present in
    1.5, 3.1, 3.2 and 4.1.
  - Round-2 partition design (D0). Still present.
  - Round-1 C1/C2. Still present.
  - Kickoff sites are exactly `LoginPage.tsx:66` and `RegisterPage.tsx:95`, and both are covered.
  - Chromium is already installed (`~/.cache/ms-playwright/chromium-1243`), so the D4 probe needs no install under
    `~`.
- **Driver points.**
  - SameSite: stated in D4 (reuse `CookieConfig.sameSite`; prod is `None; Secure` for the cross-site round trip, dev
    is Lax), and proven by the route-test attribute assertions (1.2) plus the 4.2 Chromium probe in the D0 shape,
    with C2 escalation.
  - HEL-1856: `OAuthCallbackPage` is unchanged, and the 403/409 responses only gain the cookie clear.
  - HEL-1861: D9 and C1 are unchanged. The forced NUL-state request keeps a well-formed cookie, so it still reaches
    the DELETE and `TopLevelErrorHandlers`, and its assertions stay byte-for-byte.
  - User-visible changes are named (D6): the pending button state with no new text, the generic message on a
    refused or straddling callback, and the fallback with no new error. None of these is a product choice that needs
    escalation, because the copy is unchanged.
  - Folded nits are scoped to one comment and one test default (2.9, 2.10).
- **Spec delta vs the existing `openspec/specs/google-oauth-login/spec.md`.** The existing requirements (consent
  redirect params, public routes, the process-independent round trip, forged/expired/missing state) are not
  contradicted. A browser that carries its own binding cookie still passes them, and the delta is additive.
- **Executability.** Every task names its file, its verification and its red-first order. I found no placeholders,
  no TBDs and no task that two competent implementers would read differently in a way that matters for correctness.

### Verdict: CONFIRM

### Non-blocking notes

- **A wrong-binding callback clears the presenting browser's own binding cookie (D5: every 400 clears).**
  - Example: a victim is mid-sign-in and opens an attacker's callback link. The victim's own flow then breaks, and a
    retry fixes it.
  - This is self-DoS only and never binds the victim to the attacker. It could be named in Risks next to the
    two-tabs case.
- **The existing spec's process-independent scenarios do not mention the cookie.** A MODIFIED block could add "with
  its binding cookie" for precision. They are not wrong as written.
- **The start request has no axios timeout, so a hung start leaves the button pending until reload.** This is not
  worse than today's navigation to a hung backend.
- **The interceptor uses `includes`, so the exemption also matches any future path that has
  `/api/auth/google/start` as a prefix.** This is harmless.
