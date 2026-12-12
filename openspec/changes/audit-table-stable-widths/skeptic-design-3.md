## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD 3dda7b08b0ff54a041c3db87387f8a2733c96ce4 (planning artifacts untracked in the change dir).

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio/.concertino/scratch/driver
  branch=bug/audit-table-stable-widths/HEL-2075`. Lane constraints read and applied (no .env read, no servers, no
  browser use).
- Live code matches design Context: `AuditEventTable.tsx` renders `resourceLabel()` = `type (id)` as one text node;
  five `HEADER_COLUMNS` all `className: "audit-event-table__th"`; `.audit-event-table { width: 100% }`, default
  layout, no column widths; `__token-id` is block/mono/`--text-micro`. `SortableTableColumn.className` is forwarded to
  the `<th>` (`shared/ui/SortableTable.tsx`), so D1's per-column modifier classes need no shared API change, and the
  `<thead>` is built inside `SortableTable` (D1's `<colgroup>` rejection is accurate).
- D1 glyph claim: `SortableTh.tsx:37-44` renders ChevronUp/ChevronDown/neutral icons all at `ICON_SIZE.sm` (the design
  writes them as ▲/▼/⇅; immaterial under a fixed layout anyway).
- Sort keys: `AUDIT_SORT_KEYS = [createdAt, action, resource, actor, source]` (5), default `createdAt desc`;
  `AUDIT_PAGE_SIZE = 50` (`AuditHistorySection.tsx:21`), so >= 60 seeded events give two pages as D5 needs.
- e2e helpers: `currentUserId(request)` exists (`e2e/support/auth.ts:71`); `db.cjs` exports `psql`, strips `jdbc:`,
  reads `DB_USER`, falls back to the backend env file when `DATABASE_URL` is unset (C14 hazard named in D5).
  `hel2047-audit-server-sort.spec.ts` seeds via `POST /api/dashboards`, the precedent D5 cites.
- V91: `audit_events_no_mutation_stmt`/`_row` and `_no_truncate` are all `ENABLE ALWAYS` (lines 111-136), so D5's
  "row is NOT deleted" and tasks.md Standing Constraint C1 are correct.
- D4 precedent `ProvenanceContent.tsx:25-30` (`tabIndex={0}` + `title`, comment "Focusable so the absolute time
  (title) is reachable by keyboard") confirmed; no `jsx-a11y` in the eslint config.
- Round-2 change requests:
  1. Impossible teardown delete -> **resolved.** D5 now inserts with `actor_user_id` = throwaway user, `source='ui'`,
     and states the row is never deleted, citing the trigger; tasks 1.2 and Standing Constraint C1 repeat it.
  2. Non-wrapping id gives a false-green red -> **resolved.** The id is three UUIDs joined by `-` (110 chars) with
     hyphen break opportunities, every 390 px assertion uses that one id, and the expected red is "line-top count >
     1, recorded in the .txt, not a locator timeout". Under the old `table-layout: auto` the column min-content is
     one hyphen segment, so the id wraps at 390 px: the red is real.
  3. Task 2.1 vs D2 -> **resolved.** Task 2.1 now says `width: max(100%, <N>rem)` (not `min-width`).
  Round-2 non-blocking notes (insert after seeding with `now() + 1s`, mapped action labels recorded in the header
  comment, one or two tests only) are all folded into D5.
- Width red is genuine: the 110-char id is the newest row, on page 1 under `createdAt desc` and not under `asc`, so
  the auto-layout Resource column must change width between those two sorts at 1280 px.
- Scope / coverage: AC1 -> 2.1, 1.2, 3.2; AC2 -> 2.2, 2.3, 1.2, 3.2; AC3 (both themes, running app, DESIGN.md) -> 1.1,
  3.3, 2.4. Frontend-only; no API/schema delta needed. No TODO/TBD; the one deferred value (`<N>rem`) has a stated
  range and an acceptance signal (the guard plus screenshots).

### Verdict: CONFIRM

### Non-blocking notes

- `.audit-event-table__td--when` is `white-space: nowrap`. Under `table-layout: fixed` a nowrap timestamp wider than
  its column spills into the Source cell instead of widening the column. When picking `<N>rem` and the percentages,
  size When so a full `toLocaleString()` timestamp fits at the minimum width, or give it the same clip treatment.
  Check it in the 3.3 screenshots.
- `text-overflow: ellipsis` only applies to a block or inline-block box. The new resource-id span needs
  `display: block`, as the token id already has. D3's "styled like the token id" implies this; state it in the CSS.
- The spec scenario says the id "ends in an ellipsis inside its cell". The guard proves one line and horizontal
  scroll but not the ellipsis. A cheap addition: assert the id element's `scrollWidth > clientWidth` before focus.
- tasks 2.4's "DESIGN.md's list-table section" means §6 "List/overview default ordering and column sorting
  (HEL-1022)" (line 712). There is no section by that exact name.
- In the Tab walk to the id, the stops before it are the scroll region (while it overflows) and the five header sort
  buttons. API-seeded session events carry no `actorTokenId`, so no token-id stop comes first. Counting stops is
  fragile; prefer pressing Tab until `document.activeElement` is the id span, with a bounded loop.
