## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed commit: `62944f490c926c833e53bede3c237ad30c709e62`, against base `aa1568811` (resolved live). HEL-587 and HEL-604 are not merged in.

Evidence is under `/home/matt/Development/helio/.concertino/runs/HEL-2257/evidence/.concertino/scratch/HEL-2257/eval/`, called `E/` below.

### Phase 1: Spec Review — FAIL

Issues:

1. After a backend dies while it holds the refresh lease, almost every read that was waiting fails, although the refresh then succeeds (CR 1).
   The spec says other reads "SHALL wait for its result within their own time limit", and design D5 step 4 says "the lease has expired: claim it".
2. If the commit reply of a successful token store is lost, the retry revokes the token that was just stored and hands it to the read (CR 2).
   Design D5 step 6 allows a revoke only when the grant was removed or replaced.

Checked and in order:

- The other acceptance criteria are met. Tasks 5.12 and 6.2 are open as expected, with no pending or skipped test in their place.
- C1 to C10 hold, except the wait rule in C5 (CR 1).
- C6: no Google Sheets backend spec, jest spec or hel514 e2e spec changed, apart from the flag maps in `FeatureFlagSheetsRoutesSpec`. The extracted hook, panel and return record match the old code line for line, and all hel514 tests pass.
- The nullability deviation is acceptable. The stored column list carries no nullability for any kind.

### Phase 2: Code Review — FAIL

Gates I ran myself:

| Gate | Result |
| --- | --- |
| lint, format:check, typecheck, frontend build | pass |
| jest | 1,427 root and 13,830 frontend tests, all pass |
| `sbt testFull`, all 10 verified shards of the repo's own CI partition | 1,440 suites; 15,538 passed, 0 failed, 26 canceled |
| schemas, openspec, spec-structure, scala-quality, temp-dir, e2e-cleanup, evidence-paths, repo-integrity, migration-versions | pass |
| e2e hel2257, hel2181, hel2216, hel514 | 26 passed |

- The infrastructure shard the executor left unfinished is covered by this run, `V119OwnerFkMigrationSpec` included.
- **Canceled tests:** by name, nearly all are heap, latency or large-file measurements; most say they are gated or report-only. This branch adds no `assume`, `cancel`, `pending` or `ignore`. I did not run the base commit to compare counts.
- **`git commit -n`:** both uses are disclosed in the commit messages, with reasons. My gate run covers the content.

Issues: CR 1 and CR 2 (code), CR 3 (a rule no test guards).

Points you asked about:

- **Leaks:** none found. The committed leak spec sets only logback to DEBUG. Pekko's own `loglevel` follows `LOG_LEVEL` in production but stays at INFO in that spec. I repeated the main paths with Pekko at DEBUG too, with the callback arriving over a real HTTP server: 264 Pekko DEBUG lines, no token, code, verifier or secret. Pekko prints `POST /oauth2/token Strict(265 bytes)`, never the body.
- **`slick` logger at INFO:** keep it. Slick DEBUG prints bound values for every feature. The only cost is no SQL trace through `LOG_LEVEL=DEBUG`.
- **RLS and GRANT:** sound. V171 is applied by a non-superuser with default privileges removed, and the fixture uses non-bypass roles. That spec runs a shortened copy of the claim SQL; the real statement runs as `helio_privileged` in `TwitchValidationSpec`.
- **Flag gate:** the driver checks the owner's flag before it touches the grant. A failed tier lookup reads as unavailable.
- **Pinned account, run error text, 422 / 503:** correct, and the committed mutation runs show the first two red when the rule is removed.
- **Refresh retries:** the refresh is a POST and Pekko's pool does not resend those (from my knowledge of Pekko, not tested here).

### Phase 3: UI Review — PASS

I drove the form with stubbed status answers in light and dark at 1440, 1100, 768 and 390 px (8 runs, all pass). Covered: connected, created but not read (submitted by keyboard), reconnect needed, disconnect (focus moves to Connect), list, detail, and the return landing with restored values. There was no horizontal overflow. The only console error is the session check's 401 before sign-in. I opened six of the screenshots. I did not click Preview on the detail panel. Screenshots: `E/shots/`.

### Overall: FAIL

### Change Requests

1. **`TwitchTokenProvider.scala`, `obtain` (the `Some((lease, _)) if !grant.leaseId.contains(lease)` case) and `refresh` (the `claimRefresh` = `false` branch).** A waiter treats any lease id other than the one it saw as "that refresh failed". When a dead holder's lease expires, one waiter claims a new lease and every other waiter fails.
   - Proof (`E/EvalProbeSpec.scala.txt` P1, output `E/probe1.txt`): 8 reads over two instances wait on an abandoned lease with 2 s left. One gets a token, 7 get `Unavailable`, and Twitch receives 1 refresh, which succeeds.
   - Fix: fail only when the lease was cleared. When a different, live lease is present, wait on that one. This sends no extra refresh. If a failed lease is replaced by a new read's lease, the waiter then follows the new one; adjust the sentence in D5 step 4 to say so.
   - Add that probe as a committed test, red first.
2. **`TwitchTokenProvider.scala`, `store` and the `case false` branch in `hold`.** If `storeRefreshed` commits but its reply is lost, the retry finds a new generation, returns `false`, and the code revokes the access token it just stored. The read then gets that revoked token.
   - Proof (P3): 1 refresh, 2 store attempts, 1 revoke, and the returned token is the revoked one.
   - It normally recovers through a 401 and one more refresh. That relies on a revoke leaving the refresh token valid, which design F8 does not state.
   - Fix: make the retry recognise its own write, for example by encrypting the pair once, reusing the same credential ids for every attempt, and answering `true` when the grant already points at them. Add a test.
3. **`TwitchGrantRepository.finishValidation`: the generation check has no test for the 401 case.** I made the `Invalid` update expire the access token whatever the generation. `TwitchValidationSpec` and `TwitchRefreshSpec` stayed green (`E/mut-gen.patch`, `E/mut-gen.txt`). My probe P4 went red with 2 refreshes instead of 1.
   - The existing "replaced grant" test passes without this check, because storing a new grant already clears the claim.
   - Add P4 (a refresh lands while a validation of the old token is still out, then the 401 arrives). Do the same for the late 200, which has the same check on `last_validated_at` and `login`.

### Non-blocking Suggestions

- Stale docs, worth fixing in the same round: the `HELIO_FEATURE_FLAGS` row in `helio-env-vars/SKILL.md` does not mention `twitchSource`, and both that row and `docs/feature-flags.md` ("Running the e2e specs that need Google Sheets") quote the old `scripts/e2e-backend.sh` flag string.
- `TwitchTokenLeakSpec`: add `override def testConfigSource = "pekko.loglevel = DEBUG"`, so it covers what `LOG_LEVEL=DEBUG` does in production.
- `TwitchTokenProvider.check` and `hold`: when a credential row vanishes, both answer "unavailable". D5 step 4 says to read the grant again. It is rare and the next read is right.
- `TwitchTokenValidationActor` has no spec. A short one (first pass after the interval, next pass after a failed one) would guard the hourly rule.
- Copy: when a reconnect is needed the text says "Reconnect" and the button says "Connect Twitch". "in about 1 seconds" is also possible.
- MINOR, not from this change: the source detail table shows "Nullable: no" for `title`, `category` and `started_at`, because no kind stores nullability.
