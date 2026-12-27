## Evaluation Report — EVAL_CYCLES=1 (evaluation-5.md)

Reviewed commit: `a87b89ddca3ec23e5f1e22d9647c0f3c746dceaf`, against base `3e0b46921` (resolved live; still the head of origin/main). Scope: everything since the PASS at `0810913cd`, with HEL-2274, HEL-2286, HEL-2268 and HEL-2270 merged in.

Evidence is under `/home/matt/Development/helio/.concertino/runs/HEL-2257/evidence/.concertino/scratch/HEL-2257/eval/`, called `E/` below.

### Phase 1: Spec Review — PASS

Issues: none.

- **Token handling is unchanged.** `git diff 690281079 HEAD` is empty for `services/twitch`, the grant repository, the Twitch routes, V171, `OAuthGrantStateStore` and `ConnectorCredentialRepository`. It is also empty for `TwitchWiring`, the validation actor, `TwitchConnectorDriver`, `TwitchMessages`, `PinnedExchange`, `EncryptedSecretBackend` and `DbContext`. From `0810913cd` to `690281079` only `evaluation-4.md` was added.
- **The branch's own edits are the ones stated.** I compared the branch's diff against main before and after the merge. Outside `openspec/`, only the `StorableJson` import, its two uses, and the HEL-2283 lines in docs/feature-flags.md differ.
- **The HEL-2283 text is correct:** the form shows nothing while the flag is off, Disconnect included.

### Phase 2: Code Review — PASS

Gates I ran myself on this commit:

| Gate | Result |
| --- | --- |
| lint, format:check, typecheck, frontend build | pass |
| jest | 1,427 root and 14,006 frontend tests, all pass |
| `sbt testFull`, all 10 shards | 1,503 suites; 16,018 passed, 0 failed, 26 canceled, 0 aborted |
| the 43 npm checks CI runs and the commit hook does not | pass |
| 13 more hook checks (schemas, openspec, spec-structure, scala-quality and others) | pass |
| e2e hel2257, hel2274, hel2181, hel2216, hel514, hel587 | 34 passed |

Issues: none.

**1. HEL-2274 and the `twitch:*` credential rows do not affect each other.**

- Every credential write in the Connector code goes by the exact id stored on that Connector's own row. The Twitch code deletes only the ids on the user's grant.
- My probe confirms it (`E/EvalProbe5.scala.txt`, `E/probe5.txt`). Refusing an address change without the credential, switching a Connector to no sign-in and deleting it all leave both token rows byte for byte the same. Disconnecting Twitch leaves another Connector's credential in place.

**2. Hostile text still holds.** `StorableJson.storableText` is the same rule, moved. `TwitchHostileTextSpec` passes unchanged. A Twitch snapshot that already holds a raw U+FFFF now reads back with status 200 and the character intact (same probe).

**3. The stored JSON guard** passes and scans the Twitch repository's folder. `TwitchConfigCodec` lies outside it and uses the plain parser, as the other source kinds do.

**4. Lists.** Main added no source kind, feature flag or user-owned table since `92dcc42bf`. The specs that hold those lists and the dev-data self-test pass.

**5. The executor's failed run (`run6/testfull.log`).**

- **`TwitchRefreshSpec`: the full disk explains it completely; there is no sign of a race.** At 17:57:09.966 its database refused the insert into `data_sources` with "could not extend file ... Disk quota exceeded". `POST /api/sources` therefore answered 500 where the test expects 201. The suite then aborted on the same error in the next test's setup. No refresh had started: the failure is in the first test's setup, before it expires a token.
- **The aborted suites:** every one I matched to its log lines failed on "Disk quota exceeded" or "No space left on device" between 17:56:17 and 17:58:23.
- **`ParquetHostileFileSpec`:** likely the same cause, but the log does not prove it. It failed three seconds after the first quota error, inside the same window. The child process answered "invalid file" (11) instead of "out of memory" (3), which fits a temporary copy cut short. It passed in my run.
- **This suite did not fill /tmp by itself in my run.** Usage peaked at 1.8 GB of 32 GB, less than 0.3 GB above where it started. Something else on the machine probably used the space.

### Phase 3: UI Review — PASS

Issues: none. I repeated my browser checks with stubbed replies in light at 1440 px and dark at 390 px: connected, created but not read, reconnect, disconnect, list, detail, return landing, and Twitch and S3 previews. All pass without overflow. The only console errors were the session check's 401 before sign-in and the 503 I stubbed.

### Overall: PASS

This verdict covers this commit only. V171 is still free on origin/main, whose highest migration is V170; check it again right before the merge.

### Non-blocking Suggestions

- none
