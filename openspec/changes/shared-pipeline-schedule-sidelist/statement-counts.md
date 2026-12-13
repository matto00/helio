# HEL-2096 statement counts for GET /api/pipeline-schedules

Measured by `PipelineScheduleSharedListStatementCountSpec` (`CountingDataSource` on the app pool `helio_app_test` and the
privileged pool; counts every JDBC `execute*`, each context's `set_config` included; not BEGIN/COMMIT or the pool's
`SET ROLE` init). One warm-up request, then one counted request.

| Case | App-pool statements | Privileged statements | Items |
| --- | --- | --- | --- |
| Before (main 038ca557d), default mode, grantee with 1 shared | 3 | 0 | 0 |
| Before (main), default mode, 50 shared | 3 | 0 | 0 |
| After, default mode (unchanged), 1 shared | 3 | 0 | 0 |
| After, default mode (unchanged), 50 shared | 3 | 0 | 0 |
| After, `include=shared`, 1 shared scheduled pipeline | 5 | 1 | 1 |
| After, `include=shared`, 50 shared scheduled pipelines | 5 | 1 | 50 |
| After, default mode, owner with no grants | 3 | 0 | 0 |
| After, `include=shared`, owner with no grants | 5 | 0 | 0 |

Constant in the number of shared pipelines (1 vs 50: asserted equal). Shared mode adds 2 app-pool statements (the access
read `visibleRoles` plus its `set_config`) and, when the caller holds at least one named grant, 1 privileged statement
(the schedule read for exactly those ids). The side list always sends `include=shared`, so every user, owners with no
grants included, pays the 2 extra app-pool statements; the empty-set skip saves only the privileged read.
