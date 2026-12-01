# HEL-1901: Tell the user when a paged REST source stops early without an error

## Description

origin_kind: followup
origin_ticket: HEL-1013

A REST source with pagination configured can stop after page one without any error. Two known cases:

* the server clamps the page size, so page one comes back short and paging ends;
* the configured body path for the next page is missing on page one.

The user gets fewer rows than expected and no notice.

## Acceptance criteria

* Both cases produce a notice the user can see.
* Where the notice appears (preview, run log, source status, or elsewhere) is a product call: escalate it in Planning with options and a recommendation.
  * ANSWERED by owner ruling 2026-12-01 (recorded on the ticket, relayed by the driver): the notice goes on the RUN RECORD (a truncatedReads-style entry visible in run history) AND as a WARNING ON THE SOURCE'S STATUS. Not preview-only. Planning designs the exact shape (schema field names, where the source warning lives and when it clears) within that ruling; a further product call inside it (e.g. wording, or whether a deliberately short final page must not warn) still escalates.
* Tests go red on main (the red run is committed as .txt).

## Driver acceptance additions (2026-12-01)

* Both cases produce the notice in both places (run record and source status).
* A false positive is a defect: a source whose data genuinely fits on one page, and a final page that is legitimately short after earlier full pages, must not warn. Proven with tests.
* Schema contracts change in the same PR (`schemas/pipelines/pipeline-run-record.schema.json`, `schemas/sources/data-source.schema.json` as needed), with a seam test.
* UI work follows DESIGN.md and is checked in both themes.

## Agent notes

* Contract: `openspec/specs/rest-source-pagination/spec.md` (HEL-1013, ac03389b5). Owner rulings from HEL-1013: errors are loud (fetchError), and the request cap is per source.
* Branch base includes HEL-1903 (2887d3a79, RestRequestComposer/RestRequestIssuer split).
