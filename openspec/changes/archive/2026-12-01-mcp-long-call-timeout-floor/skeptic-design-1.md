## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 0a56774530119cdd5557f50cf1857c227f1f3e85 (change dir untracked, planning only).

### What I verified (with evidence)

- **Spawn-cwd guard**: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=task/mcp-long-call-timeout-floor/HEL-1912`.
- **Mechanism exists as described**: `helio-mcp/src/httpClient.ts:377` computes
  `Math.max(this.timeoutSeconds, options?.minTimeoutSeconds ?? 0)`; `HelioRequestOptions.minTimeoutSeconds` at :235;
  `post()` already takes `options` (:300s); `postMultipart(path, form)` at :329 takes no options and calls
  `dispatch(url, init)` with none. Design's Context section is accurate.
- **Current floor callers**: `MODEL_ROUTE_TIMEOUT_SECONDS` (httpClient.ts:174) referenced only at helioApi.ts:25 (import),
  :1143 (`proposePatchSet`), :1340 (`askDashboard`). Repo-wide grep (excluding archive/this change) finds no other
  importer, so the no-alias rename (Decision 3) is safe.
- **runPipeline** (helioApi.ts:898-920): one `post(.../run, undefined, dry ? {dry:"true"} : undefined)` with no options,
  then a summary GET and possibly `listPipelineSteps`. Dry and real share the one POST, so a single
  `minTimeoutSeconds` covers both, as the plan says. Only caller: tools/write.ts:653 (`run_pipeline`).
- **CSV upload**: `createCsvDataSource` (helioApi.ts:688-707) has a JSON `post` branch for `sourceUrl` and a
  `postMultipart` branch for `content`. `postMultipart`'s only other caller is `uploadImage` (:1027). Decision 2
  (per-call opt-in, not a route list) correctly keeps `uploadImage` on the default.
- **AC coverage**: AC1 -> tasks 2.1-2.4; AC2 (README) -> 4.1-4.3; AC3 red-first .txt -> 1.3; AC4 mutations (each
  route dropped -> red; non-floor regression) -> 1.2 + 3.2 (plus an extra `postMultipart`-always-floor mutation that
  makes the `uploadImage` guard failable); AC5 real `node:http` server + injected timer -> 1.1 / Decision 5. Red is
  real: on the unchanged tree run_pipeline and CSV content record 30 000 ms, not 120 000.
- **Tool names** in the planned README table (`run_pipeline`, `create_csv_data_source`, `upload_image`,
  `ask_dashboard`, `propose_patch_set`, `apply_pipeline_proposal`) all exist in the `registerTool` registrations
  under `helio-mcp/src/tools/*.ts`.
- **README targets exist**: the two env-var rows at README.md:47 and :130 both say "ask and refinements use at least
  120" — exactly the two rows task 4.2 repoints.
- **Spec delta**: `openspec validate mcp-long-call-timeout-floor --strict` -> valid. The MODIFIED requirement header
  matches the live `openspec/specs/mcp-http-request-robustness/spec.md:33` exactly, and the original "Ask is not cut
  at 30 seconds" scenario is retained. No contradiction with the "Per-request timeout" requirement.
- **Scope**: no config.ts/httpConfig.ts, deploy-script, or httpClient split planned; "credential" non-occurrence
  is an explicit task (3.3). `apply_pipeline_proposal` deliberately left at default and documented, follow-up
  triaged — consistent with the ruling's literal scope.
- **Contract updates**: client-only timeout change; no API/schema shape changes, so no schema delta needed.

### Verdict: CONFIRM

### Non-blocking notes

- The ticket, design (Decision 5) and tasks (1.1, 1.2, 2.4) call the method `createCsvSource`; the real name is
  `HelioApi.createCsvDataSource` (helioApi.ts:688). There is only one CSV-create method, so this is unambiguous, but
  the tests and PR text should use the real name.
- design.md says helio-mcp jest is configured by `helio-mcp/jest.config.cjs`; that file does not exist — the config is
  the repo-root `jest.config.cjs` (which collects `helio-mcp/src/**`). The design already tells the executor to
  verify the invocation; do so.
- The spec requirement keeps the title "Model-backed routes get a longer timeout" while now covering non-model routes
  — the same staleness Decision 3 fixes for the constant. Renaming would need a RENAMED delta; acceptable to leave,
  optional to fix.
- For the run_pipeline red/green test, assert on the FIRST recorded timer (the POST); the follow-up summary GET is a
  separate request that should record the default if the test lets the POST answer.
