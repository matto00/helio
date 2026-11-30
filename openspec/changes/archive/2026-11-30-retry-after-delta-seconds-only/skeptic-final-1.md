## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `84b849eb6e72fef3c4ee399c8ddb093e80014520`. The review base was resolved live with `resolve-review-base.sh`: `033d9ffd3701194959c716352df7953cbc56ffbd` (origin/main).

### What I verified (with evidence)

- **Spawn guard.** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=bug/retry-after-header-parsing/hel-1162`.
- **Diff scope.** `git diff BASE...HEAD --stat -- helio-mcp` shows 2 files, +53/-5. The only change outside tests is one hunk in `helio-mcp/src/httpClient.ts:378-387` (`retryAfterSeconds` and its doc comment). The backend-unreachable message is untouched. The diff adds no "credential" string. Every other file in the diff is under `openspec/changes/retry-after-delta-seconds-only/`.
- **Implementation.** The parser now returns `undefined` unless the raw header matches `/^[0-9]+$/`. It keeps the `Number.isFinite` guard, so a 400-digit string that overflows to Infinity also returns `undefined`. Dropping the `>= 0` check is sound because the regex rejects `-`. The call site (`httpClient.ts:306-317`) is unchanged: `undefined` selects `BASE_BACKOFF_MS * 2 ** attempt`, and the same value goes into `rateLimitError`.
- **Independent parse check (node, no files touched).** I ran the base and new parse logic side by side on each input:
  - `""`: base 0, new undefined
  - `" "`: base 0, new undefined
  - `"0x10"`: base 16, new undefined
  - `"1.5"`: base 1.5, new undefined
  - `"-1"`, `"abc"`, the overflow string and the HTTP-date: undefined in both
  - `"3"`: 3 in both
  - `"0"`: 0 in both

  So the blank, whitespace, hex and fractional cases are genuinely red on base. The `-1`, `abc` and overflow cases are guards that already passed on base, and the test comment labels them as guards honestly.
- **Red evidence.** The committed `red-run.txt` shows exactly the expected 5 failures: blank, whitespace, hex, fractional, and blank-on-every-429 (`Received: 0` for `retryAfterSeconds`). The summary line is `Tests: 5 failed, 827 passed`. Red commit 9fa0b5428 touches only the test file and the change dir. This matches my node check above.
- **Mutation sensitivity.** The committed mutation files show the tests kill each mutant:
  - Mutation a (base `Number()` parse): 6 failed.
  - Mutation b (`-?` allowed): 1 failed (negative).
  - Mutation c (fraction allowed): 1 failed (fractional).
  - Mutation d (anchors dropped): 3 failed (hex, negative, fractional).

  By reasoning, removing the `isFinite` guard turns the overflow case into an Infinity delay. That is over the budget and throws, so the `[1000]` assertion kills it too. The `abc` case cannot be killed by any plausible mutant, because every parse rejects it. It satisfies the literal AC 1 list, and it is labelled as a guard.
- **Fresh full suite (my own run).** `nice -n 19 npx jest --maxWorkers=3 helio-mcp/` from the worktree root exited 0: `Test Suites: 80 passed, 80 total; Tests: 832 passed, 832 total`. Output is in `/home/matt/Development/helio/.concertino/scratch/HEL-1162/skeptic-final-green.txt`.
- **AC 1** (`""`, `" "`, `"0x10"`, `"-1"`, `"abc"` fall back; `"3"` waits 3000 ms) is met. The evidence is in `httpClient.test.ts:160-204`:
  - The `it.each` fallback table asserts `slept` equals `[1000]` for every listed value, plus `"1.5"` and the overflow string.
  - The delta-seconds table asserts `"3"` gives `[3000]` and `"0"` gives `[0]`.
  - The blank-on-every-429 test asserts the backoff schedule `[1000, 2000, 4000, 8000]` and `retryAfterSeconds` undefined. This shows the ticket's back-to-back symptom is gone.
- **AC 2** (a Retry-After over the clamp does not spend all retries inside the window) is met on main by pre-existing tests, which I read and which pass in my run:
  - `"86400"` (`httpClient.test.ts:85`): `slept` is `[]`, 1 call.
  - `"59"` (`:101`): `slept` is `[]`, 1 call.
  - `"15"` repeated (`:118`): the sum of waits is at most `RATE_LIMIT_WAIT_BUDGET_MS`, and `slept` is `[15000, 15000]`.

  The behaviour is documented in the test comment at `:86-87`.
- **AC 3** (the error after exhausting retries includes the last Retry-After) is met by two pre-existing tests:
  - The `:101` test asserts `retryAfterSeconds === 59` and that the message contains `"retry after 59s"`. This is the budget-exhaustion path.
  - The `:206` test asserts `retryAfterSeconds: 1` after 6 calls. This is the attempt-cap path.

  Both paths build the error through one function, `rateLimitError`, from the current (last) response's parsed value.
- **Owner rulings.**
  - Delta-seconds only is honoured: fractional and HTTP-date values fall back, and there is an existing date test at `:146`.
  - No jitter was added.
- **Spec delta.** `specs/mcp-rate-limit-handling/spec.md` is an ADDED requirement. It refines the living spec's "no usable Retry-After" wording at line 11 and contradicts nothing there.

### Verdict: CONFIRM

### Non-blocking notes
- AC 3 is only ever exercised with a single repeated Retry-After value. No test sends a sequence of different values and asserts that the error reports the last one. The code reads the value from the current response, so this is correct by construction, but a future refactor that cached the first value would not be caught.
- An explicit `Retry-After: 0` on every 429 still produces back-to-back retries. That follows the "non-negative integer is honoured" ruling and is server-sanctioned, not a defect. It is worth one line in the PR body.
- Unparseable values now produce the error text "the backend sent no retry-after", which is slightly inaccurate when the backend did send a malformed one. This is cosmetic.
- `scripts/rateLimitRetry.ts:20` still accepts a fractional `retry after N.Ns`. That is harmless, because the client can no longer emit one.
