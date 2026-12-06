## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 17e458bdb04f9cb1b3ab0cf402c59e23c2f60bf6 (planning artifacts untracked in the worktree).
Owner rulings 2026-12-06 treated as binding (90 d default, 365 d max with 400 above, cap existing PATs, consent
page 90 d unchanged, `mcp` scope deferred, probe -> `GET /api/auth/me`, `GET /api/tokens` stays PAT-readable).

### What I verified (with evidence)

- **Round-1 CR1 (D5 decided + delta).** D5 now names one mechanism: `verify.ts` stops minting/revoking and runs the
  server under `HELIO_PAT`. Ground truth: `helio-mcp/scripts/verify.ts:56-72` mints via `mintRunToken` and passes the
  minted token to the server; `verifyFixtures.ts:49-63` (POST with the bootstrap PAT as bearer) and `:125-139`
  (DELETE with the bootstrap PAT) are the only PAT-bearer code callers of `POST`/`DELETE /api/tokens` (grep of
  `helio-mcp/src`, `scripts`, `e2e`; every other caller uses `Cookie`). Removing them leaves `newLedger`/`teardown`
  (ledger part) imported by `verify.ts`, so the drift-check import walk is unaffected; no test references
  `mintRunToken`/`MintedToken`. The isolated-runner claim holds: `isolatedAuth.ts:36-66` mints and revokes the
  bootstrap with the session cookie + CSRF header and confirms 401; `isolatedRun.ts:121-133` revokes it in the
  idempotent teardown on every exit path (with a "JVM already dead, DB dropped" branch). `specs/mcp-verify-harness`
  MODIFIED delta replaces the whole "Harness cleans up everything it creates, by exact id" requirement (base
  `openspec/specs/mcp-verify-harness/spec.md:47-60`), same header, scenarios restated in full; it is consistent with
  the unchanged "Isolated verify run..." requirement (which already ledgers the bootstrap token). Task 2.3 matches.
- **Round-1 CR2 (harness acceptance signal).** Task 5.6a: red = unmodified harness vs modified backend failing
  `mint token failed: HTTP 403` (the exact message at `verifyFixtures.ts:59`), green = `verify:isolated` exit 0.
  `verify:isolated` exists (`helio-mcp/package.json:38`).
- **Round-1 CR3 (D7b discrimination).** D7/task 5.6 require `npm run build` immediately before and a recorded check
  that `dist/oauth/patCheck.js` contains `/api/auth/me` and not `/api/tokens`. Current source probes `/api/tokens`
  (`src/oauth/patCheck.ts:25`), so the check is falsifiable.
- **Round-1 CR4 (D3 red).** Context and D3/task 5.3 now say "0 rows or a policy error, record whichever"; matches
  `V42__api_tokens.sql` policy without `missing_ok`.
- **D1.** `ApiTokenService.create` (validation first at the top of `create`) and `revoke` are the only mint/revoke
  paths, called from `ApiTokenRoutes.scala` post/delete; placing the `tokenId` guard ahead of validation and any repo
  call means no row/audit. `list` untouched, so `GET /api/tokens` stays PAT-readable per ruling.
- **D2.** `create` today maps absent `expiresInDays` to `None` (`expiresAt = req.expiresInDays.map(...)`); the
  `getOrElse(DefaultExpiryDays)` change and validation `> MaxExpiryDays -> 400` are precise and mutation-testable
  (task 5.7). Schemas: `schemas/auth/create-api-token-request.schema.json` (task 1.6).
- **D3.** Latest migration on `origin/main` is `V152__login_attempts.sql`; V153 provisional with a re-take
  instruction.
- **D4.** Stubs to move are exactly `src/testing/httpHarness.ts:69` and `scripts/measureHttpMemory.ts:32`;
  `patCheck.test.ts:8-24` asserts the path and is covered by 5.4. `requestPathGuard.test.ts:121` contains
  `/api/tokens` only as a matcher fixture string, no change needed.
- **Spec consistency.** Other specs touching `/api/tokens`: `request-authentication` (scoped-PAT minting; says
  nothing about PAT-as-minter, the `/api/auth/me` requirement already allows a PAT bearer), `mcp-connector-consent-page`
  (session mint, 90 d, unchanged), `acl-enforcement`/`share-link-*` (share tokens, unrelated). `mcp-connector-oauth`
  has no requirement naming the probe endpoint (`:164-175`), so the ADDED requirement does not collide. The
  `settings-api-tokens-ui` MODIFIED delta restates the full requirement with all original scenarios plus expiry
  scenarios, matching D6 ("Expired"/"Never expires").
- **AC coverage.** AC1 -> D1/5.1/5.2/D7a; AC2 -> D2/D3/5.2/5.3; AC3 -> D4/5.4/5.6; AC4 optional, deferred by ruling.

### Verdict: CONFIRM

### Non-blocking notes

- Task 2.4 doc sweep must rewrite, not just annotate, examples that break or are already broken:
  `docs/agent-native.md:65` mints the scoped hook PAT with `Authorization: Bearer $HELIO_PAT` (a PAT-bearer mint
  this change turns into 403); `docs/agent-native.md:46-51` and `scripts/agent/README.md:20-25` mint with
  `Authorization: Bearer $SESSION` from `/api/auth/login`'s `.token`, which no longer exists (HEL-287, login sets a
  cookie only) and raw session bearers are rejected (`request-authentication`). Point to Settings, or a cookie-jar
  + `X-Helio-Requested-With: 1` recipe. Also `helio-mcp/README.md:34,577` (verifyFixtures described as "PAT
  mint/revoke"), `src/config.ts:7,95`, `src/httpErrors.ts:54` + `src/httpApp.test.ts:240`.
- `verify.ts` header comment (lines 9-11, "mints its own short-lived PAT ... revokes it") must be updated with 2.3.
- The api-token-lifecycle spec says the create response's `expiresAt` is always non-null while D2 keeps
  `create-api-token-response.schema.json` nullable; acceptable, but the schema could state non-null for create.
- The mcp-verify-harness delta's isolated scenario ("revoked and no longer authenticates") glosses over the existing
  dead-JVM branch (`isolatedRun.ts:129-132`, DB dropped instead); not a contradiction in effect.
