## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD b564d151748dfc544a2d449204c9c8ce9a9fe021 (planning artifacts untracked). Only `openspec validate --strict` was run (valid);
no test or server started. Everything else is from reading the artifacts and the live code.

### What I verified (with evidence)

Round 1 change requests, checked against the code and not only the wording:
1. **Referrer policy: resolved.** `frontend/app.html:6` has the `strict-origin` meta and `pwaConfig.ts` has the `/connect/` denylist precedent. D5 now
   covers the header, the denylist and the meta, restores the meta on leaving, and requires a behavioural no-`Referer` proof (spec scenario, task 3.9).
   The confirm POST is a CORS-mode XHR, so `no-referrer` does not null its `Origin`.
2. **Google rows left NULL: resolved.** `GoogleSignInResolver` matches on `google_id` and already refuses an unverified profile email, and
   `updateReturningGoogleUser` is the natural single write. D1, the spec scenario and tasks 1.3/3.3 cover it, without a welcome email.
3. **Send deadline: resolved.** 12 s is under Pekko's 20 s; `Rejected`/`Unknown` are distinguished; the token survives an unknown outcome.
   `HttpResendEmailSender` has exactly the two branches needed (non-2xx, `recover`).
4. **No user text in mail: resolved** in D4, the spec and task 3.4.

Other checks:
- Rulings 1-4 and AC1-AC8 each trace to a decision, a requirement and a task. The reset is not built; only its purpose exists.
- Lock order is now consistent (users first) in both `issue` and `consume`. V38 gives `helio_privileged` the rights both need on `users`.
- `UserResponse.fromDomain` has one caller; the assembler has four production sites (`AuthService`, `MfaService`, `ApiRoutesCoreWiring`,
  `BetaAccessRoutes`), matching D7.
- The sender must move ahead of `authService` in `ApiRoutesCoreWiring`; D11 and task 1.5 say so.
- `confirm` fits the public `pathPrefix("auth")` branch in `ApiRoutesTree`, behind CSRF, the rate limiter and `confineScopedToken`.
- `--update-env-vars` in `cd-backend.yml` is additive; `deploy-backend.sh` replaces, and D5 changes both.
- V158 is the latest migration on the branch and on the local `origin/main`.

### Verdict: CONFIRM

No blocking revision is required.

### Non-blocking notes
- **Links when mail is unavailable.** D10 says expired/used/invalid offer "Send a new link" to a signed-in unverified user. In state `unavailable` that button
  can only return `503`. Show the banner's honest statement instead, as the Settings section does. Add it to the page's Jest cases.
- **Outcome after the 12 s deadline.** The send continues in the background. Say what a late result does: late acceptance should supersede older links as
  usual; a late rejection may discard the token. Either is safe, but pick one so the executor does not guess.
- **Stale `link_pending` after sign-up.** The register response is built before the background send finishes, so a rejected send still shows "check your
  email" until the next `/me`. The copy must not say an email was sent.
- **Base spec wording.** `beta-access-request` and `invite-code-redemption` deltas are `ADDED`, while the existing requirements still say any `free` caller SHALL be
  served (and gets `503` when email is unconfigured). After archive the two texts disagree. Prefer `MODIFIED` on those requirements, stating that the unverified
  check precedes the `503`, cooldown and code checks.
- **Proposal list.** `production-deployment-docs` has a delta but is not under Modified Capabilities. The denylist change could also be named in `pwa-installability`.
- **Migration order.** Keep the D-risk check: if this would merge before HEL-2043's V159, settle the order first.
