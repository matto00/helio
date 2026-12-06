## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 17e458bdb04f9cb1b3ab0cf402c59e23c2f60bf6 (planning artifacts untracked in the worktree).
Owner rulings 2026-12-06 confirmed present in `.concertino/runs/HEL-1858/events.jsonl` (`escalation.answered`,
answer_source human): 90 d default, 365 d max (400 above), cap existing, consent 90 d unchanged, `mcp` scope deferred,
probe -> `GET /api/auth/me` with `GET /api/tokens` still PAT-readable. Not re-argued.

### What I verified (with evidence)

- **`tokenId` is the right discriminator (D1).** `AuthDirectives.scala:35` sets `tokenId = Some(tokenId)` only on the
  PAT path; `:61` forces `tokenId = None` for a session. The cookie wins when both are present (`resolveIdentity`,
  `:56-63`), so a PAT-only caller is exactly `tokenId.isDefined`. `ApiTokenService` is constructed once
  (`ApiRoutesServiceWiring.scala:96`) and called only from `ApiTokenRoutes.scala:36,42,48`; no other code path mints a
  token (`apiTokenRepo.create` has the single caller `ApiTokenService.scala:70`). `ServiceError.Forbidden` maps to
  `403` (`ServiceResponse.scala:141`). The HEL-1713 precedent is real (`McpRefreshFamilyService.scala:34-35,53-54`).
  The service-level guard is sound. (A malformed body from a PAT still gets the unmarshaller's 400 before the service
  runs; harmless.)
- **`GET /api/auth/me` answers 200/401/403 as claimed.** `ApiRoutesTree.scala:125` mounts `auth.routes`/`oauth.routes`
  first; neither has a `me` path (`AuthRoutes.scala:39,50,75`; OAuth routes only `google`, `google/callback`), so the
  request falls through. Live PAT: `optionalAuthenticate` resolves it, public routes reject, `authenticate` reaches
  `path("me")` (`:155-174`) -> 200. Revoked/expired PAT: `findUserByTokenHash` filters `expires_at` and a deleted row
  (`ApiTokenRepository.scala:45-56`) -> `optionalAuthenticate` completes 401 (`AuthDirectives.scala` optionalAuthenticate).
  Scoped PAT: `confineScopedToken` (`AuthDirectives.scala:159-181`) answers 403 for any first segment other than
  `hooks`, wrapping the whole tree (`ApiRoutesTree.scala:118`). Deleted user -> 401 (`:166-167`). Same rate-limit
  bucket as `/api/tokens`. Claim holds.
- **Migration RLS.** `V42__api_tokens.sql:30-37`: ENABLE + FORCE, policy `USING (user_id =
  current_setting('app.current_user_id')::uuid)` with no `missing_ok`; no later migration alters it (grep of all
  `api_tokens` migrations). V117 header documents the NO FORCE/FORCE bracket. The bracket is correct and sufficient
  for the table owner. See Change Request 3 on the red-probe expectation.
- **V number.** Latest on the worktree and `origin/main` is `V152__login_attempts.sql`; V153 is provisional and D3
  already says re-take before the final gate.
- **PAT-authenticated `POST`/`DELETE /api/tokens` callers.** Full grep of `helio-mcp/`, `scripts/`, `e2e/`,
  `frontend/src`, `infra`, `.github`: the ONLY PAT-bearer callers are `helio-mcp/scripts/verifyFixtures.ts:54`
  (`mintRunToken`) and `:126` (teardown revoke), driven by `scripts/verify.ts:45-72` with `HELIO_PAT` as the bootstrap.
  Every other caller uses a session cookie: `scripts/isolatedAuth.ts:41,55`, `e2e/oauthConnector.ts:75,88,317`,
  `e2e/connector-authoring.ts:118`, `e2e/connectMcpBrowser.ts:210-261`, `scripts/landing-captures/run.mjs:68`
  (`sessionRest`), root `e2e/*.spec.ts` (`page.request`), the frontend services. All backend specs that POST/DELETE
  `/api/tokens` use `sessionCookie`/`Cookie` (ApiTokenAuthSpec, HookRoutesSpec, AuditMutationInstrumentation*).
  `isolatedRun.ts:203,307` mints the bootstrap with a cookie and then runs `verify.ts` with `HELIO_PAT` = that PAT, so
  the isolated verify run also breaks through `verifyFixtures.ts`. Neither `verify` nor `verify:isolated` runs in CI
  (`grep` of `.github`: no hit), so a broken harness ships silently unless the plan proves it.
- **Spec contradictions.** `openspec/specs/mcp-verify-harness/spec.md:47-56` ("Harness cleans up everything it
  creates": "the access token it minted is revoked and no longer authenticates"). D5's fallback ("use the bootstrap
  PAT directly without a per-run mint/revoke") contradicts this requirement, and no `mcp-verify-harness` delta is
  planned. `mcp-connector-oauth/spec.md:164-175` does not name the probe endpoint, so the ADDED requirement is
  consistent. `request-authentication` and `acl-enforcement` remain true.
- **Seam plan (D7).** `e2e/oauthConnector.ts:211` spawns `node dist/http.js` (built output, `npm run build` first
  per its own header). Because `GET /api/tokens` stays PAT-readable (owner ruling), an unrebuilt `dist` still probing
  `/api/tokens` passes every check in that script identically. D7b as written therefore cannot distinguish the new
  probe from the old one. D7a (backend, real PAT, `/api/auth/me` 200/401/403) is the server half and is good.
- **Frontend D6.** `ApiTokensSection.tsx` (183 lines) renders `createdAt` with `toLocaleString()` (`:151`) in a
  table; adding an expiry cell is in scope and small. `types/apiToken.ts:21-23` comment is stale as the task says.
- **Schema.** `schemas/auth/create-api-token-request.schema.json:12-15` has only `minimum: 1`; task 1.6 covers it.

### Verdict: REFUTE

### Change Requests

1. **D5 defers a decision that changes a binding spec; decide it and add the delta.** The only PAT-bearer callers are
   `helio-mcp/scripts/verifyFixtures.ts:54,126` via `scripts/verify.ts` (which has only `HELIO_PAT`, no session),
   and `verify:isolated` reaches them too (`isolatedRun.ts:307`). The "session where the caller has one, otherwise
   bootstrap PAT directly" choice is not left open: for `verify.ts` it is the fallback, which drops the per-run
   token and contradicts `openspec/specs/mcp-verify-harness/spec.md:47-56`. Revise design D5 to name the chosen
   mechanism for `verify.ts`/`verifyFixtures.ts` (for example: use the bootstrap PAT directly and no longer mint;
   or accept a session cookie, e.g. passed by `isolatedRun.ts`, which already holds one, and keep mint/revoke on the
   session), and add a `specs/mcp-verify-harness/spec.md` MODIFIED delta if the minted-token clause changes. Update
   task 2.3 to match (it currently says "to a session or the bootstrap PAT").
2. **Add an acceptance signal that the verify harness still works.** Neither `verify` nor `verify:isolated` runs in
   CI, and `npm test` does not exercise `mintRunToken`/`teardown` against a real backend. Add a task to run
   `npm run verify:isolated` (or `npm run verify` against the lane backend with a session-minted bootstrap PAT) after
   the change and save the output (exit 0, teardown confirmed) as evidence, plus the red: the unmodified harness
   against the modified backend failing with `mint token failed: HTTP 403`.
3. **Make the D7b seam discriminate the new probe, and enforce a fresh build.** Since `GET /api/tokens` stays
   PAT-readable, `e2e/oauthConnector.ts` against a stale `dist/http.js` passes unchanged. Task 5.6 must require
   `npm run build` immediately before the run and a recorded check that the built `dist/oauth/patCheck.js` contains
   `/api/auth/me` and not `/api/tokens` (or backend access evidence that the run's liveness calls hit
   `GET /api/auth/me`), so the e2e actually proves the real backend answers the new probe as `patCheck` expects.
4. **Correct the D3 red-probe expectation.** The `api_tokens` policy uses `current_setting('app.current_user_id')`
   WITHOUT `missing_ok` (`V42__api_tokens.sql:36-37`), so under FORCE the un-bracketed UPDATE by the owner role may
   raise an error (unrecognized parameter / invalid uuid) rather than "silently update zero rows" as the design's
   Context and D3 state. Reword D3/task 5.3 so the red is "the un-bracketed body does not cap the target rows (0
   rows updated or a policy error); record whichever occurs", and fix the Context sentence, so the executor is not
   steered to manufacture a specific red.

### Non-blocking notes

- `backend/src/test/scala/com/helio/services/assistant/CredentialSurfaceEnumerationSpec.scala:108` justifies
  `helio-mcp/src/oauth/patCheck.ts` with "one GET /api/tokens"; update the string in this change (and run that spec
  in 5.8), otherwise it becomes a stale claim.
- `ApiTokenAuthSpec.scala:57-68` asserts a no-`expiresInDays` create stores `expires_at` NULL; it must flip to the
  90-day default (expected, but worth listing in 5.2 so it is not "fixed" by loosening).
- Task 2.4 doc sweep: also `scripts/agent/_lib.sh:11,25` and `helio-mcp/src/httpErrors.ts:54` /
  `httpApp.test.ts:240` hint text ("Mint a fresh token via POST /api/tokens") — still true with a session, but say so.
- D6: consider rendering a past `expiresAt` as "Expired" rather than a bare past date (list returns expired rows).
- Seam (D7a) is well specified; keep the red against unmodified routes showing 201/204 for the PAT calls.
