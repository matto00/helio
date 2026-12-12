## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 3dda7b08b0ff54a041c3db87387f8a2733c96ce4 (planning artifacts untracked in the change dir).

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio/.concertino/scratch/driver
  branch=bug/audit-table-stable-widths/HEL-2075`. Lane constraints read and applied (no .env read, no servers
  started, no shared-browser navigation).
- Current code (`frontend/src/features/audit/ui/AuditEventTable.tsx`, `.css`) matches design Context: one text
  node `type (id)`, five `HEADER_COLUMNS` sharing `audit-event-table__th`, `width: 100%`, default `table-layout`,
  no column widths, `__token-id` block/mono/micro. No ancestor rule sets `overflow-wrap`/`word-break` on the table
  (`grep` over `frontend/src/**/*.css`: the only Settings hit is `.settings-row__label`, not the audit table).
- `e2e/support/db.cjs` API: exports `psql(sql, label?, connection?)` (stdin SQL through `psql -q -At -v
  ON_ERROR_STOP=1 <url>`), plus `dbConnection`, `credentialEnv`, `scrubSecrets`, `readBackendEnv`. It accepts the
  JDBC form (`replace(/^jdbc:/, "")`) and maps `DB_USER` to `PGUSER`, so the C14 value
  `jdbc:postgresql://localhost:5432/helio_hel2075` + `DB_USER=$USER` works there. It falls back to `backend/.env`
  when `DATABASE_URL` is unset (C14 hazard correctly named in D5).
- `audit_events` shape (`V91__audit_events.sql`): `id uuid default gen_random_uuid()`, `actor_user_id uuid` (soft
  ref, no FK), `actor_token_id`, `source` CHECK in (`ui`,`pat`,`mcp`,`system`), `action`, `resource_type`,
  `resource_id TEXT NULL`, `metadata jsonb default '{}'`, `created_at default now()`. FORCE RLS with a SELECT-only
  owner policy and NO insert policy: an insert must run as a BYPASSRLS/superuser role. Locally the lane user is a
  superuser (`select rolsuper ... current_user` -> `matt|t|f`); CI's e2e DB user is the docker `POSTGRES_USER: helio`
  (superuser). So the INSERT via `db.cjs` `psql` is feasible. The read path (`AuditEventRepository.findPaged`)
  filters `actor_user_id = caller`, so the inserted row must carry the throwaway user's id
  (`e2e/support/auth.ts` `currentUserId(request)` provides it).
- **`audit_events` is append-only for every role:** V91 installs `audit_events_no_mutation_stmt` (BEFORE UPDATE OR
  DELETE, FOR EACH STATEMENT, `ENABLE ALWAYS`) raising SQLSTATE 23001. Triggers fire for superusers too, and the
  statement-level trigger fires before any row is matched. No later migration drops it (only V91/V99 mention it;
  V99 merely cites it as precedent). `buildUserDeleteSql` (`e2e/support/userCleanupCore.cjs`) never touches
  `audit_events`; every existing spec's audit rows (e.g. hel2047's 53 per test) are left as orphans by design.
- Round-1 change requests:
  1. Vacuous width guard -> **resolved.** D5 now seeds >= 60 events with a deliberately longer-text cluster placed
     to move between pages by sort, and states the expected red with measured numbers. The over-long-id row (newest
     `created_at`, on page 1 only under some sorts) independently guarantees a large Resource-width swing on the old
     auto layout.
  2. 390 px red for the wrong reason -> **resolved in mechanism** (text `Range`, `getClientRects()` line tops,
     "not a locator timeout"), but see CR2 below: the chosen id may not wrap at all on the old CSS.
  3. How a long id is produced -> **partly resolved.** The insert mechanism is named and feasible, but its teardown
     is impossible (CR1).
  4. Spec vs D4 -> **resolved.** The requirement now reads "never wraps, except while the id itself has focus", and
     D4 reveals on `:focus`, so spec, design and the Tab-driven guard agree. Round-1 non-blocking notes (jsx-a11y
     moot with `ProvenanceContent.tsx:28` precedent, `:focus` vs `:focus-visible`, `width: max()`, widths summing to
     100%, DESIGN.md note) are all folded in.
- Scope: AC1 -> 2.1/3.2; AC2 -> 2.2/2.3/3.2; AC3 (themes) -> 1.1/3.3. Frontend-only, no contract delta needed. No
  TODO/TBD.

### Verdict: REFUTE

D1-D4 are sound. Two defects in D5 would surface only in execution, one as a guaranteed teardown failure, the other
as a red run that is not red.

### Change Requests

1. **D5's "deleted by exact id in teardown" cannot work.** `audit_events` rejects every DELETE (and UPDATE and
   TRUNCATE) through the V91 statement-level `ENABLE ALWAYS` trigger, SQLSTATE 23001, for every role including a
   superuser. A teardown `DELETE FROM audit_events WHERE id = ...` throws and fails the spec (or its afterAll) on
   every run. Revise D5 (and any teardown task) to: insert with `actor_user_id` = the throwaway user's id (from
   `currentUserId`), `source` in the CHECK set, and leave the row in place, as every existing spec leaves its audit
   rows: after the registry teardown deletes the user, the row is an orphan visible to no app-pool reader (the read
   path is owner-scoped). State this explicitly so the executor does not attempt a delete or work around the trigger.

2. **The over-long id as specified may not wrap on the old CSS, so the 390 px red can be a false green.** D5 says
   "about 120 characters, no spaces". With `overflow-wrap: normal` (no ancestor overrides it, verified) a string with
   no break opportunity never wraps: under the old `table-layout: auto` its min-content width widens the Resource
   column and the table overflows the scroll box, leaving the id on ONE line, so "line-top count > 1" is not the
   expected red; it would pass on the buggy CSS. The ticket's real symptom is a UUID wrapping at its hyphens. Revise
   D5 so that (a) the old-CSS wrap check runs on an id with break opportunities: either the real 36-character
   dashboard UUID the API already records (on page 1 under the default sort if the seed order is chosen so), or an
   over-long id composed of hyphenated segments (for example several UUIDs joined by `-`), with the choice stated;
   and (b) the truncation / `scrollWidth > clientWidth` / Tab-reveal assertions use the over-long id, which must
   therefore also be hyphenated (or the design must say which id each assertion uses). The committed red .txt must
   show the line-top count > 1 for the id the wrap assertion actually measures.

3. **tasks.md 2.1 contradicts D2.** Task 2.1 says "a rem `min-width`"; D2 deliberately specifies
   `width: max(100%, <N>rem)` instead of `min-width` on a table. Align task 2.1 with D2 so the implementer cannot read
   it two ways.

### Non-blocking notes

- D5 relies on the default sort being `createdAt desc` and on the inserted row's `created_at` being newest. Insert
  it AFTER all API seeding (or with an explicit `created_at = now() + interval '1 second'`) so the ordering is not a
  same-millisecond tie broken by id.
- The longer-text cluster is left to the executor ("e.g. a different action/resource type"). Pick action labels
  `actionLabels.ts` actually maps (an unmapped action may render its raw key) and record the chosen events in the
  spec header comment.
- Keep the spec to one or two tests (no theme x viewport matrix like hel2047's four): it has no shard-weight row yet.
