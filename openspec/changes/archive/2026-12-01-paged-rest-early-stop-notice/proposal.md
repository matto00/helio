## Why

A REST source with `pagination` can stop after page one with no error (HEL-1901, follow-up of HEL-1013). Two cases:
the server clamps the page size, so a `page`/`offset` page one comes back short and paging ends; or the configured
`next_url`/`cursor` body path is missing on page one. The user silently gets fewer rows. Owner ruling (2026-12-01):
the notice goes on the run record and as a warning on the source's status; the in-ruling calls were answered
(keep page one and warn, signal-gated path warning, wording and clearing rule approved).

## What Changes

- The paged fetch detects both early stops on page one only, and never on a source whose data genuinely fits on one
  page or on a legitimately short final page after full pages.
  - Clamp: a short, non-empty page one triggers one advisory probe request; rows on the probe (other than a repeat of
    page one) mean the server clamped. The run keeps page one's rows only.
  - Path: the configured path is absent (not null/empty) on page one while the same response signals more pages
    (an explicit `has_more: false` vetoes).
- Persisted run history gains `truncation.pagingStops` (a sibling of `reads`; never flips `truncated`); the live run
  result response is unchanged.
- A REST source gains a persisted `pagingWarning` (V151, with its observation time) set by a run that stops early and
  cleared by the next run that reads that source without stopping early; an older observation never overwrites a
  newer one. Shown on the Sources list and the source detail panel.
- Run history (desktop modal and mobile runs tab) shows a "Stopped early" line per affected run.
- Schemas updated in the same change, with a backend-to-frontend seam fixture.

## Capabilities

### New Capabilities

### Modified Capabilities
- `rest-source-pagination`: adds early-stop detection, the run-record `pagingStops` entry and the source `pagingWarning`.

## Non-goals

- Fixing the data: no continued paging at the server's page size (owner chose keep-page-one).
- Early stops on page two or later, `link` style, and sources without `pagination`.
- Source preview, create/infer, connection test and pipeline draft preview (single-request paths; unchanged).
- helio-mcp relay of `pagingStops`/`pagingWarning` (HEL-1911 is in flight there; follow-up triage at Delivery).

## Impact

- Backend: `RestPagination`, `RestPagedFetch`, `RestApiConnectorDriver`, `FetchOutcome`/`SourceReadStats`,
  `InProcessPipelineEngine`, pipeline run support/executor/queries, `DataSourceRepository`, `DataSourceProtocol`,
  migration `V151__data_source_paging_warning.sql`.
- Contracts: `schemas/pipelines/pipeline-run-record.schema.json`, `schemas/sources/data-source.schema.json`,
  `shared-test-fixtures/paging/`.
- Frontend: pipeline run types, `RunHistoryModal`, `MobileRunsTab`, source types, `SourceListTable`,
  `SourceDetailPanel`.
