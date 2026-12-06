## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: 8ecafc1c2a066b2ab11f101cedebabb29cd0610b. Base resolved live with resolve-review-base.sh: 74500902eeabe44a9c37c364fdc9b545434f459a (origin/main), so the branch already contains main.

### What I verified (with evidence)
- Spawn-cwd guard: `assert-cwd.sh` printed READY, branch bug/mfa-routes-require-session/HEL-1995.
- Diff read in full (`git diff 74500902e...HEAD`). The main code changes are only in `MfaRoutes.scala` and `MfaService.scala`. HEAD 8ecafc1c2 is docs-only (CLAUDE.md, proposal.md), checked with `git show --stat`.
- The credential discriminator is sound. `AuthDirectives.resolveIdentity` sets `tokenId = None` for a session cookie (line 61) and `tokenId = Some(..)` for a PAT (line 35). The cookie takes priority, so a request with both credentials is a session. This is the same predicate the HEL-1858 precedent uses.
- No other path reaches the MFA mutations. A grep for `mfaService.`, `deleteUserMfa` and regenerate callers in main code found only `MfaRoutes`. The authenticated routes are mounted only inside `authenticate` (`ApiRoutesTree.scala:144-151`).
- Non-web callers: helio-mcp's `e2e/connectMcpBrowser.ts` calls enroll and confirm with a session cookie, not a PAT. The frontend uses the cookie. Nothing legitimate breaks.
- AC1, every route returns 403 to a PAT and changes nothing. There are guards at two layers:
  - `MfaRoutes.sessionOnly` runs inside each method directive and before `entity(as[..])`.
  - `MfaService.requireSession` runs first in all five methods, before any repository call.
  - `MfaSessionOnlyRoutesSpec` takes a snapshot of the full `user_mfa` and `mfa_backup_codes` rows (`row::text`) and the audit rows, and compares it before and after each refused call. It covers valid TOTP and backup codes, a pending secret, status for an enabled and a non-enrolled user, malformed bodies and a scoped PAT.
- AC2, session behaviour is unchanged. The session parity case and the existing MfaApiRoutesSpec and MfaServiceSpec are green in my run.
- AC3, real routes and red first. The tests use the full `ApiRoutes` tree with a PAT minted through `POST /api/tokens`. The red commit 662271a6f comes before the implementation commit db0fa29e3. The evaluator reproduced the red run, and my own mutation below independently shows the tests fail without the fix.
- HEL-499 lockout is intact. `git diff 74500902e HEAD -- MfaService.scala | grep -c verifyLogin` gives 0, so `verifyLogin` and `loginThrottle` are untouched. The LoginLockout* specs are green in my run.
- Gates I ran myself: `nice -n 19 sbt -J-Xmx3g "testOnly com.helio.api.routes.auth.MfaSessionOnlyRoutesSpec com.helio.api.routes.auth.MfaApiRoutesSpec com.helio.api.routes.auth.MfaServiceSpec com.helio.api.routes.auth.LoginLockout* com.helio.services.auth.* com.helio.api.AuditMutationInstrumentationRefreshSpec com.helio.api.http.ExistenceNotLeakedRoutesSpec"`. Result: Suites completed 20, aborted 0. Tests succeeded 257, failed 0, canceled 1 (the opt-in LoginTimingMeasurementSpec the evaluator identified). All tests passed. The run includes the Forbidden-producer pin, which agrees with the new `"MfaService.scala" -> 1` row and the matching forbidden-classification.md row.
- Mutation of my own choosing, a different route from the executor's m1 to m4: I removed the guard from BOTH layers for `status` only (`MfaRoutes.scala:56` and `MfaService.scala:59`, `sessionOnly(user)` changed to `locally`).
  - Result: 2 failed out of 13. "be refused on status ... alike" failed with `200 OK was not equal to 403 Forbidden`. The direct service check failed with `false was not equal to true`.
  - I reverted with `git checkout --` on both files. `git status --short` afterwards shows only the evaluator's untracked evaluation-1.md, and HEAD is unchanged at 8ecafc1c2.
- Docs: the CLAUDE.md bullet now describes the scoped-PAT path correctly (refused earlier by `confineScopedToken` with "Forbidden"). It does not touch the `/api/tokens` line. No migration is added.
- UI: not applicable. There are no frontend, schema or UI changes, so I started no servers.

### Verdict: CONFIRM

### Non-blocking notes
- The negative audit assertions rely on fixed sleeps (`Thread.sleep(300)` in `snapshot` and `500` in the HEL-483 rewrite). That is acceptable here because the 403 status is asserted first and the guard runs before any audit call. It is a weak pattern to copy elsewhere.
- My sbt invocation piped through grep with `2>&1`. That has no bearing on the results.
