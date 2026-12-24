# HEL-2251: DraftSaveRaceSpec "should answer 200 with the reply" times out on main CI

## Description

On main, backend (1) failed in `DraftSaveRaceSpec` "should answer 200 with the reply" on two of the last four merge commits:

* c7a0af5c9 (HEL-518)
* 3d483a317 (HEL-2248, run 51373922767)

The route answered Pekko's request timeout text, "The server was not able to produce a timely response to your request.", so the spec's JSON parse failed: `spray.json.JsonParser$ParsingException: Unexpected character 'T' at input index 0`.

Neither commit touches draft save. It looks load-dependent, like the HEL-2248 CPU budget was, but that has not been proven.

origin_kind: followup
origin_ticket: HEL-2248

## Premise correction (orchestrator, Setup step 2)

The ticket names the wrong spec. The sbt "Failed tests:" list of both failing runs names
`com.helio.api.routes.assistant.ConverseRequestTimeoutSpec`; the example "a converse turn longer than Pekko's default
request-timeout but inside the converse timeout should answer 200 with the reply" is at
`backend/src/test/scala/com/helio/api/routes/assistant/ConverseRequestTimeoutSpec.scala:62` (HEL-2038). Its lines were
printed under the `DraftSaveRaceSpec:` header only because the two suites ran at the same moment in two forked JVMs whose
output sbt interleaves (`testForkedParallel := false`; premise-validation.md wrongly says one JVM). The request
Pekko timed out was `POST /api/assistant-conversations Strict(2 bytes)`: the conversation create done by
`ConverseSocketHarness.newConversation`, under the spec's scaled-down 2 s `pekko.http.server.request-timeout`, before the
converse turn the example is about. Evidence: `.concertino/runs/HEL-2251/evidence/premise-validation.md`.

## Acceptance Criteria

1. The root cause of the 2 s request timeout on the conversation create is found and confirmed by a probe (Iron Law:
   systematic-debugging). Raising a timeout is not a fix unless the probe proves the time is legitimately needed and the
   change says where it goes.
2. The failure is reproduced locally in the same suite grouping/order as CI's backend (1) leg (or the change records,
   with evidence, why it cannot be), and that red run is committed as raw runner output (`.txt`) before the fix.
3. The fix is made where the cause is: if another spec leaks pool, permit, connection or CPU state into this one, that
   spec is fixed; if it is a production defect (a request that can hang), work stops and it is escalated first, since
   that changes this ticket's scope.
4. After the fix, ConverseRequestTimeoutSpec passes reliably over repeated runs in that grouping.
5. The spec still fails on what it guards: a recorded mutation (for example the converse-only request-timeout raise
   removed) turns "answer 200 with the reply" red.
6. No migrations. No file this change creates or grows exceeds ~400 lines.
