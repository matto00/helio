# HEL-1912: helio-mcp: synchronous run_pipeline and CSV uploads now time out at 30 s (document or give them the 120 s floor)

## Description

origin_kind: followup
origin_ticket: HEL-1163

HEL-1163 added a per-request timeout to helio-mcp: 30 s by default (`HELIO_API_TIMEOUT_SECONDS`), with a fixed 120 s for ask and refinement calls. Two other calls can legitimately take longer than 30 s and now fail on the client: a synchronous `run_pipeline` and a CSV upload (`postMultipart`). The server may still finish the work after the client gives up.

**Owner ruling (2026-12-01, recorded on the ticket, relayed by the driver):** BOTH. Give synchronous `run_pipeline` and the CSV upload the 120 s floor (max(configured timeout, 120 s), the same way the model routes are treated), AND document every call's timeout in the helio-mcp README (which calls get which timeout, the env var, and that the server may still finish the work after a client timeout).

## Acceptance criteria

* The chosen behaviour is implemented and tested: `run_pipeline` (`POST /api/pipelines/:id/run`, dry or real) and the CSV content upload (`POST /api/data-sources` multipart via `postMultipart`) use max(`HELIO_API_TIMEOUT_SECONDS`, 120 s), identical to how ask/refinements combine with a configured value.
* The README states which calls use which timeout, the env var, and that the server may still finish the work after a client timeout.
* Red first: a test showing run_pipeline and the CSV multipart upload abort at the default timeout on main (committed as .txt red evidence), then green.
* Mutations: dropping either route from the floor turns its test red; a non-floor route still uses the configured default (regression test).
* Tests against a real local `node:http` server as HEL-1163/HEL-1911 did, with injected/fake timers so the suite stays fast.

## Agent notes

* Files: `helio-mcp/src/httpClient.ts` (`MODEL_ROUTE_TIMEOUT_SECONDS`, `postMultipart`, `HelioRequestOptions.minTimeoutSeconds`), `helio-mcp/src/helioApi.ts` (`runPipeline`, `createCsvDataSource`), `helio-mcp/README.md`.
* `infra/deploy-mcp.sh` does not pass `HELIO_API_TIMEOUT_SECONDS`; do not change deploy scripts. No MCP deploy.
* Do not split `httpClient.ts` (HEL-1913 owns that). Do not touch `config.ts`/`httpConfig.ts` (HEL-1917).
* `CredentialSurfaceEnumerationSpec` (backend) greps helio-mcp/src for the word "credential": add no new occurrence.
