# Full backend suite in foreground shards (cycle 2)

Content tested: HEAD of the branch after the merge `2ee912ccc` plus the one-line change to `SameBucketWorkSpec` (the Jackson warm-up) committed with this file. Every shard: `nice -n 19 sbt -J-Xmx3g "testOnly <patterns>"` from this worktree's `backend/`, foreground, under the 600000 ms tool timeout (`timeout 580`), lane DB `helio_hel2212`; the `set current project` line of each output names this worktree. The whole logs are 57 MB and stay in the lane scratch; `shard-summaries.txt` holds each shard's project path, `Suites:`, `Tests:` and `[success]` lines, verbatim.

| Shard | Patterns | Suites | Tests |
| --- | --- | --- | --- |
| s1 | `domain.engine.*` | 98 | succeeded 2125, failed 0, canceled 7 |
| s2 | `domain.steps.*` | 42 | succeeded 769, failed 0, canceled 0 |
| s3 | `domain.connectors.*`, `domain.history.*`, `domain.insights.*` | 97 | succeeded 1486, failed 0, canceled 3 |
| s4 | `domain.model/outputs/panels/patchsets/pipelines/shapes/util.*` | 40 | succeeded 458, failed 0, canceled 0 |
| s5 | `services.sources.*` | 62 | succeeded 618, failed 0, canceled 3 |
| s6 | `services.{OutputRepositoryRequiredSpec,SourceReadRefusalSpec,SourceRowsRefusalSpec}`, `services.agents/alerts/ask/assistant/audit/auth.*` | 60 | succeeded 893, failed 0, canceled 1 |
| s7 | `services.dashboards/firstrun/home/insights/panels/patchsets/pipelines/proposals/ratelimit/security/sharing/telemetry/workspace.*` | 281 | succeeded 2359, failed 0, canceled 2 |
| s8a | the 37 top-level `api.*Spec` classes, `api.http.*`, `api.protocols.*` | 86 | succeeded 979, failed 0, canceled 0 |
| s8b | `api.routes.admin/agents/alerts/ask/assistant/audit/auth/dashboards/firstrun/folders/googlesheets/home/hooks/mcp.*` | 112 | succeeded 899, failed 0, canceled 0 |
| s8c | `api.routes.panels/patchsets/pipelines/proposals/security/sources/telemetry.*` and the three root `api.routes` specs | 209 | succeeded 2050, failed 0, canceled 0 |
| s9 | `infrastructure.*` | 163 | succeeded 1360, failed 0, canceled 0 |
| s10 | `eval.*`, `logging.*`, `spark.*`, `testkit.*`, `testsupport.*` | 15 | succeeded 111, failed 0, canceled 0 |
| s11 | `DevEnvSpec`, `ScalaTestSummaryGuardSpec` (default package) | 2 | succeeded 15, failed 0, canceled 0 |
| Sum | | 1267 | succeeded 14122, failed 0, canceled 16 |

Adding up to all suites: the last full run (`8c11b7df2`, `testfull.txt` in scratch) had 1,266 suites, 14,112 tests, 16 canceled. Since then one suite (`CsvSameHashRoutesSpec`, 6 tests) and four tests in existing suites were added: 1,267 suites and 14,122 tests, 16 canceled, as above. The suite names printed by the shards, compared with the names printed by that full run, differ in exactly three names: `CsvSameHashRoutesSpec` (new), and `DevEnvSpec` and `ScalaTestSummaryGuardSpec`, which are in the default package and run as s11.

Not counted: a first attempt at the whole `api.*` package (`s8-api.txt`) hit the 580 s limit (exit 124) and was split into s8a to s8c; its output is kept but not summed.

One failure in the first run of s1: `SameBucketWorkSpec` "convert a JSON cell whose keys share a hash code to CSV" (chosen names 960 ms of CPU against 24 ms, the first same-hash parse in that JVM by Jackson). `measurement-runs/jackson2-output.txt` shows the cost is paid once per JVM (the first same-hash set takes 1,001 ms, every later set 30-45 ms, whatever its names) and not by this step's work. The test now pays that first parse on the very names it measures, before the measured calls. s1 was then re-run in full: the result above.
