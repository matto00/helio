## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `7891d9311eeb4820b2ecba0ba0b5e0113e8301e7` against base `76649ba9f596f1ae7cbd8ecb9b65c6c6af0dcb2c`
(resolved live with `resolve-review-base.sh`). The evaluator ran every gate and check below itself. None of them is
taken from the executor's report.

### Phase 1: Spec Review — PASS
Issues: none blocking.

- AC1 (allow-list, 400 and never ignored): met. `AuditEventSort.fromQuery` is the only parser. `parameterMultiMap`
  sees repeated parameters. On the live backend, `sort=metadata`, `sort=`, `sort=Action`, `sort=action&sort=source`,
  `sort=%20action`, `direction=descending`, `direction=`, `direction=ASC` and `direction=asc&direction=desc` are each
  a `400` naming the parameter and the allowed values. Validation runs inside `parameterMultiMap` before `listRoute`
  is built, so a refusal never reaches the repository. When neither parameter is sent the result is `createdAt desc`
  (seam spec, plus the live default request).
- AC2 (stable paging with an id tiebreak; schema and seam): met. Every ordering ends in `created_at DESC, id DESC`.
  Schema, fixture and `AuditEventSort` are one list (`AuditEventSortSeamSpec`). The labels fixture equals
  `AuditEventLabels` (backend) and `ACTION_LABELS`/`actorLabel()` (frontend contract test).
- AC3 (UI re-fetches page 1 sorted by the server; note removed): met in the running app (Phase 3).
- Tasks 1.1-4.4 are all checked and match the diff. The spec deltas describe the shipped behaviour.
  `openspec validate audit-list-server-sort --type change` is valid.
- Constraints C1-C17 are honoured in the diff. C15: no file is created or grown past ~400 lines; the largest touched
  source is `AuditEventRepository.scala` at 200 lines. C16: no HEL-2035/HEL-2029 files are touched. The DESIGN.md
  edit is limited to the HEL-1022 sorting paragraph and its stale `AuditEventTable` "never overflows" example.
- Scope: the "stray NUL byte" removed from `AuditEventTable.tsx` was the separator inside the old client-only
  `actorSortKey` template literal (`${actorLabel}\0${tokenId}`). It went away with the client sort itself. No other
  binary or unexpected change is in the diff.
- D5 (no migration): accepted. See Phase 2 for the honesty check of `measurements.md`.

### Phase 2: Code Review — FAIL
Gates (fresh, in WORKTREE_PATH):
- `npm run lint` exit 0; `npm run format:check` clean; `npm run typecheck` exit 0; `npm run check:schemas` exit 0
- `npm test`: root 128 suites / 1309 tests pass; frontend 1153 suites / 11784 tests pass
- `npm --prefix frontend run build` exit 0
- `nice -n 19 sbt -J-Xmx3g "testOnly *Audit*"`: 11 suites, 100 tests, 0 failed. The full `sbt testFull` was not run;
  the C5 sharding rule applies.
- `check:scala-quality`, `check:openspec`, `check:e2e-types`, `check:e2e-user-cleanup`, `check:e2e-evidence-paths`,
  `check:tokens` and `check:migration-versions` all exit 0.

Red-first credibility (the C12 deviation, where the red .txt landed with the implementation): reproduced
independently. A detached scratch worktree at HEAD was given the BASE `backend/src/main`, with the new
`AuditEvent{Sort,Labels,Ordering}.scala` and the seam spec removed. `testOnly *AuditEventSortRoutesSpec
*AuditEventSortRlsSpec` then gave 11 failed and 5 succeeded: the same 11 tests named in `red-backend-routes.txt`
(8 rejections, label order, actor/source order, oracle). Log:
`/home/matt/Development/helio/.concertino/runs/HEL-2047/evidence/.concertino/scratch/HEL-2047/eval-red-repro.log`.
The frontend red is compile-only (TS2307), so on its own it is weak. The e2e red (sort param `null` on main's client)
is behavioural, and so is the backend red reproduced here. Accepted.

Mutations (each re-run by the evaluator, then reverted; the scratch worktree was removed afterwards):
- Tiebreak dropped (`new Ordered(primary)`): `AuditEventSortRoutesSpec` failed 2 tests (the oracle test, and the
  paging test with a real duplicate id across `limit=3` pages under `createdAt asc`). This matches the executor's
  claim.
- Explicit predicate removed only: `AuditEventSortRlsSpec` passed 2 of 2. RLS alone scopes the rows; this matches
  `green-and-mutations-backend.txt`.
- Explicit predicate removed AND `withUserContext` swapped for `withSystemContext` (privileged pool): the
  every-sort tenancy test FAILED. So the tenancy guard is not vacuous: the harness really runs without BYPASSRLS.
Logs: `.../eval-mut-tiebreak.log` and `.../eval-mut-rls.log` under the same durable evidence dir.

D5 honesty check: the executor's numbers were re-measured on a session TEMP table in `helio_hel2047`, with the same
shape (250k rows, a 50k-row owner, 5-label CASE, `COLLATE "C"`).
- Typical owner, `source desc`, page 1: 3.0 ms (theirs 2.1-2.7).
- Heavy owner, `action asc`, page 1: 19 ms (theirs 17-18).
- Heavy owner, default sort, last page: 21 ms (theirs 19-21).
- Heavy owner, `action asc`, last page (offset 49,950): 80 ms (theirs 45-52). This run spilled to disk (external
  merge, 6.7 MB). Temp tables get no parallel workers, so the executor's parallel-seq-scan number is plausible for a
  real table.

The measurement is honest in substance. Not adding a migration is within D5, whose wording is "add a migration
**only if**": that is a necessary condition, not a mandate. The cost appears only on the last of 1,000 pages for an
owner holding 20% of the table. However, the stated reason in `measurements.md` is factually wrong (Change Request 2).

Checklist:
- [ ] Canonical code-quality compliance — FAIL. One CONTRIBUTING.md "Imports & Qualifiers" violation; see
  Change Request 1. `check:scala-quality` does not scan the `slick.` prefix, so the hook missed it.
- [x] Design-standard mechanical rules: the only CSS change is the removal of `.audit-event-table__sort-note`. No new
  tokens or literals.
- [x] DRY: label maps are duplicated by design (D2) and pinned by the seam on both sides.
- [x] Readable / modular: `AuditEventSort` (ADT and parser), `AuditEventOrdering` (ORDER BY) and `AuditEventLabels`
  are small and separate. The route split (`listRoute`) is behaviour-preserving for the existing parameters.
- [x] Type safety: no `any`. Slick column refs and constant `COLLATE "C"` fragments only; no caller text reaches SQL.
- [x] Security: the 400 message echoes the rejected value inside a JSON `ErrorResponse` (not HTML), which is fine.
  Owner scope is unchanged under every sort (mutation-proved above).
- [x] Error handling: the client's latest-request guard is strict (a fulfilled/rejected action is applied only for
  `latestRequestId`). `clearAuth` resets it. The `signOutReset` seed uses a pending action and the guard is not
  loosened.
- [x] Tests meaningful: the oracle, paging and tenancy tests are each failable by mutation (above). D7 (i)-(iii)
  each have a dedicated test, and (ii) would catch a `goTo(offset)` regression.
- [x] No dead code: the `morePages` prop, `useSortedRows` use and note CSS were removed.
- [x] No over-engineering.

### Phase 3: UI Review — PASS
Servers were started with `start-servers.sh` on 7479/10386, with `DATABASE_URL` set to the lane DB in the same
command. They were fresh: backend PID 161552 and vite PID 162202 both started after the HEAD commit, with cwd in this
worktree. Both were stopped with `stop-servers.sh` and both ports were confirmed free. The shared browser was on
`about:blank` with no dialog before use, and was left on `about:blank`.

Throwaway user with 53 events (register, 51 dashboard creates via the API, browser login):
- Happy path: the first load requests `offset=0&limit=50&sort=createdAt&direction=desc`.
- Action header: clicks send `sort=action&direction=asc` and then `desc`, both with `offset=0`. Page 1 under
  `action desc` leads with "Signed in" then "Registered account", the user's OLDEST events, which a page-local sort
  could never show.
- Next sends `offset=50&sort=action&direction=desc` and shows "Page 2 of 2". The "Sorted within this page" note
  never appears.
- D7 (i): leaving for Home and returning via the sidebar (client-side navigation, Redux kept) re-requests
  `offset=0 sort=action desc`. The header shows Action descending over rows in that order.
- D7 (ii): a failure was forced on the next request from page 2 (XHR URL rewritten to an invalid sort, so a real
  400). The error alert shows with Retry. Retry, with the rewrite removed, sends `offset=0&sort=resource&direction=asc`,
  not offset 50.
- D7 (iii): an `actor` request was delayed 2.5 s. 300 ms after the click, the Actor header was `aria-sort=ascending`,
  the old rows were still on screen and `aria-busy="true"`. After the response came back, the rows were re-ordered
  and `aria-busy="false"`.
- Console: only the expected 401 on `/api/auth/me` at login and the evaluator's own forced 400. No other errors.
- Both themes at 1280 and 390 px (screenshots below). Header arrow, `aria-sort` and row order agree. There is no
  horizontal page overflow at 1440, 1280, 1100, 768 or 390 (`scrollWidth == clientWidth`). The table scroll box
  becomes a focusable `role="region"` when it overflows. Header sort controls are real `<button>`s.

Screenshots (durable):
- `/home/matt/Development/helio/.concertino/runs/HEL-2047/evidence/.concertino/scratch/HEL-2047/eval-dark-1280-action-desc.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-2047/evidence/.concertino/scratch/HEL-2047/eval-light-1280-source-asc.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-2047/evidence/.concertino/scratch/HEL-2047/eval-light-390-action-desc.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-2047/evidence/.concertino/scratch/HEL-2047/eval-dark-390-action-desc.png`

### Overall: FAIL

### Change Requests
1. `backend/src/main/scala/com/helio/infrastructure/persistence/audit/AuditEventOrdering.scala:38` and `:46`: the
   type annotation `Vector[(slick.ast.Node, Ordering)]` inlines a fully-qualified name. This breaks CONTRIBUTING.md
   line 70 ("never inline a fully-qualified name when an `import` would do"). Change the import on line 4 to
   `import slick.ast.{Node, Ordering}` and write `Vector[(Node, Ordering)]` at both sites. While in the file, fix the
   missing space in `nulls: Ordering.NullOrdering =NullsDefault` on line 33 (it should be `= NullsDefault`).
2. `openspec/changes/audit-list-server-sort/measurements.md`, "Decision" paragraph: two corrections.
   - The sentence "a composite index on `source`/`action` cannot order by the computed label" is false. A Postgres
     expression index on `(actor_user_id, (<the label CASE>) COLLATE "C", created_at DESC, id DESC)` could serve the
     action and actor sorts. Restate the real trade-off: such an index would hard-code the label map into a
     migration, so every new label would need a new migration. `source` and `resource` could take a plain composite
     index. That trade-off is why no index is added.
   - Record that the evaluator's independent re-measure of the worst case (heavy owner, `action asc`, offset 49,950)
     on a non-parallel temp table was about 80 ms, with an on-disk external merge. The ~50 ms line is therefore
     exceeded only on the deepest pages of a 50k-event owner. State this as accepted under D5's "only if" wording.

### Non-blocking Suggestions
- `frontend/src/features/settings/ui/SettingsPage.tsx:139`: the section description "…, newest first." is now only
  the default order. Consider "newest first by default", or drop the phrase. This file is outside the diff and the
  phrase was already there under HEL-2030, so it is optional.
- `schemas/audit/audit-events-list-query.schema.json` declares `limit` `minimum: 1` and
  `additionalProperties: false`. The route accepts other `limit` values (it only clamps the maximum) and ignores
  unknown parameters. Either describe the route as it behaves, or note that those two keywords describe the client
  contract only.
- Residue: the evaluator's throwaway user `4931fa19-3fcf-4465-98a2-e99eb2d33e52` (an `@helio.test` address) remains
  in the lane-private DB `helio_hel2047`. `buildUserDeleteSql` refuses that domain, so it was left rather than deleted
  another way. It goes when the lane DB is dropped.
