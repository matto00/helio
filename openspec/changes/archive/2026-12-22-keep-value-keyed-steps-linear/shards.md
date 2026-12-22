# HEL-2222 backend test run in shards (task 3.5)

`git fetch origin main` showed no commit past the base `92412ad1e` (`git log HEAD..origin/main` empty): nothing to merge, so no migration check was needed.
Every shard: lane DB `helio_hel2222`, `nice -n 19 sbt -J-Xmx3g "testOnly <patterns>"`, `HELIO_TEST_JVM_XMX=2g`, `timeout 575`, one JVM at a time. The runner
output of each is in the scratch directory (`runs/shard-*.txt`); the lines below are copied from them. Run on the final code, except the first engine/steps
runs described next.

A first run of shard s1 FAILED 6 tests in `PipelineStepParitySpec` (engine parity: a sum of negative zeros, -0.0 against +0.0). Root cause, by probe of the
test's own message: a `groupBy` of a `Vector` makes `Vector` groups (a sum REDUCES them: -0.0), and a step's `map` over the `groupBy` result makes a `List`
(a step downstream FOLDS from +0.0). The first `ValueGroups` made `List` groups and a `Vector` of groups. Fixed: a group's rows are the kind of `Seq` the input is,
`inGroupByOrder` is a `List`; pinned in `ValueGroupsSpec`. The differential spec did not see this (it compared JSON of one step, not a following sum); the
engine parity spec did. s1 and the engine and steps shards were then re-run in full.

| Shard | Patterns | Result |
| -- | -- | -- |
| s1 | `domain.engine.*`, `connectors.*`, `history.*`, `insights.*` | 202 suites, 3670 passed, 0 failed, 10 canceled |
| s2 | `domain.steps.*` | 47 suites, 831 passed, 0 failed |
| s4 | `domain.model/outputs/panels/patchsets/pipelines/shapes/util.*` | 40 suites, 458 passed, 0 failed |
| s5 | `services.sources.*` | 63 suites, 640 passed, 0 failed, 3 canceled |
| s6 | `services.agents/alerts/ask/assistant/audit/auth.*` | 57 suites, 877 passed, 0 failed, 1 canceled |
| s7 | the rest of `services.*` | 284 suites, 2375 passed, 0 failed, 2 canceled (494 s) |
| s8a | `api.ApiRoutes*` | 22 suites, 222 passed, 0 failed |
| s8b1 | `api.http.*`, `api.protocols.*` | 49 suites, 614 passed, 0 failed |
| s8b2 | `api.routes.{admin,agents,alerts,ask,assistant,audit,auth,dashboards}.*` | 94 suites, 752 passed, 0 failed |
| s8b3 | `api.routes.{firstrun,folders,googlesheets,home,hooks,mcp,panels,patchsets}.*` + 3 top-level specs | 62 suites, 594 passed, 0 failed |
| s8b4 | `api.routes.{pipelines,proposals,security,sources,telemetry}.*` | 166 suites, 1615 passed, 0 failed (511 s) |
| s8c | the other top-level `api.*` specs | 15 suites, 143 passed, 0 failed |
| s9a | `infrastructure.{ai,email,storage}.*`, `StructuredJsonLoggingSpec`, `eval/logging/spark/testkit/testsupport.*`, `DevEnvSpec`, `ScalaTestSummaryGuardSpec` | 41 suites, 322 passed, 0 failed |
| s9b | `infrastructure.persistence.{agents,alerts,assistant,audit,dashboards,home,panels,proposals,sharing,telemetry}.*` | 25 suites, 205 passed, 0 failed |
| s9c | `infrastructure.persistence.{auth,pipelines,sources}.*` (the three subpackages only) | 62 suites, 532 passed, 0 failed |
| s9d | the 52 top-level `infrastructure.persistence.*Spec` suites (RLS, Flyway migration and grants specs), run by the evaluator on this code (`.concertino/scratch/HEL-2222/eval1/persist-top.txt`); my s9c pattern did not match them | 52 suites, 427 passed, 0 failed |

A first s8b (the whole `api.http/protocols/routes` in one run) hit the 575 s timeout (exit 124) with no failure printed; it was re-run as s8b1-s8b4.
No failure in any shard, so no flake-list entry applies. The "canceled" counts are existing `assume`-style cancellations (not touched by this change).
Coverage check: the evaluator matched every `*Spec.scala` under `backend/src/test/scala` against the suite headers of the shard outputs (`runs/shard-s*.txt`) and
found only the 52 top-level persistence specs unrun (row s9d closes that; two connector files declare differently named classes and did run). No single `testFull`
was run (it does not fit the Bash timeout).
