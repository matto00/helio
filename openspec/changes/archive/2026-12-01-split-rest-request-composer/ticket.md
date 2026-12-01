# HEL-1903: Split RestApiConnectorDriver.scala: extract request composition

## Description

origin_kind: followup
origin_ticket: HEL-1013

`RestApiConnectorDriver.scala` is 626 lines, over CONTRIBUTING.md's 400-line guide. Move request composition (URL,
query, auth and pagination parameters) into a new `RestRequestComposer`, with no behaviour change.

## Acceptance criteria

* Behaviour is unchanged: the full REST driver and pagination specs pass before and after the move, unedited.
* Both files are within the line guide.

## Agent notes

* The HEL-1013 PR body (matto00/helio#1284) carries a split proposal: "A next split could move request composition
  (`composeRequest`/templating/auth injection) into `RestRequestComposer`, leaving the driver as an orchestration shell."

## Driver brief (2026-12-01, claims verified in premise-validation.md)

* Record the before AND after runs of the full REST driver and pagination specs, unedited, listing every spec file run.
* CONTRIBUTING refactor discipline: structural only; any non-trivial bug noticed becomes a follow-up (raised), not a fix.
* C12 for a pure refactor: the red proof is a deliberate mutation inside the moved code that the unedited specs catch
  (recorded, never committed).
* Do NOT edit `RestPaginatedRunSpec` (sibling lane HEL-1902 owns it). Do not touch helio-mcp. No migration.
