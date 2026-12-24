## Why

`ConverseRequestTimeoutSpec` "answer 200 with the reply" failed on main backend (1) twice in four merges (c7a0af5c9,
3d483a317). Pekko timed out `POST /api/assistant-conversations` (the conversation create in the spec's setup) under the
spec's scaled-down 2 s request-timeout, so main CI is red for a reason no diff caused. The ticket names
`DraftSaveRaceSpec`; that was a misreading of interleaved output (see ticket.md, "Premise correction").

## What Changes

- Find, by probe, where the conversation create spends more than 2 s on a backend (1) run: CPU starvation, a starved
  Hikari or permit pool, a leaked connection or stream from a concurrently running spec, first-request warm-up of the
  freshly bound server, or a production path that can block.
- Reproduce it locally in CI's backend (1) grouping, and commit the red run as raw runner output.
- Fix it where the cause is: the leaking spec, the harness, or the spec's own setup. If the cause is a production
  request that can hang, stop and escalate before building (scope change).
- Prove the fix with repeated green runs in that grouping, and prove the spec still guards its behaviour with a
  recorded mutation (the converse-only request-timeout raise removed turns the example red).

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None: test-only unless the probe finds a production defect, which would be escalated first (`skip_specs: true`).

## Impact

- `backend/src/test/scala/com/helio/api/routes/assistant/ConverseRequestTimeoutSpec.scala` and/or
  `backend/src/test/scala/com/helio/testsupport/ConverseSocketHarness.scala`, or the spec proven to leak state.
- No production code, API, schema or migration change expected.

## Non-goals

- Raising the spec's 2 s request-timeout or the per-call `Await` budgets without probe evidence that the time is
  legitimately needed (and where it goes).
- The HEL-2238 FeatureFlagSheetsRoutesSpec drain (PR #1569), HEL-2249 DataSourceRoutesRowsAppendSpec, or other lanes'
  files (HEL-2234, HEL-568).
- Changing CI shard weights or the backend-compile job.
