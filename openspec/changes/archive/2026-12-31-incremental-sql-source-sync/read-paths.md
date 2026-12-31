# Which paths write an incremental SQL source, and which only read (D2, task 3.4)

`SqlSyncService.sync` is the only write of rows and cursor. It has two callers: `PipelineRunSqlSync.beforeWalk`
(from `PipelineRunExecutor.runAdmitted`, real runs only) and `SourceRefreshPreviewOps.refreshSqlRows`. The engine reads the store
through `readSyncedSqlRows` and is given no way to write. Specs are `SqlSyncRunSpec` unless another is named; it runs over the whole
route tree on a pool bound by row-level security.

## Paths that sync

| Path | Proved by |
| --- | --- |
| Manual run, `POST /api/pipelines/:id/run` | "sync and read the stored rows, again and again, under row-level security" |
| Second source of an enabled join, union or lookup step; none of a disabled one; each once | "sync the second source of an enabled step, once, and of no disabled one" |
| Run by an editor of the pipeline | "by an editor of the pipeline add rows to the owner's source, which stays closed to the editor" |
| Refresh, `POST /api/sources/:id/refresh` | "sync, and answer the source with its columns" |
| Scheduled, live, auto-run, webhook-call and hook runs | no spec of their own: each calls `PipelineRunService.submit`, the same `runAdmitted` as a manual run |

## Writes that only remove

A settings edit (`PATCH`, `SqlSyncSettingsRoutesSpec`, `DataSourceSqlSettingsSpec`) and "start over" (`DELETE .../stored-rows`)
take rows and the last value away; they never add. `GET .../sync-state` reads only.

## Paths that must not write

| Path | Proved by |
| --- | --- |
| Step preview, `GET /api/pipelines/:id/steps/:stepId/preview` | "store no row and move nothing, and show the stored rows" (synced); "read the database and store nothing" (never synced) |
| Output preview, `POST /api/pipelines/:id/preview` | the same two |
| Dry run, `POST /api/pipelines/:id/run?dry=true` | the same two |
| Sample, `GET /api/data-sources/:id/sample` | the same two |
| Source preview, `GET /api/sources/:id/preview` | the same two; "show the newest stored rows in the source's preview" |
| Analyze, `GET /api/pipelines/:id/analyze` | the same two |
| Output backfill, `POST /api/pipelines/:id/outputs` | the same two |
| Draft preview, `POST /api/pipelines/:id/draft-preview` | the same two; it takes its rows from the request (`DraftPreviewStreamSpec`, "the never-read guarantee") |
| Schema detection, `POST /api/sources/infer` | "read the database and store nothing": the request names no source |
| Connection test, `POST /api/sources/test` | the same |
| Another user's preview, sample or refresh | "by an editor of the pipeline ...": `404` |
| Live-rule and cost row counts | "count for the live rules and the cost estimate": reads counts only |

The fault that shows the two "must not write" specs can fail: the sync called for dry runs too
(`evidence/red-5-fault-dry-run-syncs.txt`).

`GET /api/data-sources/:id/preview` refuses a `sql` source, so it is no path here.
