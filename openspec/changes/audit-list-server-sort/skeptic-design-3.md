## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD 76649ba9f596f1ae7cbd8ecb9b65c6c6af0dcb2c. The planning artifacts are untracked in the worktree.

### What I verified (with evidence)

- Spawn guard: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=feature/audit-list-server-sort/HEL-2047`.
- I read the current ticket.md, proposal.md, design.md, tasks.md, both spec deltas and skeptic-design-2.md. I then checked the claims against the live code.

**Round-2 change requests: are they resolved?**

- **CR1 (DESIGN.md amendment): resolved.**
  - D2a, task 3.4 and the proposal's Impact "Docs" line all scope the amendment to the "List/overview default ordering and column sorting (HEL-1022)" section only.
  - I checked the live text at DESIGN.md:675-720. Line 696 says "Sorting itself never re-fetches or adds a query param". Line 715 has the stale "never overflows (`AuditEventTable`)" example. The plan targets exactly these two passages.
  - The amendment names `AuditEventTable` as the first instance: a controlled `SortableTable` driven by the requested sort, re-fetching page 1, with no `useSortedRows`. That is what CR1 asked for.
- **CR2 (strict guard, sign-out reset test): resolved.**
  - D7 now says the guard is strict. A fulfilled or rejected action is applied only when its `requestId` equals the recorded latest pending id. With none recorded (the initial state, or after `clearAuth`), every such action is dropped.
  - The live code supports this. `store.ts:95-100` resets every slice that does not reset itself back to its initial state on `clearAuth`, and `auditEvents` is not in `SELF_RESETTING`. So after sign-out no pending id is recorded, and user A's late response is dropped.
  - Task 3.1 and Impact name `frontend/src/shared/session/signOutReset.slices.test.ts`. The `auditEvents` seed changes to a `pending` action, and the guard and its "seed landed" assertion are not loosened.
  - I checked the test (lines 53-54 and 92-99). A `pending` seed sets `status: "loading"` and `requested`, so the slice moves off its initial state and the assertion still holds. `clearAuth` then restores the initial state.
  - The optional `pending(A)` -> `clearAuth` -> `fulfilled(A)` slice test is planned.
- **Round-2 non-blocking notes: folded in.**
  - The `SimpleExpression` COLLATE wrapper (a constant, never applied to the uuid column) is in D2.
  - The `ACTION_LABELS` export is in D7 and task 3.1. Today it is a module-private `const` at actionLabels.ts:9.
  - The null-token "sorts last" change from HEL-2030 is stated in D2.
  - The "never overflows" fix is in D2a.

**Checks against live code (re-run cold)**

- `auditEventsSlice.ts` has no requestId guard and no sort state today. The thunk arg is `{offset, limit} | void`. D7's planned changes are all net-new, and nothing contradicts them.
- `AuditHistorySection.tsx` retries with `goTo(offset)` at line 49, using the fulfilled offset. D7 (ii) replaces this with the recorded `requested` value, and the UI delta has a Retry scenario for it.
- `AuditEventRoutes.scala:44` uses `parameters(...)`, which keeps only the first value. D1's switch to `parameterMultiMap` for a repeated `sort`/`direction` is needed and is planned in task 2.2.
- `AuditEventRepository.findPaged` (line 95) is Slick-lifted, and the other list queries sort by `createdAt.desc`. Adding ORDER BY terms does not touch the scope predicate.
- `case-classes.mjs:45/84` has the `SKIP` set that D6 and task 2.4 extend. `schemas/audit/` holds only the response schema today, so the new query schema does not collide with anything.
- Label claims: in actionLabels.ts, `dashboard.create` is "Created dashboard" and `auth.login` is "Signed in". 'C' (0x43) < 'S' (0x53) in byte order, so task 1.2's example holds. As codes, `auth.login` sorts before `dashboard.create`, so the example really does tell a label sort from a code sort.
- Other consumers of `fetchAuditEvents`:
  - `SettingsPage.test.tsx` mocks the service, so it is unaffected by the new parameters.
  - `renderWithStore.tsx` and `store.ts` only register the reducer.
  - No other file dispatches a bare `fulfilled`, so the signOutReset test is the only one that would break.
- AC trace:
  - AC1 (allow-list, `400`, never ignored): D1, the API delta, tasks 1.2/2.1/2.2.
  - AC2 (stable paging with an id tiebreak, schema and seam): D3/D6, the MODIFIED Pagination requirement, tasks 1.3/1.5/2.4.
  - AC3 (page-1 re-fetch, note removed): D7, the UI delta, tasks 1.6/3.2/3.3/4.2.
  - Driver brief: RLS is covered by D4/1.4, EXPLAIN and the migration rule by D5/2.5, both themes at 1280/390 px by 4.3, red-first by C12/1.7, and HEL-2035/2029 avoidance by C16.

### Verdict: CONFIRM

### Non-blocking notes

- Two spec scenarios use wording that a reader could take as "codes": the UI delta's "lists the events with the smallest actions", and the API delta's "the smallest action values". The requirement text above each scenario says "label", so the scenarios are not wrong. Writing "smallest action labels" in both would leave no room for a code-order reading at the final gate.
- The guard state that `clearAuth` resets (the latest pending id, `requested`) must live inside the `auditEvents` slice state, so the root reducer's reset clears it. If the executor keeps it in a module variable instead, it escapes the reset. D7 implies slice state but does not say so outright.
