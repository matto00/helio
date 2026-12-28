## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed at HEAD 1f1bb40bb53b3b8086bfb6298298ef5cae9032fd, base eafddcf19 (resolved live).
Backend tests and mutations ran in a detached checkout of that commit, not in the executor's worktree.
Raw output is in `.concertino/runs/HEL-2281/evidence/.concertino/scratch/HEL-2281/eval1/eval1-*.txt` (main checkout).

### Phase 1: Spec Review — PASS
Issues: none

- **Every writer of an existing source's config.** `backend/src/main` has two: `DataSourceWriteOps.update` (guarded) and
  `updateConfigInternal` (the REST connector migration at boot only). `update` now has one production caller,
  `SourceConfigEditService.apply`. `DataSourceService.update` calls `rename`; its callers are the route (through
  `renameWithColumns`), `PatchSetApplyForward:66`, `PatchSetApplyRollback:128` and `PatchSetUndoRestorers:115`.
  `UpdateDataSourceRequest` holds only a name.
- **Rename for every kind, over HTTP.** With a token I renamed one row of each of the 11 other kinds by `PATCH`, then by patch
  set, then undid it. The stored config was byte for byte the same each time, the name moved as expected, and the
  responses kept the `DataSourceResponse` shape. The spec covers the rollback.
- **AC 1 to 4 on the running backend** (private database, a real registered user, session and token; `eval1-probe.txt`):
  - Token on `verify`: `insecure` alone, with `name`, with `rowCap`, with `query` is `403` with the D4 sentence. The md5 of
    the whole row and the audit count did not change.
  - Token, before the decision: with `password` `400`; with a bad `rowCap` `400`; `"INSECURE"` `400`.
  - Token, allowed: `verify`, `null`, `rowCap`, `query`, rename, and `insecure` re-sent on an insecure source are `200`.
  - Session: `insecure`, alone and with `rowCap`, is `200`.
  - Real overlap with a lock held from `psql` (`eval1-probe2.txt`): token rename `200` and `verify` kept; token `rowCap` `409`;
    token `insecure` `403`; session rename `200` and `verify` kept.
- **AC 5.** The API reference, JSON schema, helio-mcp text and both spec deltas state what the code does. `openspec validate
  --strict` passes. No migration.
- **Constraints.** C1: I saw no secret in the diff or evidence. C2: the red run was committed before the code, the three red spec files are
  byte-identical in both commits, and the committed file equals the runner's log. C3: one copy of the rule. C4: nothing pushed.

### Phase 2: Code Review — PASS
Issues: none

- **Gates at HEAD.** New specs 17/17. Affected suites in three shards: 1988, 1546 and 508 passed, 0 failed (5 cancelled, which are
  opt-in measurements). helio-mcp jest 1374 passed. Lint, format, schemas, spec structure, OpenSpec, Scala quality,
  helio-mcp types, temp-dir and credential-leak checks exit 0. So the committed tree passes; the edits made
  while the first commit hook ran left nothing broken. I ran the affected suites, as instructed, not `sbt testFull`.
- **Mutations.** The seven committed outputs match their patches and fail where they should. I re-ran two: dropping the
  lock fails both raced config specs; a rename that writes the config fails the rename race and both byte-for-byte specs.
- **Race specs are deterministic.** The holder's update is uncommitted, so the request reads the old row, and the spec commits
  only after `pg_stat_activity` shows a lock wait on `data_sources`. Four clean runs of mine passed.
- **Edited tests.** The new assertions are as strong as the old ones (`isRight`, `Left(NotFound)`, the name checked by
  value). In `PatchSetUndoDatasetLaterWorkSpec` the hook had to move, because the undo now calls `rename`; it still asserts
  `fired`, the statuses, the reason and the row count.
- **Leaks.** The refusal is a fixed sentence. The password appears in no response and on 0 of the backend log's 520 lines.
  The refusal returns before `recordAudit`, `clearWarning` and `reinfer`.

### Phase 3: UI Review — N/A
No frontend change. The HTTP probe above took its place, as instructed. Servers stopped, `helio_hel2281` dropped, throwaway
checkout removed.

### Overall: PASS

### Non-blocking Suggestions
- `SourceConfigEditService.scala:106` passes `patch.fields.contains("tlsMode")` by position after a named argument; writing
  `namesTlsMode = ...` would read better.
- A request that carries both a session cookie and a token is treated as the session, as elsewhere in the API, so it may turn
  verification off. That fits the owner's rule; it is noted only because no spec states it.
