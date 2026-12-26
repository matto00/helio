## Evaluation Report — EVAL_CYCLES=1 (evaluation-2.md)

Reviewed commit: `381ec4a64888d1fc3a2d9992d460c20599dd83b0`, against base `20e0bbe36` (resolved live). HEL-587 is merged in; HEL-604 is not. Scope: the changes since `62944f490` and what they can affect.

Evidence is under `/home/matt/Development/helio/.concertino/runs/HEL-2257/evidence/.concertino/scratch/HEL-2257/eval/`, called `E/` below.

### Phase 1: Spec Review — PASS

Issues: none.

- **CR 1 (reads waiting on a dead backend's lease):** fixed. A waiter fails only when the lease was cleared, and waits on any lease that takes its place. D5 step 4 says so. The new test runs 8 reads over two instances: all get a token, with one refresh.
- **CR 2 (lost commit reply):** fixed. The tokens are encrypted once, every attempt writes the same credential ids, and an attempt that finds them already stored answers success. The test asserts one refresh, no revoke, and that the read gets the stored token.
- **CR 3 (generation check in `finishValidation`):** both the late 401 and the late 200 now have a test. `mut-validation-generation.txt` shows both red with the check removed.
- The red runs for CR 1, CR 2 and the vanished-row change are in `eval1-red-backend.txt`; the button label's is in `eval1-red-jest.txt`.
- The non-blocking items from evaluation 1 are done: docs, leak spec with Pekko at DEBUG, vanished credential rows, an actor spec with a mutation run, and the two copy points. "Nullable: no" is left as a follow-up, as agreed.
- Tasks 5.12 and 6.2 are still open as expected, with nothing pending or skipped in their place.

### Phase 2: Code Review — PASS

Gates I ran myself on this commit:

| Gate | Result |
| --- | --- |
| lint, format:check, typecheck, frontend build | pass |
| jest | 1,427 root and 13,844 frontend tests, all pass |
| `sbt testFull`, all 10 shards | 1,455 suites; 15,650 passed, 0 failed, 26 canceled (the same number as in evaluation 1) |
| schemas, openspec, spec-structure, scala-quality | pass |
| e2e hel2257, hel587, hel2181, hel514 | 29 passed |

Issues: none.

Points you asked about:

- **An encryption failure now ends the refresh at once:** acceptable. Encryption is local work with a key read from the environment, and the same key has just decrypted the old refresh token. A retry a moment later would fail the same way. If it ever happened after Twitch had rotated the token, the user would have to reconnect, as with a process death (D5).
- **Overlapping store attempts:** the assumption holds. I tested it (`E/EvalProbe2.scala.txt`, `E/probe2.txt`). An attempt that meets an uncommitted earlier one waits for the row lock and then recognises the stored tokens. In 25 rounds of four overlapping attempts, all reported success and exactly two credential rows remained. No change is needed; the probe can be added as a test if wanted.
- **Merge with HEL-587:** `useSourcePreview` takes the same path for `rest_api`, `gcs`, `s3` and `twitch`, and the newest-file line shows only when the reply names a file.

### Phase 3: UI Review — PASS

Issues: none.

With stubbed replies, in light at 1440 px and dark at 390 px:

- A Twitch preview shows its rows and no file line. A 503 on reload shows the Twitch message.
- An S3 "newest" preview still shows its rows and the file name.
- The form offers "Reconnect Twitch" when a reconnect is needed.
- There was no overflow on the preview page. The only console errors were the session check's 401 before sign-in and the stubbed 503.

My first run of this script failed twice. One was my mistake: the button reads "Reload" after the first preview. In the other, the login page's email field did not appear within the test's 2-minute limit, just after the dev server had started. I did not find the cause. It did not recur in the rerun or in the 29 e2e tests.

### Overall: PASS

This verdict covers this commit only. After HEL-604 is merged in, look again at the V171 source type list, the `connector-registry` delta (task 6.2) and the files both changes edit. Task 5.12 waits for HEL-2265.

### Non-blocking Suggestions

- none
