# HEL-1916: Prove the insight-refresh in-flight claim is released when the render-start re-check fails

## Description

origin_kind: followup
origin_ticket: HEL-1897

HEL-1897 made `POST /api/outputs/:id/insight/refresh` wait for the render-start access re-check before answering. One test overclaims: the failed-re-check case in `InsightRefreshGrantRecheckSpec` says "claim released", but it makes the follow-up refresh on a fresh service instance. So it does not prove the in-flight claim is released on that path. The code does release it (`abandon`), and mutation m3 proves the release on the refusal path. Only this one path is unproven.

## Acceptance criteria

- The failed-re-check test uses one service instance with a repository that fails once. It shows that a second refresh on the same instance starts (`started: true`), and it fails if `abandon` is removed on that path.
- If the test name still overclaims, rename it.

## Driver constraints (binding)

- Test-only. If the production code does NOT release the claim on the failed-re-check path, that is a behaviour change: escalate, do not silently fix.
- The mutation red (removing the release on that path) is recorded as evidence and never committed.

## Agent notes

- HEL-1897 archive: `openspec/changes/archive/2026-12-01-refused-insight-refresh-answer/`; run evidence `.concertino/runs/HEL-1897/evidence/` (mutation m3 = refusal-path release).
- `InsightRenderService.scala` split is out of scope.
