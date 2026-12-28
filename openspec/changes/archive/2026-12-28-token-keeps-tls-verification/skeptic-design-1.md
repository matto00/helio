## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD eafddcf19df5bb3bffc50d16fb0291ffd7d7cb20 with the uncommitted planning artifacts.
`prior-reports.sh` answered `READY count=0`. All checks below are code reading; no test was run at this gate.

### What I verified (with evidence)

**The path list is complete.**
- Production writers of `data_sources.config` on an existing row: `DataSourceWriteOps.update` and `updateConfigInternal`, only. Searched `TableQuery[DataSourceTable]`, raw `UPDATE data_sources` and `r.config` updates in `backend/src/main`. The other table users read, lock, delete, or write other columns (`inferred_schema`, `paging_warning`, dataset rows).
- `DataSourceRepository.update` has two production callers: `DataSourceService.scala:250` (rename) and `SourceConfigEditService.scala:172` (config edit).
- `updateConfigInternal` has one caller, `RestSourceConnectorMigration.scala:143`, and it encodes REST configs only.
- `DataSourceService.update` is reached by the route's rename and by `PatchSetApplyForward:66`, `PatchSetApplyRollback:128` and `PatchSetUndoRestorers:115`. `UpdateDataSourceRequest` holds only `name`.
- No path copies a stored password into a new source: `SqlSource(` is built only in `SourceService.scala:128` (create) and in the repository's row decode. So "create a second insecure source with the kept password" is not possible.
- `SqlEditable` is `rowCap`, `query`, `tlsMode`; `password` is in `CreateOnly` and is a `400`. D5's "no new password in the same request" is right.

**Who counts as a token.** `AuthDirectives.scala:48` sets `tokenId` on a PAT caller; lines 74 and 153 clear it for a session. The user reaches the repository's `update` unchanged.

**The race reasoning is right.**
- `DbContext.withUserContext` runs the action `.transactionally`, so lock, decision and write are one transaction. A session's plain `UPDATE` takes the same row lock, so a token's `FOR UPDATE` waits for it and then reads the committed row.
- Today both writes store a config read earlier (`findByIdOwned`, then `update` with the whole config), so the rename bug in D3 is real, and task 1.2 can be red on today's code: the read does not block, the update does, and it then overwrites `verify`.
- A config edit that did not name `tlsMode` still carries the older value, so the guard on the write is needed, not only one on the patch. A check in `plan` alone would miss it.

**Stored values.** A missing or unknown `tlsMode` decodes to `Verify` (`SqlTlsMode.Default`; fail closed), and V155 wrote `insecure`. D1 follows from both.

**Order.** The refusal comes back before `recordAudit`, `clearWarning` and `reinfer`, which all run only after a successful `update`. "No audit row, no read of the source" holds by construction.

**Acceptance criteria.** 1: D2-D4, tasks 1.1, 1.2, 3.2. 2: 3.3. 3: 3.1. 4: 3.4. 5: section 4 and the spec deltas. The existing spec scenario "MCP update can switch the mode" contradicts the owner's rule and is correctly rewritten. `openspec validate --strict` passes. No migration. The scope is small.

### Stated selection criterion
"Alternative rejected: only checking in `plan`. The row it read may be stale when it writes, and a second, early copy of the rule would make each one hide a break in the other." (D2)

### Verdict: CONFIRM

### Non-blocking notes
1. "Names `tlsMode`" (`403` or `409`) must come from the request's own keys. `Plan.changed` holds only keys whose value differs from the row that was read, so a token re-sending `insecure` while the owner switches to `verify` would look unnamed and get `409` instead of the `403` that D4 asks for. Carry it from the patch, and add this raced case to the specs: it is the one that tells the two apart. Nothing is stored either way.
2. `insecure` with `query` must be checked for "not contacted" with a real call count or listener, because `query` is the only SQL edit that would re-read.
3. `decodeSql` turns an undecodable stored config into an empty password, which D7 lets through. It is harmless, because the edit then fails validation on the empty config, but do not write a test or comment that calls this fail closed.
4. The API reference's sentence "Last writer wins between two concurrent edits" needs its exception for a token here (task 4.3), and `SKILL.md`'s `tlsMode` entry says it is editable "by helio-mcp `update_data_source`".
5. `sqlTls.test.ts:160` uses `update_data_source` with `{tlsMode: "insecure"}` as the success case for `tlsWarning`. It will still pass with its stub, but it would show a call the backend now refuses: change it to another edit of an insecure source, as the delta spec says.
6. Three test files call `DataSourceRepository.update` directly (`PatchSetStaleWidenedFingerprintRoutesSpec`, `ResourceTagMigrationSpec`, `PatchSetUndoCombinedConnectorWiringSpec`) and are affected by the new return type. Include them in the suites run in 5.1.
