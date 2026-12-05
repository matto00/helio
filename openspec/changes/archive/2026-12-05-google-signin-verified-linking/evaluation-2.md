## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD: `75f6ffe97ce6c66bda054f4818cc2f235cc30c0c`.
Review base: `3a2db43d132dbd5593a95ce5d3124287b18fdcb6`, resolved live.
Change since cycle 1: commit 75f6ffe97, which follows the cycle-1 review at 3a496ac66.

### Evidence I produced myself

**Backend auth shard**
- Same shape as in cycle 1: `com.helio.api.routes.auth.*`, `com.helio.services.auth.*` and the 11 other auth and audit suites.
- Result: 25 suites, 409 tests, 0 failed. That is 407 plus the 2 new register-race cases.
- Cycle 2 touched only test files and one doc comment on the backend side. Shard B from cycle 1 (158 tests) is therefore not affected and I did not re-run it.

**Frontend**
- `npm run lint` and the full `npm run format:check` are clean. Prettier reports "All matched files use Prettier code style!".
- `tsc --noEmit` is clean.
- `npm --prefix frontend run build` succeeded.
- `npm test` with 3 workers: root 1288 of 1288, frontend 11368 of 11368. The frontend count is one more than cycle 1 because of the new seam case.

**Repo checks**
- check:schemas, check:scala-quality, check:openspec and check:no-credential-leak are clean.

**Mutations**
I applied these in a throwaway detached worktree at 75f6ffe97 and removed it afterwards.
- M9: the register 23505 recover always returns the plain conflict. Result: red, 1 failed of 7 in GoogleSignInRaceSpec plus RegisterGoogleHintRoutesSpec. The failing test is "answer EMAIL_REGISTERED_WITH_GOOGLE when the competing row is a Google account". In cycle 1 this same mutation left all 192 auth tests green.
- M10: RegisterPage shows the hard-coded hint copy instead of `rejection.message`. Result: red in `authErrors.seam.test.tsx`, 1 failed of 7.

**Live check**
- Lane DB `helio_hel1856`, servers started with start-servers.sh.
- I seeded a Google-only row. In the browser on port 7288 (no dialog open), registering with that email in different letter case showed the server's message "This email is registered with Google sign-in. Continue with Google to sign in.".
- The row afterwards: `google_id` set, `password_hash` NULL, 0 sessions.
- The console showed only the expected 401 on `/api/auth/me` and 409 on `/api/auth/register` network entries.
- I deleted the residue by exact id with buildUserDeleteSql (0 rows remain) and stopped the servers with stop-servers.sh.

### Phase 1: Spec Review — PASS

**CR1 (D6 register race recover is untested): closed.**
- GoogleSignInRaceSpec gained two cases.
- Each case overrides the `UserRepository.insert` that register uses, writes a competing row through the real database, and lets the real 23505 reach the recover. One case uses a Google row (expects EMAIL_REGISTERED_WITH_GOOGLE), the other a password row (expects the plain `Conflict("email already registered")`).
- Both cases also check `userCount() == 1`.
- The competing row is written after register's `findByEmail` pre-check, so the test exercises the recover and not the pre-check. The M9 red run confirms this.

**CR2 (RegisterPage vs D8): closed.**
- `RegisterPage.tsx:84` now calls `setError(rejection.message)` verbatim for `EMAIL_REGISTERED_WITH_GOOGLE`, which matches D8.
- `REGISTER_GOOGLE_HINT_MESSAGE` is deleted. I found no remaining references.
- The seam test uses server text that no client copy contains, so it proves both the verbatim render and that the text does not go through formatAuthError.
- A new test pins that a 409 without a code still goes through the formatAuthError rewrite.

**Other checks**
- **D10 (existing-test edits):** the only further change to an existing test is the GoogleOAuthRoutesSpec :284 case, which is already on D10's list. The cycle-1 suggestion was taken there: it now also asserts the `GOOGLE_EMAIL_UNVERIFIED` code and 0 users rows. Both are additions; nothing was weakened.
- **Planning artifacts:** these now match the code.
- **Task 5.1:** the PR-body lock-out statement is still open. That is correct, because it belongs to delivery.

### Phase 2: Code Review — PASS
- Every gate is green; see above.
- The doc comment in `GoogleSignInResolver.scala:17-20` now describes exactly what the code does: the lookups run once more, then one final insert with no further recovery.
- The imports in GoogleOAuthRoutesSupport are grouped with their packages.
- No new issues.

### Phase 3: UI Review — PASS
- The register page shows the Google hint from the server body, as checked live above.
- The other login-page checks from cycle 1 are unaffected: the cycle-2 diff touches none of LoginPage, OAuthCallbackPage or authErrorCodes' login map.

### Overall: PASS

### Non-blocking Suggestions
- The `import slick.jdbc.PostgresProfile.api._` added inside the GoogleOAuthRoutesSpec :284 case follows the file's existing local-import pattern, so it is acceptable as is.
