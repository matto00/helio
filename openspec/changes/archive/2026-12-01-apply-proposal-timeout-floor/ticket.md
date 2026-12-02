# HEL-1927: helio-mcp: give apply_pipeline_proposal and proposal apply the 120 s timeout floor

## Description

origin_kind: followup
origin_ticket: HEL-1912

HEL-1912 gave synchronous `run_pipeline` and the CSV content upload a timeout of max(`HELIO_API_TIMEOUT_SECONDS`, 120 s). Two other calls also run a pipeline synchronously and still use the 30 s default: `apply_pipeline_proposal` (`POST /api/pipelines/apply-proposal`) and `POST /api/proposals/apply`. The README's timeout table currently says so.

## Acceptance criteria

* Both calls get the same 120 s floor (`LONG_REQUEST_TIMEOUT_SECONDS`), with tests in the style of `httpClient.longRequestTimeout.test.ts` that go red without it.
* A call that does not run a pipeline keeps the configured default.
* The README's timeout table is updated.

## Driver additions (2026-12-01)

* Red first, committed as `.txt`; a mutation removing each call's floor turns its test red.
* Prove a call that does not run a pipeline keeps the configured default.
* Verify the two calls run a pipeline synchronously (traced: see `.concertino/runs/HEL-1927/evidence/premise-validation.md`, confirmed).
* No backend change, no migration. Do not run `infra/deploy-mcp.sh`.

## Agent notes

* Files: `helio-mcp/src/helioApi.ts`, the helio-mcp README. Evidence: `.concertino/runs/HEL-1912/evidence/`.
* Owner chose standalone (2026-12-01).
