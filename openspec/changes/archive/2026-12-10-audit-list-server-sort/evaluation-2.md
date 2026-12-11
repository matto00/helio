## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `82187c26062d5b7bcacb1259ca1007d6685378b3` against base `76649ba9f596f1ae7cbd8ecb9b65c6c6af0dcb2c`
(resolved live). The cycle-2 delta is `7891d9311..82187c260`. Everything from cycle 1 that this delta does not touch
still stands as recorded in `evaluation-1.md`.

### Phase 1: Spec Review — FAIL
Issues:
- Cycle-1 Change Request 1 (inline FQN and spacing in `AuditEventOrdering.scala`): fixed. The import is now
  `import slick.ast.{Node, Ordering}`, lines 38 and 46 read `Vector[(Node, Ordering)]`, and line 33 reads
  `= NullsDefault`. No `slick.` qualifier is left in the file body.
- Cycle-1 Change Request 2 (`measurements.md` Decision): fixed. The text now says an index COULD serve the sorts
  (a plain composite index for source/resource, an expression index for the action/actor labels). It gives the real
  trade-off: the label map would be hard-coded into a migration. It records the evaluator's ~80 ms non-parallel
  re-measure with the on-disk merge, and accepts that under D5's "only if" wording.
- Both non-blocking suggestions were taken.
  - `SettingsPage.tsx:139` now says "newest first by default."
  - The schema no longer claims `limit` `minimum: 1` or `additionalProperties: false`. Its description now states
    what the route actually does with unknown parameters and `limit`.
- **New, blocking: `files-modified.md` does not declare every file outside the change directory.**
  `squash-branch.sh` allows a staged path outside `<CHANGE_DIR>/**` only when that EXACT path appears
  backtick-quoted on a bullet line of `files-modified.md` (see `is_allowed`, an exact string compare). I extracted
  every backtick span from the file and compared it with `git diff --name-only 76649ba9f...HEAD`. These 11 branch
  files are not declared by exact path:
  - `backend/src/test/scala/com/helio/api/routes/audit/AuditSortFixtures.scala` and `AuditSortOracle.scala`: listed
    only as bare file names, not full paths.
  - `frontend/src/features/audit/services/auditEventService.ts`: written as `services/auditEventService.ts`.
  - The frontend test files are declared only through the glob `frontend/src/features/audit/**/*.test.ts(x)`, which
    the script does not expand. This covers `auditSort.contract.test.ts`, `services/auditEventService.test.ts`,
    `state/auditEventsSlice.test.ts`, `ui/AuditEventTable.test.tsx` and `ui/AuditHistorySection.test.tsx`.
  - `frontend/src/features/audit/ui/AuditEventTable.css`: written as `(+ .css)`.
  - `shared-test-fixtures/audit-sort/labels.json`: grouped as `sort-options.json`, `labels.json`.
  - `frontend/src/features/settings/ui/SettingsPage.tsx`: added in this cycle and not declared at all.

  As written, the squash step would stop loudly on these files. This was missed in cycle 1 because I did not check
  coverage then; it is reported now because the orchestrator asked for that check.

### Phase 2: Code Review — PASS
Gates re-run fresh in WORKTREE_PATH on 82187c260:
- `npm run lint`, `format:check`, `typecheck` and `check:schemas` exit 0. `check:scala-quality` and
  `check:openspec` exit 0. `openspec validate audit-list-server-sort --type change` is valid.
- `npm --prefix frontend test -- --testPathPatterns='features/(settings|audit)'`: 21 suites, 188 tests pass.
  Only the SettingsPage string changed on the frontend. No test or e2e spec asserts the old copy (grep finds
  "your tokens, newest first" only in `SettingsPage.tsx`).
- `nice -n 19 sbt -J-Xmx3g "testOnly *Audit*"`: 11 suites, 100 tests, 0 failed. The `AuditEventOrdering`
  edit is imports and whitespace only, so the cycle-1 mutation results still apply.
- The schema edit keeps the `sort`/`direction` enums unchanged. `AuditEventSortSeamSpec` (in the shard above) still
  pins allow-list == fixture == schema enums.
- `evaluation-1.md` is now committed inside the change dir. That is fine: the change-dir allowlist covers it.

### Phase 3: UI Review — PASS
Servers were started with `start-servers.sh` on 7479/10386 with the lane `DATABASE_URL` set in the same command:
backend PID 288534, vite PID 288079. Both were stopped with `stop-servers.sh` and the ports confirmed free. The shared
browser was on `about:blank` with no dialog before use, and was left on `about:blank`.
- The Audit history description reads "Changes made by you and your tokens, newest first by default." in dark at
  390 px and in light at 1280 px.
- It wraps cleanly at 390 px, with no page overflow (`scrollWidth == clientWidth`).
- An Action click still re-fetches page 1 sorted ascending ("1–50 of 54 events", Action `aria-sort=ascending`).
- No console errors.

Screenshots (durable):
- `/home/matt/Development/helio/.concertino/runs/HEL-2047/evidence/.concertino/scratch/HEL-2047/eval2-dark-390.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-2047/evidence/.concertino/scratch/HEL-2047/eval2-light-1280.png`

### Overall: FAIL

### Change Requests
1. `openspec/changes/audit-list-server-sort/files-modified.md`: list every branch file outside the change directory
   by its exact repo-relative path in backticks, one per bullet (or several full paths on one bullet). Use no globs,
   no bare names and no relative fragments. Add these 11 full paths:
   - `backend/src/test/scala/com/helio/api/routes/audit/AuditSortFixtures.scala`
   - `backend/src/test/scala/com/helio/api/routes/audit/AuditSortOracle.scala`
   - `frontend/src/features/audit/auditSort.contract.test.ts`
   - `frontend/src/features/audit/services/auditEventService.ts`
   - `frontend/src/features/audit/services/auditEventService.test.ts`
   - `frontend/src/features/audit/state/auditEventsSlice.test.ts`
   - `frontend/src/features/audit/ui/AuditEventTable.css`
   - `frontend/src/features/audit/ui/AuditEventTable.test.tsx`
   - `frontend/src/features/audit/ui/AuditHistorySection.test.tsx`
   - `frontend/src/features/settings/ui/SettingsPage.tsx`
   - `shared-test-fixtures/audit-sort/labels.json`

   Then check it: extract every backtick span and confirm each path from
   `git diff --name-only <base>...HEAD | grep -v '^openspec/changes/audit-list-server-sort/'` appears exactly.

### Non-blocking Suggestions
- The evaluator's throwaway user `4931fa19-3fcf-4465-98a2-e99eb2d33e52` (`@helio.test`) is still in the lane-private
  DB `helio_hel2047`; its Mode preference is now Light. `buildUserDeleteSql` refuses that domain, so it is left for
  the lane DB drop.
