## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD `b344d08de0ca217ae6de0c7ebbb02bbd4a399c77`. I resolved the diff base live with `resolve-review-base.sh <wt> main origin` and got `933101537929b710b09cb8e26d2806fbf9439bfb`, which is `origin/main`. The diff is `git diff 933101537...HEAD`: 69 files, +2939/-270.

### What I verified (with evidence)

- **Spawn guard.** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=feature/rest-429-backoff-throttle/HEL-597`.

- **The squash neither dropped nor added anything.**
  - `git diff --stat f1fb62a71 e9b30fdfd`: the only differences are 4 openspec files (evaluation-2/3, skeptic-final-1, files-modified). There are no code differences.
  - `git diff e9b30fdfd b344d08de`: 26 R100 renames into `archive/2026-12-02-rest-rate-limit-backoff/`, `files-modified.md` deleted, and the spec sync. There are no code changes.
  - I compared the change content before and after the merge. I took `git diff 8d6033168 f98db045a` (the reviewed branch against its old base) and `git diff 933101537 f1fb62a71` (the merged branch against its new base), with index and hunk lines stripped. They differ in exactly one line: the `write.ts` import `CANONICAL_COLUMN_TYPES_LIST, INFERRED_SCHEMA_TYPES_NOTE`. That is the correct resolution of the conflict, because main's `INFERRED_SCHEMA_TYPES_NOTE` is used at `write.ts:88`.

- **AC1: a 429 with `Retry-After` is retried after the indicated delay.**
  - `RestRetrier.afterRetryable` (`RestRetry.scala`) computes the delay as the parsed `Retry-After` plus jitter, then `attempt` re-issues the request through `issueOnce`.
  - `RestRateLimitRetrySpec` covers this. The unpaged read sleeps `Vector(2100)` and returns rows `1,2` after 2 requests. The paged read retries page 2 and returns rows 1..6 after 4 requests.
  - `RestRateLimitPreviewSpec` covers a real run and a step preview: 2 requests and `rowCount 2`.

- **AC2: backoff is bounded and jittered, and exhaustion gives a curated error.**
  - Bounds: `maxRetries`, a cumulative `waited` checked against `maxWaitSeconds`, `budgetLeft`, and the throttle remainder. Each of these fails fast without sleeping.
  - Jitter is capped to the remaining room.
  - A retryable body is discarded unread (`RestRequestIssuer.issueOutcome`, the `retryable(code)` branch).
  - The exhaustion test asserts `Left("HTTP 429: still rate limited after 3 retries")` against a stub body of `SECRET-BODY-TEXT`.

- **AC3: the throttle is paced on a mocked clock.** With a 200 ms stub latency and `minIntervalMs: 500`, the request start times are exactly `Vector(0, 500, 1000, 1500)` and the sleeps are `Vector(300, 300, 300)`.

- **AC4 and AC6: non-429 responses behave as before.** The tests pin these texts exactly:
  - `HTTP 500: boom` and `HTTP 404: gone`, each with 1 request.
  - `HTTP 503: down` by default.
  - `HTTP 429: slow down` at `maxRetries: 0`.

  `issuePage` delegates with `_ => false`, so the interactive paths (preview, infer, test, `inferSchemaForConnector`) each make 1 request and return today's text. There is a test for this.

- **AC5: the ScalaTest coverage passes, run fresh.** I ran this on the lane DB with `-J-Xmx3g` and `nice -n 19`:

  ```
  sbt "testOnly com.helio.domain.connectors.Rest* …RestRateLimitConfigSpec …ProposalRestApiConfigSpec …ProposalRestRateLimitCarryoverSpec …RestRateLimitPreviewSpec"
  ```

  The run exited 0 with `Suites: completed 20, aborted 0` and `Tests: succeeded 230, failed 0`. All 16 REST connector specs, including the pre-existing driver and pagination specs, are among those 20 suites.

- **Driver additions (a) to (e) and constraints C1 to C3, read in the code.**
  - **C1:** `retryTiming` is the driver's last constructor parameter. `RestPagedFetch` takes `nowMillis`.
  - **C2:** `nowMillis` is `System.nanoTime/1e6`. `wallMillis` is used only for the HTTP-date parse.
  - **C3:** a throttle wait greater than or equal to `timeLeft` fails with `Request throttle: … more than the N s left in the paging time budget`.
  - **Deadline re-check:** `timeLeft` is re-read after every wait and before every attempt.
  - **Retries and `maxRequests`:** retries do not count against `maxRequests` (test: 4 pages under `maxRequests: 2`, 3 requests).
  - **Egress guard:** it runs on every attempt (the `flip.test` test).
  - **No blocking sleep:** the live sleep is `pekko.pattern.after`, and a scan test checks there is no `Thread.sleep`.

- **C4, file length.** I checked every changed non-JSON file over 380 lines. None grew: DataSourceProtocol 843→833, model.scala 1058→1003, SourceService 547→529, helioApi.ts 1665→1626, types.ts 1553→1533, write.ts 1189→1189, PipelineProposalService 711→711, AssistantProposalToolSchemas 655→655.

- **Mutations and red run.**
  - `evidence/mutation-M1..M10.txt` each name the file, the replaced text and the tests that fail. The evidence is self-authenticating: it rests on content, not mtimes.
  - `red-compile.txt` is a compile-only red. The behavioural red is carried by the mutations and by `red-cycle2.txt`.
  - I did not re-run the mutations, because that would mean modifying code. I accepted them on their content.

- **Specs synced.** `openspec/specs/rest-source-rate-limit/spec.md` matches the archived delta, apart from the header and Purpose lines. `rest-source-pagination` is updated: a 429 is now retried before the whole fetch fails.

- **helio-mcp and schemas.**
  - `npx jest helio-mcp/src --maxWorkers=3`: `88 passed, 1006 tests passed`.
  - `npm run check:schemas`: exit 0.

- **CI.** `gh pr checks 1338` shows everything passing, including `backend (0-3)`, `frontend`, `e2e (1-8)`, `security` and `ci-complete`. The PR's `headRefOid` is `b344d08de0ca…`.

- **UI.** There are no `frontend/**` changes, so the visual step does not apply.

### Verdict: REFUTE

The code is sound. Every AC traces to code and to tests that ran fresh, and the squash is faithful. The one defect is the contract documentation: this PR leaves the repo's checked-in API contract summary saying the opposite of what it now ships.

### Change Requests

1. **`CLAUDE.md:186` now contradicts the shipped behaviour, and `rateLimit` is not documented.**
   - The REST source `pagination` (HEL-1013) bullet still reads: "Any failure on any page (**including a `429`, never retried**) fails the whole fetch as `Page N: ...`".
   - After this PR, a 429 on any engine-read page is retried up to `maxRetries` (default 3) before it fails. The PR updated `openspec/specs/rest-source-pagination/spec.md` to say exactly that, but did not update the CLAUDE.md copy.
   - A `grep -rn "never retried\|no retry is made\|no backoff or retry"` over tracked docs, code and specs finds CLAUDE.md:186 as the only remaining stale statement.
   - CLAUDE.md's "API Contract / Key endpoints" list is what every agent reads to learn request shapes. HEL-1013 documented `config.pagination` there in the same PR (ac03389b5). A false "never retried" there is the "looks correct and is not" class that `MISTAKES.md` exists for.
   - **Fix:**
     - (a) Replace "(including a `429`, never retried)" with wording that matches the spec: a `429` (and a `503` with `retryOn503`) is first retried per `rateLimit`, and fails as `Page N: ...` only once retries are exhausted or refused.
     - (b) Add a short `rateLimit` (HEL-597) entry next to it. It should cover:
       - the shape `{maxRetries 0..10 =3, maxWaitSeconds 1..120 =60, retryOn503 =false, minIntervalMs 0..60000 =0}` (an unknown key is `400`);
       - which reads retry and throttle: run, dry run, auto-run, scheduled run, source sample and pipeline step/output preview;
       - which do not: create, infer, test, preview and the propose-time dry run;
       - that a retry is validated-then-dropped on infer/test;
       - fail-fast against `maxWaitSeconds` and the 120 s paging budget;
       - the contracts `schemas/sources/data-source.schema.json` and `schemas/pipelines/create-pipeline-request.schema.json`.
   - This is documentation only, with no code change. Put it in a new commit on this branch; that changes the head, so the gates must be re-established on the new SHA.

### Non-blocking notes

- An untracked `auditor-report.md` is in the archived change directory, and it is not in the commit. That is the auditor's business; I only note it.
- `files-modified.md` was deleted in the archive commit rather than moved. That is harmless.
- As round 1 noted, the live `pekko.pattern.after` sleep is not run in real time by any test. The idiom is standard, so I accepted it by reading the code.
- The sample route and step preview may outlive Pekko's 20 s request timeout while waiting on a `Retry-After`. The design (D2) and the PR body disclose this, and I accept it.
