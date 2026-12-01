## Why

Since HEL-1163 every helio-mcp request to the Helio backend is abandoned after `HELIO_API_TIMEOUT_SECONDS` (default 30 s), except ask and refinements, which get at least 120 s. A synchronous `run_pipeline` (the POST returns only after the engine has run the pipeline and written its rows) and a CSV content upload (multipart `POST /api/data-sources`, which parses, infers and stores the file) can legitimately take longer than 30 s, so they now fail on the client while the server may still finish the work. The owner ruled (2026-12-01): give both the 120 s floor and document every call's timeout in the README.

## What Changes

- `runPipeline` (`POST /api/pipelines/:id/run`, the `run_pipeline` tool, dry or real) requests with `minTimeoutSeconds: 120`, so its timeout is max(configured, 120 s), exactly as ask/refinements combine today.
- `postMultipart` accepts the same optional `HelioRequestOptions` that `post` does and forwards it to `dispatch`; the CSV content upload (`createCsvDataSource`'s multipart branch, `create_csv_data_source` with `content`) passes `minTimeoutSeconds: 120`. The image upload (`uploadImage`) and the CSV-by-URL branch (JSON `post`) are unchanged and keep the configured default.
- The 120 s constant is renamed (or aliased) so its name no longer claims it is only for model routes; its value and the existing ask/refinement behaviour do not change.
- The helio-mcp README gets one timeout table: which calls use which timeout, `HELIO_API_TIMEOUT_SECONDS`, how the floor combines with a larger configured value, that a client timeout does not cancel work the server already started (it may still finish, e.g. a run still writes its rows, an upload still creates the source), and that the MCP client's own request timeout may be shorter than either. The two existing one-line env-var mentions point at it.

## Capabilities

### New Capabilities

### Modified Capabilities
- `mcp-http-request-robustness`: the longer-timeout requirement now also covers the synchronous pipeline run and the CSV content upload, and states the combine rule and the non-floor default explicitly.

## Impact

- Code: `helio-mcp/src/httpClient.ts` (`postMultipart` signature, the floor constant's name), `helio-mcp/src/helioApi.ts` (`runPipeline`, `createCsvDataSource`), tests under `helio-mcp/src/`, `helio-mcp/README.md`.
- No backend, schema, migration, deploy-script or config-parsing change. No MCP deploy (the owner runs it after merge).
