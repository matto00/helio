## Context

`HelioHttpClient.dispatch` (`helio-mcp/src/httpClient.ts`) computes each request's timeout as
`Math.max(this.timeoutSeconds, options?.minTimeoutSeconds ?? 0)`, where `this.timeoutSeconds` is
`HELIO_API_TIMEOUT_SECONDS` (1..300, default 30) and `minTimeoutSeconds` is an optional per-call
`HelioRequestOptions` field. Today only `helioApi.ts` callers pass it, all with
`MODEL_ROUTE_TIMEOUT_SECONDS = 120`... precisely two callers: `proposePatchSet` (`/api/refinements`)
and `askDashboard` (`/api/dashboards/:id/ask`) (verified by grep of `minTimeoutSeconds` in
`src/*.ts`). So the floor already
combines as max(configured, 120): a configured 200 wins over the floor. That is the rule this change
reuses verbatim.

`post()` already accepts `options`; `postMultipart(path, form)` does not, and calls
`dispatch(url, init)` with no options. `runPipeline` calls `post(path, undefined, query)` with no
options. `postMultipart` has two callers: `createCsvDataSource` (content branch, CSV) and `uploadImage`.

Tests: HEL-1163's `httpClient.timeout.test.ts` injects `startTimer` and records the requested
duration; HEL-1911's `httpClient.bodyRead.test.ts` runs against a real local `node:http` server.
helio-mcp jest is collected by the repo-root `jest.config.cjs` (per the design-gate skeptic) (the executor verifies the exact
invocation from the repo root and the gate-selection docs before relying on it).

## Goals / Non-Goals

**Goals:**
- `run_pipeline` (dry and real) and the CSV content upload get max(configured, 120 s).
- Every other call keeps the configured timeout (pinned by a regression test).
- README documents every call's timeout in one place.

**Non-Goals:**
- No change to `config.ts`/`httpConfig.ts` (HEL-1917 lane) or the 1..300 range.
- No split of `httpClient.ts` (HEL-1913).
- No change to `infra/deploy-mcp.sh`, no MCP deploy.
- `apply_pipeline_proposal` and `/api/proposals/apply` also run a pipeline synchronously but are not
  named by the owner ruling; they keep the default and are documented as such in the README. Raised
  as a follow-up triage at Delivery, not folded in here.
- `uploadImage` keeps the default (images are small; not in the ruling).
- No server-side cancellation of work after a client timeout.

## Decisions

1. **Reuse `minTimeoutSeconds`, no route list.** The floor stays opt-in per call site in
   `helioApi.ts`, exactly as ask/refinements do it, rather than a path-pattern list inside
   `httpClient.ts`. Alternative (match paths in `dispatch`) rejected: it couples the transport to
   route strings and would also catch the image upload through `postMultipart`.
2. **`postMultipart(path, form, options?: HelioRequestOptions)`**, forwarded to `dispatch`. Only the
   CSV branch passes the floor, so `uploadImage` is unaffected.
3. **Rename the constant** `MODEL_ROUTE_TIMEOUT_SECONDS` -> `LONG_REQUEST_TIMEOUT_SECONDS` (value 120)
   and update every reference (src and tests), with its doc comment listing the four call sites. The
   old name would be false once it covers non-model routes. No alias is kept (no external consumer;
   helio-mcp is an app, not a library -- the executor greps to confirm no other importer).
4. **`runPipeline`'s follow-up summary GET keeps the default.** Only the run POST is long; the read
   after it is an ordinary read.
5. **Tests.** A new spec file (e.g. `httpClient.longRequestTimeout.test.ts`) drives `HelioApi.runPipeline`
   (dry and real) and `HelioApi.createCsvDataSource({content})` against a real local `node:http` server that
   accepts the request and never answers, with the injected `startTimer` double recording the
   requested duration and firing on demand (no real waiting). Assertions: the recorded duration is
   120 000 ms at the default config; with `requestTimeoutSeconds: 200` it is 200 000 ms; firing the
   timer yields `HelioTimeoutError` naming 120; a regression case (e.g. `getPipelineSummary`/a plain
   GET, `uploadImage`, and `createCsvDataSource({sourceUrl})`) records 30 000 ms. Red first: run on the
   unchanged tree, commit the output as `.txt`. Mutations: remove the floor from `runPipeline`, then
   from the CSV branch (each separately) -> the matching test goes red; make `postMultipart` always
   apply the floor -> the `uploadImage` regression goes red.
6. **README.** One "Request timeouts" section (under Configuration) with a table: call (tool / route)
   -> timeout. Rows: ask_dashboard, propose_patch_set (refinements), run_pipeline, create_csv_data_source
   with `content` -> max(`HELIO_API_TIMEOUT_SECONDS`, 120); everything else (including
   create_csv_data_source with `sourceUrl`, upload_image, apply_pipeline_proposal) ->
   `HELIO_API_TIMEOUT_SECONDS` (default 30, 1..300). Plus: 429 sleep does not count; a client timeout
   does not stop server work (a run may still write its rows and update the pipeline's last run; an
   upload may still create the source, so check before retrying to avoid a duplicate); the MCP
   client's own per-request timeout may be shorter (60 s SDK default). The two existing env-var rows
   link to the section instead of restating "ask and refinements use at least 120".
   Tool names are verified against `src/tools/*.ts` registrations before writing.

## Risks / Trade-offs

- [A 120 s client wait exceeds the MCP SDK's default 60 s request timeout] -> the MCP client may
  cancel first; the README says so. Out of scope to change.
- [Retrying after a client timeout can duplicate a CSV source] -> documented; no idempotency key
  exists for this route.
- [Rename collides with HEL-1913's split] -> small, mechanical; whoever lands second rebases.
- [Backend `CredentialSurfaceEnumerationSpec` greps helio-mcp/src] -> new code/tests must not add
  the word "credential".
