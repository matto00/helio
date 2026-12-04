# HEL-1951: helio-mcp add_output accepts chartOptions keys without checking them

## Description

origin_kind: followup
origin_ticket: HEL-1766

`add_output` accepts `chartOptions` keys it does not understand, with no error. One case was seen:
`chartOptions.bar.stacked` was accepted without any check (the cousin noted on HEL-1766). An agent gets no signal that
the option is ignored or wrong.

HEL-1766 fixed the same failure for `filter` step configs: they are now rejected at write time. This ticket applies the
same idea to Output chart options.

## Acceptance criteria

- An unknown or wrongly typed `chartOptions` key on an Output config write is rejected with a 4xx naming the key path.
- The rejection message echoes no free request value (HEL-1924/HEL-1937 rule).
- Stored Outputs with such keys keep loading and rendering unchanged.
- Red first, with mutations.

## Agent notes

- Origin: HEL-1766 follow-up triage, owner ruling 2026-12-02 (standalone).
- Start from Output config write validation (`OutputConfigValidation`) and the helio-mcp `add_output` / `update_output`
  descriptions.
- Check what chart option keys the frontend actually reads before deciding the allowed set.

## Driver brief (claims to verify, not facts)

- Premise probe first through the real route the MCP add_output / update_output tools call; record it as red evidence.
- The allowed set is the keys and types the product actually READS (frontend and any backend reader), cross-checked
  against every WRITER (frontend editor, helio-mcp, assistant/proposal paths, shared-test-fixtures). A key written but
  never read, or a key the frontend writes that the validator would reject, is a decision to escalate, not to resolve
  silently.
- Every Output config write path (POST /api/pipelines/:id/outputs, PATCH /api/outputs/:id, single-call
  POST /api/pipelines outputs, patch-set/proposal apply, assistant, pipeline draft save) validates the same way through
  one validator, or a path is named as deliberately exempt with the reason.
- Rejection: 4xx naming the key path, echoing no free request value; match HEL-1766's message shape. Keep `schemas/` in
  step with the server.
- Stored Outputs holding such keys keep loading/rendering; prove with a row written directly to the lane DB that GET,
  rows, dashboard render and a non-chartOptions PATCH still work, and state + test what a PATCH touching chartOptions
  on such a row does.
- helio-mcp description changes keep every tool under the 4096-character guard (toolDescriptionCap.test.ts) and keep
  HEL-1959's moved-guidance tests green.
- C12 red first with mutations (drop one key from the allowed set; skip the validator on one write path); a
  client/server seam test (a fixture the frontend's chart-options writer emits passes the server validator).
