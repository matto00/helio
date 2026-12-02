## Skeptic Report — final gate (round 3, skeptic-final-3.md)

Reviewed HEAD `2a1e73681bf2b0f262f4d4412ebf8f83a8cb8433`. I resolved the base live with `resolve-review-base.sh <wt> main origin`, which exited 0 and returned `933101537929b710b09cb8e26d2806fbf9439bfb`. That is the merge-base with `origin/main`. I ran it again after `git fetch origin main` and got the same SHA. `git diff 933101537...HEAD` covers 72 files, +3049/-271.

### What I verified (with evidence)

- **Spawn guard.** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=feature/rest-429-backoff-throttle/HEL-597`.

- **Round 2's change request is resolved.**
  - `git diff b344d08de 2a1e73681 --stat` shows three files: `CLAUDE.md` (+2/-1), plus the committed `auditor-report.md` and `skeptic-final-2.md`. No code changed.
  - The pagination bullet at `CLAUDE.md:186` no longer says "including a `429`, never retried". It now says that a `429`, and a `503` with `retryOn503`, is "first retried per `rateLimit` below".
  - A new `rateLimit` (HEL-597) bullet documents:
    - the shape, bounds and defaults: `maxRetries` 0..10 default 3, `maxWaitSeconds` 1..120 default 60, `retryOn503` default false, `minIntervalMs` 0..60000 default 0, and that an unknown key or bad value is `400`;
    - which reads retry (engine reads) and which make a single request (create, infer, test, the preview route, the propose-time dry run);
    - that infer and test validate `rateLimit` and then drop it;
    - `Retry-After` handling (seconds or HTTP-date) with jitter, otherwise backoff, and no `Thread.sleep`;
    - that the egress guard runs on every retry and that a retry is not counted against `maxRequests`;
    - the fail-fast bounds and the curated message;
    - the two schema contracts.
  - I checked each statement against the code and against `openspec/specs/rest-source-rate-limit/spec.md`:
    - `RestRateLimit.parse` (bounds, unknown key, defaults 3/60);
    - `RestRetrier` (the `retryable` predicate, `parseRetryAfterMillis`, `backoffBaseMillis`, the `allowance`/`budgetLeft` fail-fast, `pekko.pattern.after`);
    - `RestEphemeral.from` (`validateTuning`, then drop);
    - `issuePage`, which delegates with `_ => false`;
    - `ProposalRateLimit` wired into `PipelineProposalAnalyze` and `validateRestConfig`;
    - helio-mcp `restRateLimitSchema` (`.strict()`) and `write.ts:334/348`.

    Every statement matches the code and the spec.
  - Grepping docs, specs, backend main and helio-mcp for "never retried" finds only unrelated hits (dataset conflicts, the email sender, step locks). No stale 429 wording remains.
  - `npx prettier --check CLAUDE.md` and the archived `*.md` files: all files use Prettier style.

- **AC trace, re-derived from the code rather than from earlier reports:**
  - **AC1** (a 429 is retried after `Retry-After`): `RestRetrier.afterRetryable` takes the parsed `Retry-After` plus jitter, then `attempt` re-issues the request through `issueOnce`.
  - **AC2** (bounded and jittered backoff, curated error on exhaustion):
    - Bounds: `maxRetries`, a cumulative `waited` checked against `maxWait`, and `budgetLeft`. Each fails fast without sleeping.
    - Jitter is capped to the remaining room.
    - On exhaustion the error is `HTTP <code>: still rate limited after N retries`.
    - The body of a retryable response is discarded unread (`RestRequestIssuer.issueOutcome`).
  - **AC3** (throttle paced on a mocked clock): `RestRetryTiming` is injected, and `lastStart + interval` gates each request start.
  - **AC4 and AC6** (non-429 behaviour unchanged): when `retryable(code)` is false, the response goes to the unchanged `RestResponseReads.errorText` branch.
  - **AC5** (ScalaTest coverage): see the fresh run below.
  - **Driver additions (a) to (e):**
    - (a) `timeLeft` is re-read after every wait and before every attempt, and retries are not counted against `maxRequests`.
    - (b) Interactive paths make a single request.
    - (c) `Retry-After` delta-seconds saturate at more than 12 digits and fail fast against `allowance`.
    - (d) `guardedPoolSettings` runs on every `issueOutcome`.
    - (e) No `Thread.sleep`.

- **Fresh gates at this HEAD,** run on the lane DB with `nice -n 19` and `-J-Xmx3g`:
  - `sbt "testOnly com.helio.domain.connectors.Rest* …RestRateLimitConfigSpec …ProposalRestRateLimitCarryoverSpec …RestRateLimitPreviewSpec"`: `Suites: completed 19, aborted 0` / `Tests: succeeded 216, failed 0`.
  - `sbt "testOnly com.helio.api.protocols.pipelines.ProposalRestApiConfigSpec"`: `Suites: completed 1` / `Tests: succeeded 14, failed 0`.
  - Together that is 20 suites and 230 tests, which matches round 2's count. My first invocation used a wrong package for `ProposalRestApiConfigSpec`, so I re-ran that suite on its own rather than accept a lower count.
  - `cd frontend && npm ci` exited 0. `npx jest helio-mcp/src --maxWorkers=3`: `Test Suites: 88 passed`, `Tests: 1006 passed`.
  - `npm run check:schemas`: "AssistantProposalToolSchemas.scala in sync with schemas/ (14 surfaces checked)", with no failures.

- **Mutation and red evidence.** `evidence/mutation-M1..M10.txt` and `red-*.txt` are unchanged from round 2, where they were accepted on content (they are self-authenticating and do not rest on mtimes). I did not re-run them, because doing so would modify code.

- **UI.** There are no `frontend/**` changes, so the visual step does not apply.

- **Can it merge? No.** I checked with `gh pr view 1338 --json headRefOid,state,mergeable`.
  - The PR is at `2a1e73681…` and is `OPEN`, but `mergeable` is `CONFLICTING`.
  - `origin/main` has moved since the base. It now includes `589d0efa8` HEL-534 and `7ac718671` HEL-1945, "Split helio-mcp files over 400 lines".
  - `git merge-tree --write-tree --name-only HEAD origin/main` reports content conflicts in `helio-mcp/src/helioApi.ts`, `helio-mcp/src/tools/write.ts` and `helio-mcp/src/types.ts`. These are the three files this PR edits to add the `rateLimit` types and the tool wiring. HEL-1945 turned them into facades over new split modules (for example `helio-mcp/src/apiTypes/*`).
  - `gh pr checks 1338` lists only the four CodeQL `Analyze` jobs, all `pending`. The main CI workflow (backend shards, frontend, e2e, `ci-complete`) has no run at this head. The conflict is the likely reason.

### Verdict: REFUTE

The content is sound, and round 2's documentation defect is fixed and accurate. But the reviewed head cannot ship. It conflicts with `main` in exactly the helio-mcp files where this PR's `rateLimit` surface lives, and it has no CI run at this head. Resolving the conflict means re-placing the PR's helio-mcp additions into HEL-1945's split modules. That is a real code change, so it needs its own gates and review. A CONFIRM at `2a1e73681` would certify a commit that will never be the one merged.

### Change Requests

1. **Bring the branch up to date with `origin/main` (7ac718671 or later) and resolve the conflicts in `helio-mcp/src/helioApi.ts`, `helio-mcp/src/tools/write.ts` and `helio-mcp/src/types.ts`.**
   - Re-home this PR's helio-mcp additions in HEL-1945's split layout, keeping the facades as facades:
     - the `rateLimit?: RestRateLimitInput` field on the REST source create input (previously `types.ts:496`);
     - the `restRateLimitSchema` wiring and the `rateLimit` pass-through in `create_rest_data_source` (previously `write.ts:334` and `write.ts:348`);
     - whatever `helioApi.ts` now delegates to.
   - Do not grow any file back past ~400 lines. That would undo HEL-1945 and break the owner's fix-in-PR rule.
   - `SourceService.scala` (HEL-534) merged automatically. Still confirm it compiles and that the `validateTuning` call there survived.
   - Then re-run, with output pasted:
     - `npx jest helio-mcp/src`, including `restRateLimitSeam.test.ts`;
     - `npm --prefix helio-mcp run typecheck`;
     - `npm run check:schemas`;
     - the REST rate-limit sbt shard above.
   - Let the PR's full CI go green on the new head, then re-gate (evaluator, then a fresh skeptic) on that SHA.

### Non-blocking notes

- `CLAUDE.md`'s new bullet says "a wait that exceeds `maxWaitSeconds`". The code and spec bound the cumulative wait across retries. The wording is loose but not wrong, because the refused wait is the one that exceeds the remaining allowance. "a wait that would push the total past `maxWaitSeconds`" would be more exact.
- As in earlier rounds, no test exercises the live `pekko.pattern.after` sleep in real time. I accepted it by reading the code.
