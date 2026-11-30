## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: 84b849eb6e72fef3c4ee399c8ddb093e80014520. The diff base was resolved live with resolve-review-base.sh: 033d9ffd3701194959c716352df7953cbc56ffbd.

### Phase 1: Spec Review — PASS
Issues: none

- AC 1 is met. `helio-mcp/src/httpClient.test.ts` adds a table test showing that `""`, `" "`, `"0x10"`, `"-1"`, `"abc"`, `"1.5"` and a 400-digit overflow string each lead to `slept == [1000]`. It also checks that `"3"` gives `[3000]` and `"0"` gives `[0]`. A blank header on every 429 gives `[1000, 2000, 4000, 8000]` with `retryAfterSeconds` undefined.
- AC 2 is met by existing tests, with no code change:
  - "surfaces an absurd Retry-After immediately" (86400: no sleep, 1 call).
  - "surfaces a near-timeout Retry-After (59s) at once" (no wait, no re-send).
  - "never spends more than the wait budget across repeated 429s".

  All three pass in my fresh run.
- AC 3 is met by existing tests:
  - The 59s test asserts that `retryAfterSeconds === 59` and that the message contains "retry after 59s".
  - "gives up after the attempt budget" asserts `retryAfterSeconds: 1` after 6 calls.

  Both pass.
- Constraints:
  - C1 (delta-seconds only) is honoured: the regex is `/^[0-9]+$/` on the raw header with no trim, so fractional and HTTP-date values fall back. An existing test covers the date form.
  - C2 (no jitter) is honoured: no jitter is added.
- Scope:
  - The only code changes are in `retryAfterSeconds` and its doc comment, plus the tests.
  - The backend-unreachable message is untouched: the diff has one hunk in httpClient.ts.
  - The diff adds no instance of "credential" under helio-mcp/src. Every existing match predates this change.
- Every task is ticked, and the tasks match the implementation. The spec delta (`mcp-rate-limit-handling`) matches the behaviour.

### Phase 2: Code Review — PASS
Issues: none

These are my own fresh runs in WORKTREE_PATH. The raw output is in /home/matt/Development/helio/.concertino/scratch/HEL-1162/eval1/.

- Full helio-mcp jest suite (`nice -n 19 npx jest --maxWorkers=3 helio-mcp/`): 80 suites, 832 tests passed.
- eslint `--max-warnings=0` on both changed source files: clean.
- prettier `--check` on the changed sources and the change dir: clean.
- `helio-mcp` `npm run typecheck`: exit 0.
- Red-first check: I put the base (033d9ffd3) httpClient.ts under the HEAD tests. 5 tests failed: blank, whitespace, hex, fractional, and blank-on-every-429. That matches the committed red-run.txt (5 failed, 827 passed). Red commit 9fa0b5428 contains no httpClient.ts change.
- Mutations I re-ran myself, each reverted afterwards (`git status` was clean after):
  - Anchors dropped (`/[0-9]+/`): 3 tests failed (hex, negative, fractional). This matches mutation-d-anchors.txt.
  - Leading minus accepted (`/^-?[0-9]+$/`): 1 test failed (negative). This matches mutation-b-drop-nothing.txt.
- Code quality: the change is small and readable, the `Number.isFinite` guard is kept, and the doc comment is accurate. Removing the `>= 0` check is sound because the regex rejects `-`.

### Phase 3: UI Review — N/A
No file in the diff matches `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**`. The spec delta lives under `openspec/changes/`, not `openspec/specs/`. I started no servers.

### Overall: PASS

### Non-blocking Suggestions
- The `"abc"` and overflow guard cases are characterization tests that no mutation kills. The executor discloses this honestly in tasks.md, so no action is needed.
- PR body: state the behaviour change that a third-party fractional or date `Retry-After` now gets exponential backoff, as design.md Risks says.
