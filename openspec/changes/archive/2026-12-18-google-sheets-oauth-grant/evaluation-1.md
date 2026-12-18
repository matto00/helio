## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `abf1d568babd7a8561afa8cdf12b6448c81af357` (red `527a200d6`, implementation `abf1d568b`) against the live
base `b6cbf00bdaf5256a1fa9d919a26450d201fec7ef` (origin/main; the branch is not behind). All gate runs below are my own,
fresh, in `WORKTREE_PATH` unless stated. Raw logs: `/home/matt/Development/helio/.concertino/scratch/HEL-492/eval1/`.

### Phase 1: Spec Review — FAIL

Acceptance criteria:
- Grant + refresh token stored, redacted on the wire: met (callback spec "store both tokens encrypted", status body has
  no token, redaction spec covers bodies, headers and DEBUG-level root log lines).
- Refresh helper respects expiry: met (60 s skew, injected clock; the skew is mutation-proven, see Phase 2).
- Only `spreadsheets.readonly` requested; login unchanged: met (start spec pins the exact scope and no
  `include_granted_scopes`; login consent URL still `openid email profile`; no diff in `OAuthRoutes`/`oauth_states`;
  full backend suite green).
- Tests with the token endpoint mocked via override hooks: met (`exchangeCodeImpl`/`refreshImpl`/`tokenEndpoint`; real HTTP
  legs against a local stub server in `GoogleTokenClientSpec`).
- Backward-compatible: met (full backend suite, 8 shards, 13,648 tests, 0 failures).

Tasks: all checked, and each matches code. Standing constraints C1–C5: all honoured (C1 cascade + inventory rows,
`V119OwnerFkMigrationSpec` green; C2 insert -> repoint -> delete in `storeGrant` and `storeRefreshed`; C3 `path(...)` exact
mount, proven by the `/callback/extra` 401 test; C4 fixed-text `GoogleTokenException`, no cause, no body; C5 fixed 503 with
no state consumed). No scope creep. Migration V165 is free on origin/main at review time.

Issues:
1. API contract docs overstate the 503: `.claude/skills/helio-api-contract/SKILL.md:64` says "All four routes answer
   `503 ... GOOGLE_SHEETS_UNAVAILABLE`" when unconfigured, and `pr-body-draft.md:18` says "every route answers 503". In the
   code only start (`GoogleSheetsOAuthRoutes.scala` startRoute) and the callback do; status and disconnect never check
   availability (and should not — disconnect must keep working). The spec delta is correct ("start answers 503"); the
   docs diverge from it.
2. New response shape with no contract: `GET /api/google-sheets/oauth` returns a hand-built `JsObject`
   (`GoogleSheetsOAuthRoutes.scala:57` and `:61`) with no protocol case class and no `schemas/` file, so
   `check:schemas` cannot see it. It is the only route in `backend/src/main/scala/com/helio/api/routes` that answers an
   ad-hoc `JsObject` (`git grep` finds exactly this one). `schemas/` is the declared source of truth for wire shapes, and
   HEL-514/518 will consume this one.

### Phase 2: Code Review — FAIL

Gates (fresh, on HEAD):
- Backend: `nice -n 19 sbt -J-Xmx3g testFull` in 8 shards (`HELIO_TEST_SHARD_INDEX=0..7`, `HELIO_TEST_SHARD_COUNT=8`):
  all 8 exit 0, "All tests passed", 13,648 succeeded / 0 failed (canceled = gated measurement tests only). Logs
  `sbt-full-{0..7}of8.txt`. Targeted runs: HEL-492 specs + `RlsPolicyGuardSpec` + `V119OwnerFkMigrationSpec` +
  `FlywayNonSuperuserMigrationSpec` 223/223 (`sbt-shard1.txt`); `api.routes.auth.*` + `api.http.*` +
  `persistence.auth.*` + `ApiRoutesLoginOwnershipSpec` 592/592 (`sbt-shard2.txt`). Login and existing routes are
  unaffected.
- Pre-commit hook on HEAD, every step run by me: all 35 non-lint steps pass, including `typecheck`, `format:check`,
  `check:schemas`, `check:openspec`, `check:scala-quality`, `check:no-credential-leak` (`hook/step-*.txt`), and `npm test`
  after `npm ci` in `frontend` (root 1,384/1,384, frontend 13,411/13,411; `npm-test.txt`). Root `eslint .` fails with
  24 errors, every one in gitignored `scripts/concertino/**/*.cjs` (9 files; `eslint.json`); the diff has no JS/TS. So the
  `git commit -n` on both commits is disclosed in each commit message and its stated reason is accurate (CON-185
  satisfied).
- Frontend gates: not triggered (no `frontend/**` change).

Red-first and mutations (C12), checked independently in a throwaway `git worktree add --detach` at HEAD (removed after):
- The red run (`red-run-1-compile.txt`, committed in `527a200d6` before the implementation commit) is compile-level only.
  For classes that do not exist yet that is the only red available, and it was committed first. Behavioural red therefore
  rests on the mutation run.
- The executor's three claimed mutations reproduce, each applied alone: scope check reduced to "contains read-only" ->
  "scope outside the allowed set" test fails (`mut-M2b.txt`); scope check removed -> both scope tests fail (`mut-M2.txt`);
  `SkewSeconds = 0` -> "refresh within the 60 second skew" fails (`mut-M3.txt`); stale-refresh guard removed from
  `storeRefreshed` -> "re-grant wins against a refresh" fails (`mut-M4.txt`). They exercise the guards they claim.
  Caveat: `mutation-run-2-three-guards.txt` records only the output, not the diffs, so a reader cannot tell from the
  artifact what was mutated (see suggestions).
- The executor's own disclosure is correct: removing `AND user_id = $uid::uuid` from the consume DELETE
  (`GoogleSheetsGrantStateRepository.scala:56`) leaves all 56 HEL-492 tests green, including "refuse another user's state"
  (`mut-M1-consume-predicate.txt`). The same holds for the prune predicate at `:43` ("prune only the starting user's
  expired states" stays green, `mut-M1b-prune-predicate.txt`). Reason: the fixture's app pool runs as `helio_app_test`
  (NOSUPERUSER, no BYPASSRLS), so the owner RLS policy hides user B's row from user A whether or not the SQL predicate is
  there. Those tests prove the RLS binding, which is real in production. They do not prove the SQL predicate. Design D3 and
  the repository scaladoc claim the binding "does not rest on RLS alone", but nothing tests that. It matters wherever RLS
  is bypassed: dev and CI as superuser, or any future caller on the privileged pool.
  Persisted evidence: `/home/matt/Development/helio/.concertino/runs/HEL-492/evidence/.concertino/scratch/HEL-492/eval1/mut-M1-consume-predicate.txt`,
  `.../mut-M1b-prune-predicate.txt`, `.../mut-M1.patch`, `.../mut-M1b.patch`.

Checklist:
- Skipped hooks: disclosed, reason verified (above). PASS.
- Code-quality [mechanical]: one inline FQN, `GoogleSheetsRedactionSpec.scala:32`
  `LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME)` (CONTRIBUTING.md "Imports & Qualifiers"; the
  `check:scala-quality` scan does not catch it). Every file is under the ~400 line limit: largest new file is the
  fixture at 269; the grown files are `ApiRoutesTree.scala` 386, `RlsPolicyGuardSpec.scala` 394, `Main.scala` 361 and
  `ApiRoutesServiceWiring.scala` 326.
- Design standard: N/A (no UI).
- DRY / modular: good. The new wiring is kept out of the near-limit files. A second `EncryptedSecretBackend` follows the
  `ApiRoutesPipelineWiring` precedent.
- Readable: clear. One inconsistency is a real defect. `GoogleSheetsWiring.scala:32` trims `GOOGLE_SHEETS_REDIRECT_URI`
  for the consent URL, but `:41` passes the untrimmed value to the `GoogleTokenClient` that sends `redirect_uri` in the
  code exchange. If the env value has trailing whitespace or a newline (common when a value comes from a secret or a
  pasted CD variable), the consent URL and the token request disagree. Google then refuses every exchange
  (`redirect_uri_mismatch`), and every grant ends in `exchange_failed`. No test covers it.
- Type safety: the untyped status `JsObject` (Phase 1 issue 2).
- Security: scope least-privilege and allowlist, PKCE S256, user-bound single-use state consumed before any Google call,
  no Google call on a bad or foreign state, `no-store` + `no-referrer` on the redirect, a cookie-only identity on the
  exact callback path, start refused to PATs (403), CSRF header enforced on POST/DELETE, tokens only as envelope-encrypted
  `connector_credentials` rows (the ciphertext test confirms neither token appears at rest). Good.
- Error handling and logging: every log line carries an exception class name, or a status plus a sanitised `[a-z_]`
  error code. A refresh failure whose exception message contains a token is proven not to reach the logs. Good.
- Tests meaningful: strong overall (concurrency invariants, RLS under a non-bypass role, the real HTTP token legs). The
  gap is the RLS-masked SQL user predicates above.
- Dead code / over-engineering: none found.

### Phase 3: UI Review — N/A

No `frontend/**`, `schemas/**` or `openspec/specs/**` change, and no change at the trigger path
`backend/src/main/scala/routes/ApiRoutes.scala`. The `com/helio/api/ApiRoutes.scala` edit only threads a defaulted
setting. The routes are exercised through the real `ApiRoutes` tree in the route specs. The only browser-visible effect is
the callback's `302` to `/?googleSheets=<code>`. The SPA does not read that parameter: `git grep googleSheets -- frontend/src`
finds 0 hits. No UI exists in this ticket by design.

### Overall: FAIL

### Change Requests
1. **Prove the SQL user predicates independently of RLS.** Add a spec, for example in the googlesheets test package, that
   builds a `DbContext` whose app pool bypasses RLS (the fixture's superuser `postgres` datasource with no `SET ROLE`, or
   the privileged pool as both pools). Construct `GoogleSheetsGrantStateRepository` over it, then assert:
   (a) `consume(userA, <state issued to B>)` returns `None` and B's row is still there;
   (b) `issue(userA)` leaves B's expired row in place.
   Show red by re-running it with the two mutations in `mut-M1.patch` / `mut-M1b.patch`
   (`GoogleSheetsGrantStateRepository.scala:56` and `:43`), and commit that output.
2. **Use one redirect URI value for both legs.** In `GoogleSheetsWiring.scala:41`, build the default `GoogleTokenClient`
   from the same trimmed value the consent URL uses (for example `config.map(_.redirectUri)` or a shared trimmed
   `val`), not `settings.redirectUri.getOrElse("")`. Add a test that configures `redirectUri = Some(RedirectUri + "\n")`
   and asserts the consent URL's `redirect_uri` equals the URI the token client sends.
3. **Type the status response and add its contract.** Replace the `JsObject` at `GoogleSheetsOAuthRoutes.scala:57-65`
   with a protocol case class under `api/protocols/` (for example
   `GoogleSheetsGrantStatusResponse(connected: Boolean, scopes: Option[Seq[String]], grantedAt: Option[String], updatedAt: Option[String])`
   with its JSON format, or two shapes if you prefer). Add the matching `schemas/<domain>/google-sheets-grant-status-response.schema.json`
   so `check:schemas` covers it. Keep the wire shape and the existing status tests unchanged.
4. **Correct the 503 claims.** `.claude/skills/helio-api-contract/SKILL.md:64` should say that only start and the callback
   answer `503 GOOGLE_SHEETS_UNAVAILABLE` when unconfigured, and that status and disconnect always work.
   `pr-body-draft.md:18` should say the same instead of "every route answers 503".
5. **Remove the inline FQN** at `GoogleSheetsRedactionSpec.scala:32`: import `org.slf4j.{Logger => Slf4jLogger}` (or
   similar) at the top and use `Slf4jLogger.ROOT_LOGGER_NAME`.

### Non-blocking Suggestions
- Commit the mutation diffs next to their outputs, one patch per mutation and ideally one run per mutation, so the
  artifact shows what each failure proves. `mutation-run-2-three-guards.txt` holds only runner output.
- The red commit message says "the jest step was started separately", which leaves open whether it finished. The
  implementation commit's message is clearer. I ran `npm test` on HEAD myself, and it passes.
- `GoogleSheetsTokenProvider` ignores the `scope` of a refresh response. Google cannot widen scopes on refresh, so this
  is fine. A one-line comment would save the next reader the question.
