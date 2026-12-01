## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `b6de97e2be4491da3dc35b5fce69ad465cee4c44`. Diff base resolved live by `resolve-review-base.sh`: `0a56774530119cdd5557f50cf1857c227f1f3e85`.

### What I verified (with evidence)

- **Spawn-cwd guard:** `assert-cwd.sh` returned `READY ambient=/home/matt/Development/helio branch=task/mcp-long-call-timeout-floor/HEL-1912`.
- **The diff:** `git diff BASE...HEAD -- helio-mcp/` touches four files. In `httpClient.ts`, `MODEL_ROUTE_TIMEOUT_SECONDS` is renamed to `LONG_REQUEST_TIMEOUT_SECONDS` (120), and `postMultipart` gains an optional `options` parameter that it passes to `dispatch`. In `helioApi.ts`, `runPipeline` (line 905) and the content branch of `createCsvDataSource` (line 706) now pass `minTimeoutSeconds: LONG_REQUEST_TIMEOUT_SECONDS`. The new test file and the README make up the rest. A grep for the old name finds no remaining reference anywhere.
- **AC1, the floor:** the floor is computed in `dispatch` at `httpClient.ts:378`: `Math.max(this.timeoutSeconds, options?.minTimeoutSeconds ?? 0)`. The `max` is the same one ask and refinements already used. `runPipeline` passes the floor whether the run is dry or real. The `sourceUrl` branch of `createCsvDataSource` is a JSON post with no floor. `uploadImage` (`helioApi.ts:1030`) calls `postMultipart` without options, so it keeps the default.
- **Tests:** I ran `nice -n 19 npx jest --maxWorkers=3 helio-mcp/src/httpClient.longRequestTimeout.test.ts` myself, and 9 of 9 passed. The requests go through the real global `fetch` to a real `node:http` server on 127.0.0.1 that never answers. The timer is injected, so no test waits in real time. The tests check:
  - 120 s at the default configuration for real and dry `runPipeline` and for the CSV content upload;
  - 200 s when the configured value is 200;
  - 30 s for `listDataSources`, `uploadImage` and the CSV `sourceUrl` call (the regression tests).
- **Red first:** commit `245c5c3ea` contains only the test file and `red-run.txt`. In that run the three default-configuration floor tests fail and the other 6 pass.
- **Mutations:** I ran four mutations myself, one at a time, restoring each file with `git checkout` afterwards. `git status` afterwards shows only the evaluator's untracked `evaluation-2.md`, so the worktree is clean. Output is in `/home/matt/Development/helio/.concertino/scratch/HEL-1912/skeptic-mut-{1..4}.txt`.
  - M1: removed the floor from `runPipeline`. The real and dry `runPipeline` tests went red (2 failed).
  - M2: removed the floor from the CSV `postMultipart` call. The `createCsvDataSource({content})` test went red (1 failed).
  - M3: made `postMultipart` drop `options`. The `createCsvDataSource({content})` test went red (1 failed).
  - M4: gave every multipart call the floor by default. The `uploadImage` 30 s regression test went red (1 failed).
- **Wider gates:**
  - Full helio-mcp jest suite: 86 suites and 933 tests passed.
  - `npm run typecheck` in helio-mcp: exit 0.
  - eslint with `--max-warnings=0` on the three changed TS files: exit 0.
  - `prettier --check` on the four changed files: clean.
- **AC2, the README:** I checked each row against the code.
  - `ask_dashboard` calls `/api/dashboards/:id/ask` (`helioApi.ts:1340`; `tools/askHandlers.ts:13`).
  - `propose_patch_set` calls `/api/refinements` (`refinementHandlers.ts:36`; `helioApi.ts:1145`).
  - `run_pipeline` and `create_csv_data_source` with `content` match the code as described under AC1.
  - The "everything else" row is right for `sourceUrl`, `upload_image` and `apply_pipeline_proposal`; the last is a plain `post` at `helioApi.ts:1179`.
  - The note that 429 sleeps do not count is true: `attemptOnce` starts a fresh timer on every attempt (`httpClient.ts:485`).
  - The README names the env var and states that the server may still finish the work after a client timeout.
- **Constraints:**
  - No line added under `helio-mcp/src` contains "credential" (the grep of the diff's `+` lines exits 1).
  - `git diff --stat` shows no change to `helio-mcp/src/config.ts`, `helio-mcp/src/httpConfig.ts`, `infra/` or `scripts/`.
  - `httpClient.ts` was not split; only 11 lines changed.
- **UI:** none. This is a client-only helio-mcp change, so I started no servers and skipped the design-standard step.

### Verdict: CONFIRM

### Non-blocking notes
- `runPipeline` makes a follow-up `GET /api/pipelines/:id` for the summary, and that request keeps the default timeout. This is correct, since the GET is a cheap read. The README row could still say the floor covers the run request only.
- The limit applies to each attempt, so a request retried after a 429 can take longer in total than the stated limit. The README's 429 note implies this but does not say it outright.
