# HEL-2205: Flattening nested JSON can exhaust the backend's memory: long parent keys are repeated for every child

## Description

When Helio flattens nested JSON into columns such as `stats.points`, it writes the parent's full name into every child's column name. One very long key above many children therefore uses memory equal to key length × number of children. A small reply can make the backend run out of memory.

**This is in production.** The code dates from HEL-599 (August) and is in the v0.10 releases. Any signed-in user can trigger it with a plain REST source that points at a server they control.

**Measured by the HEL-2203 design reviewer**

| Reply | Memory allocated |
| -- | -- |
| 223 KB, one 20,000-character key, 20,000 children | 788 MB |
| Same shape, 10-character key | 30 MB |

Not measured: by extrapolation, a reply of about 2 MB could ask for about 100 GB.

## Acceptance criteria

- AC1: The total size of flattened column names is bounded before the names are built, with a clear error that doesn't repeat the key.
- AC2: Schema inference, preview, refresh and pipeline runs all apply the same limit and still agree on the columns.
- AC3: Real nested APIs still flatten exactly as they do today.
- AC4: Tests fail on today's code without exhausting memory.

## Agent notes

- `backend/src/main/scala/com/helio/domain/engine/JsonFlattener.scala`: `walk` builds `s"$prefix.$key"`; `detectMapPaths` does the same while classifying, and runs first.
- Callers: `EngineSourceLoadOps`, `PipelineRowJson`, `SchemaInferenceEngine`, `SourceRefreshPreviewOps`.
- Paths are per row, so the budget must cover the whole batch, not one object.
- Column count and very wide rows are a related question: check whether existing limits already bound them.
- Out of scope: HEL-869 (inference sample cap), HEL-1031 (stored schemas). No migration.
- Related, in flight: HEL-2203 (header-row shaping bounds) edits the same files; merge origin/main before the final gate.
