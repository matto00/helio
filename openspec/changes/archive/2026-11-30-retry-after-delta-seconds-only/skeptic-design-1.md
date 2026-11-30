## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD 033d9ffd3701194959c716352df7953cbc56ffbd (main; the change dir is still untracked planning artifacts only).

### What I verified (with evidence)

- **Spawn cwd**: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=bug/retry-after-header-parsing/hel-1162`.
- **Premise (the bug is real on main)**: `helio-mcp/src/httpClient.ts:381-385`. `retryAfterSeconds` returns `Number(header)` when it is finite and `>= 0`. So `""` and `" "` give 0, `"0x10"` gives 16 and `"1.5"` gives 1.5. `"-1"` and `"abc"` already fall back (`-1 < 0`, `NaN`). `dispatch` (L306-310) uses `retryAfterSeconds * 1000`, or else `BASE_BACKOFF_MS * 2 ** attempt`.
- **AC 2 is met on main**: `RATE_LIMIT_WAIT_BUDGET_MS = 30_000` (L112). At L313-318, a wait that would overrun the budget throws at once, with no sleep and no re-send. Tests covering it: "surfaces an absurd Retry-After immediately…" (86400 gives `slept []`, 1 call) and "surfaces a near-timeout Retry-After (59s)…" (`slept []`, 1 call). The 60 s clamp the ticket refers to no longer exists.
- **AC 3 is met on main**: `rateLimitError` (L389-405) sets `HelioRateLimitError.retryAfterSeconds` from the current (that is, the last) 429 and puts `retry after ${N}s` in the message. Tests covering it: the 59s test asserts the field `59` and the message `retry after 59s`. "gives up after the attempt budget…" exhausts 6 attempts and asserts `retryAfterSeconds: 1`.
- **Fresh run of those tests on main**: I ran `nice -n 19 npx jest --maxWorkers=3 helio-mcp/src/httpClient.test.ts` from the worktree root and got `Tests: 24 passed, 24 total`, exit 0. Output is in `/home/matt/Development/helio/.concertino/scratch/HEL-1162/skeptic-design-httpClient-main.txt`. Before that I ran `npm ci --ignore-scripts` at the worktree root, because root `node_modules` was missing. That touched only gitignored deps, and I skipped husky's `prepare` on purpose.
- **Injected sleep seam**: the harness at `httpClient.test.ts:41-59` records `slept` through an injected `sleep` that resolves at once. The `reply()` stub's `headers.get` uses `??`, so `""` and `" "` reach the client unchanged. The planned tests 1.1-1.3 need no real timers.
- **The planned tests go red on main** (traced through the code):
  - 1.1: `""` gives 0, `" "` gives 0, `"0x10"` gives 16000 and `"1.5"` gives 1500. All four miss the expected `[1000]`, so they are red. `"-1"` and `"abc"` already give `[1000]`, so they are green on main (see notes).
  - 1.2: `"3"` gives `[3000]` and `"0"` gives `[0]`. Both are positive controls, green on main.
  - 1.3: a blank header on every response gives `slept [0,0,0,0,0]` and `retryAfterSeconds 0`, against the expected `[1000,2000,4000,8000]` and `undefined`, so it is red. The expected schedule matches the existing no-header test (budget arithmetic: 15000 + 16000 > 30000 means a throw on the 5th attempt).
- **The mutation list against the planned cases**, assuming the implementation in task 2.1 (a `/^[0-9]+$/` check plus only a `Number.isFinite` guard):
  - (a) Restoring `Number()`: the `""`, `" "` and `"0x10"` cases and 1.3 go red.
  - (b) Allowing a leading `-`: `"-1"` gives `slept [-1000]`, so it goes red.
  - (c) Allowing a fractional part: `"1.5"` gives 1500, so it goes red.
  - (d) Removing the anchors: `"0x10"`, `"-1"` and `"1.5"` all match, so they go red.
  - Every mutation is caught by at least one planned case.
- **Contracts**:
  - `scripts/rateLimitRetry.ts:20` matches `retry after (\d+(?:\.\d+)?)s`. Integer-only output still matches, so nothing breaks.
  - The spec delta is an ADDED requirement. It is consistent with the existing `openspec/specs/mcp-rate-limit-handling/spec.md` wording, "a usable `Retry-After`".
  - The existing HTTP-date test (L146) already covers the date fallback.
  - No schema or API contract is affected.
- **Consistency and scope**:
  - proposal, design, tasks and spec agree.
  - The owner rulings (C1: delta-seconds only, C2: no jitter) are carried as standing constraints.
  - AC 1 is covered by 1.1 and 1.2, and AC 2 and AC 3 by 3.2 (cite and run).
  - There are no TODO or TBD items, and no scope drift beyond `retryAfterSeconds` plus tests.
  - The HEL-1904 line and the "credential" word ban are both called out.
- **Other Retry-After parsers**: grep of `helio-mcp/src` and `helio-mcp/scripts` finds no second `Retry-After` parser. The other files only contain stubs, prose, or `httpApp.ts` *sending* `"5"`.

### Verdict: CONFIRM

### Non-blocking notes

1. **Not every case can go red first.** `"-1"` and `"abc"` already fall back on main, so in the red run they will pass. The executor should label them as characterization or guard cases, not as red-first evidence. The red-first proof rests on `""`, `" "`, `"0x10"` and `"1.5"`, plus 1.3. No mutation in 3.1 turns `"abc"` red. That is acceptable, since no plausible regex loosening accepts letters, but it should be stated honestly as an unmutated guard.
2. **Mutation (b) only goes red if the `>= 0` guard is dropped.** Task 2.1 says to keep only `Number.isFinite`. If the executor also keeps the current `seconds >= 0` check, mutation (b) becomes equivalent (`"-1"` still falls back) and cannot be shown red. Either drop `>= 0` (the regex makes it redundant) or record (b) as an equivalent mutant with that reason. Do not quietly swap in a different mutation.
3. **How to run the helio-mcp tests.** `helio-mcp/package.json` has no `test` script. Its tests run under the root `jest.config.cjs`, from the worktree root: `nice -n 19 npx jest --maxWorkers=3 helio-mcp/` for the full helio-mcp set. Root `node_modules` is now installed with `--ignore-scripts`.
4. **Possible extra case.** A single case for the large-digit-string fallback (design decision 3, `Infinity` falls back) would pin the `Number.isFinite` guard. It is optional.
