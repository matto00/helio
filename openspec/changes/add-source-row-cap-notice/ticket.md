# HEL-2225: Add source forms don't say when a read was cut at the row limit

## Description

The Add source forms for Google Sheets and REST drop the backend's `rowCapNotice`, so a read cut at the row limit (over 1,000 rows) looks complete in the web UI. Show the notice the way other create paths do.

origin_kind: followup
origin_ticket: HEL-514

## Scope (driver ruling, 2026-12-22)

- Google Sheets, REST and BigQuery Add source forms. The BigQuery form drops `rowCapNotice` in the same way and the driver folded it into this ticket: same notice, same red-first proof, and the missing field added to the frontend response type.
- Out of scope: `EditSourceSettings` (a config re-read, not a create). It is raised as follow-up triage at Delivery.
- Out of scope: the shared connector picker (`ConnectorSelectField`), which HEL-2213 changes next.

## Acceptance criteria

1. When the create response for a Google Sheets, REST or BigQuery source carries `rowCapNotice`, the user sees that text verbatim after creating the source from the web Add source form.
2. When the response carries no `rowCapNotice`, nothing changes from today: no extra notice appears.
3. The frontend create-response types for REST (`createRestSource`) and BigQuery (`createBigQuerySource`) declare `rowCapNotice?: string`, as `schemas/sources/create-source-response.schema.json` does. This criterion covers that field only.
4. The notice reuses an existing DESIGN.md primitive. No new notice component is built.
5. Red first: on the base commit, a create whose read is over the cap shows no notice on each of the three forms. That run is recorded and committed before the fix.
6. Checked against the running app in light and dark themes, at desktop and phone sizes.

## Premise notes (verified 2026-12-22)

- No web create path renders `rowCapNotice` today. The "other create paths" that show it are the helio-mcp create tools. CSV creates through `/api/data-sources` and gets no envelope. SQL never measures a total.
- PR #1554 (HEL-2216, open) touches `GoogleSheetsSourceForm.tsx` and `googleSheetsFormTestSupport.tsx`. Keep edits there small and local, away from its `useFeature` lines, and name both files in the PR body as overlapping with #1554.
