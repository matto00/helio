## Context

See proposal.md (Why). Current state, main 3dda7b08b:

- `frontend/src/features/audit/ui/AuditEventTable.tsx` renders a controlled `SortableTable` (HEL-2047) inside
  `.audit-event-table__scroll`, a bounded scroll box (both axes, `max-height: 480px`, sticky header, a keyboard
  `role="region"` only while it overflows, via `useScrollEdges`).
- `AuditEventTable.css` sets `.audit-event-table { width: 100% }` with the default `table-layout: auto` and no column
  widths, so each sort's page 1 re-lays the columns out from its own text.
- The resource cell is the string `type (id)`; it can wrap anywhere. The actor cell already puts an optional
  `actorTokenId` on its own line (`.audit-event-table__token-id`, mono, `--text-micro`, `display: block`).
- `resource_id` is a free-form `Option[String]` on the backend (`AuditEventRepository`), so its length is unbounded;
  in practice ids are UUIDs (36 characters).
- Precedent for a fixed-layout list table: `frontend/src/features/sources/ui/SourceListTable.css` (`table-layout:
  fixed` plus `th:nth-child` widths) and `shared/ui/DataGrid.frame.css`.

## Goals / Non-Goals

**Goals:** widths independent of page contents at every viewport width; no wrapping id at 390 px; a truncated id
reachable by screen reader, pointer and keyboard; both themes unchanged in colour.

**Non-Goals:** changing `SortableTable`'s API, the other list tables, sorting/paging, or any token values.

## Decisions

**D1. `table-layout: fixed` with per-column widths set in CSS on the header cells.** Under a fixed layout the
browser takes column widths from the first row (the header), never from body text, so a re-sort cannot move them.
Widths go on modifier classes added to each `HEADER_COLUMNS` entry's `className` (for example
`audit-event-table__th--resource`), not `nth-child`, so a column reorder cannot silently mis-size. The five
percentage widths sum to 100% so the fixed algorithm never redistributes. Header widths cannot vary with sort state
either: every `SortableTh` glyph (▲/▼/⇅) is the same `ICON_SIZE.sm`. Alternative
rejected: a JS measurement of the widest cell (re-runs per fetch, the driver forbids it, and it would still jump on
the first paint of a new page). Alternative rejected: `<colgroup>`, because `SortableTable` builds the `<thead>`
itself and has no slot before it; adding one would widen the shared component's API for one table.

**D2. A minimum table width in `rem`, so narrow viewports scroll instead of squeezing.** `.audit-event-table` gets
`width: max(100%, <N>rem)` (one declaration, defined behaviour across engines, unlike `min-width` on a table), with
`<N>` large enough that every column keeps a usable width (the executor measures and
picks it, about 40-48 rem; Resource gets the largest share). Below it the existing `.audit-event-table__scroll`
scrolls horizontally, which is already keyboard reachable (`role="region"`, `tabIndex=0` while overflowing). Widths
are rem/percent values, not new tokens: DESIGN.md has no column-width tokens, and SourceListTable uses percentages.
Spacing, type and colour keep using the existing `--space-*`, `--text-*` and `--app-*` tokens.

**D3. The resource id gets its own line, styled like the token id, and never wraps.** The cell renders the
resource type as text and, when present, the id in a `<span>` with the existing mono micro style, `white-space:
nowrap; overflow: hidden; text-overflow: ellipsis`. The token id in the Actor cell gets the same treatment, because
a 36-character token id is the same shape of problem. Splitting `type (id)` into two lines also means a UUID fits a
reasonable column at micro size, so truncation is the exception, not the rule.

**D4. Full value reachability.** Screen reader: the full id is the element's text content (the ellipsis is
presentational), so it is read in full; no `aria-label` override is needed or wanted. Pointer: `title` carries the
full id. Keyboard: the id span is focusable (`tabIndex={0}`) and on `:focus` (not only `:focus-visible`, so a
click-focus or a programmatic focus reveals it too, which is harmless) drops the clipping (`white-space: normal;
overflow-wrap: anywhere; overflow: visible`), so the full value is shown in place, wrapped inside its own cell; the
`--app-focus-ring` outline shows on `:focus-visible`. Only rows that have an id get the tab stop. Lint: the repo's
`eslint.config.cjs` has no `eslint-plugin-jsx-a11y`, so a focusable `<span>` passes with no disable comment; the
precedent is `features/panels/provenance/ProvenanceContent.tsx:28` (`<time tabIndex={0} title=...>`, focusable so
its `title` value is keyboard reachable). Alternative rejected: making only truncated ids focusable, which needs a JS
overflow measurement. Alternative rejected: no truncation and an unbounded column, which lets one long id dominate
the table again. A short DESIGN.md note in the list-table section records this "truncated value: full text in the
DOM + `title` + focus reveal" pattern so the next table copies it.

**D5. Proof is a Playwright spec, not jest.** jsdom has no layout, so a jest/RTL test can only assert classes and
attributes (kept as a cheap structural check: id span, `title`, `tabIndex`; the actor token id's treatment is
covered by these jest structure checks only). The layout guard is a new e2e spec,
`e2e/hel2075-audit-table-stable-widths.spec.ts`:

- **Seed (more than one page, deliberately uneven text).** A fresh registered user; at least 60 audit events
  through the API (as `hel2047-audit-server-sort.spec.ts` does), mixed so page 1's text differs materially by sort:
  a cluster of events whose action label and resource text are much longer than the rest (e.g. a different
  action/resource type), sized so it lands on page 1 under some sort keys/directions and on page 2 under others.
  Action labels in the cluster are ones `actionLabels.ts` actually maps (an unmapped action renders its raw key);
  the chosen events are recorded in the spec's header comment. Plus ONE event with an over-long, hyphenated
  `resource_id` (three UUIDs joined by `-`, 110 characters, so it has break opportunities at its hyphens exactly as
  the ticket's real symptom, a UUID wrapping at its hyphens), inserted directly into `audit_events` through
  `e2e/support/db.cjs`'s `psql` with `actor_user_id` = the throwaway user's id (`currentUserId` in
  `e2e/support/auth.ts`, since the read path is owner-scoped), `source` in the CHECK set (`ui`), and
  `created_at = now() + interval '1 second'`, AFTER all API seeding, so it is the newest row and on page 1 under the
  default sort with no same-millisecond tie. The lane `DATABASE_URL` (JDBC form, `DB_USER=$USER`, both accepted by
  `db.cjs`) is exported for the run (C14: `db.cjs` falls back to the shared dev DB without it). The insert needs a
  superuser/BYPASSRLS role (FORCE RLS, no insert policy): true for the lane user locally and CI's e2e user.
  **The row is NOT deleted.** `audit_events` is append-only for every role (V91's statement-level `ENABLE ALWAYS`
  trigger rejects UPDATE/DELETE/TRUNCATE with SQLSTATE 23001, superusers included), so no teardown may delete it or
  work around the trigger; like every existing spec's audit rows (`buildUserDeleteSql` never touches
  `audit_events`), it is left as an orphan once the registry teardown deletes the user, visible to no reader. The
  API only records server-generated 36-character UUIDs, so this insert is how "an id longer than its column" is
  produced.
- **(a) Widths.** Record every header cell's `getBoundingClientRect().width` at a fixed desktop viewport for the
  default sort and for each of the 5 sort keys in each direction, and assert each equals the default within 0.5 px.
  Expected red on the old CSS: at least one header differs by more than 0.5 px, and the committed red .txt carries
  the measured numbers.
- **(b) 390 px.** Every 390 px assertion uses the over-long hyphenated id. At 390 x 844 (default sort), locate it
  by its TEXT inside the Resource cell (present
  in both old and new markup), build a DOM `Range` over that text and count distinct line tops in
  `getClientRects()`: more than 1 is a wrap. Assert exactly 1, that the scroll box's `scrollWidth > clientWidth`
  (it scrolls horizontally), and, after reaching the id with keyboard `Tab` presses, that it is shown in full
  (its element's `scrollWidth <= clientWidth` or its text range is no longer clipped). Expected red on the old CSS:
  the line-top count for that id is greater than 1 (it wraps at its hyphens), not a locator timeout, and the red
  .txt records the count.
- **Size.** One or two tests only (no theme x viewport matrix): the spec has no shard-weight row yet. Themes are
  proven by the screenshots in tasks 1.1 and 3.3.

It is run once against the old CSS (red, committed as .txt) before the implementation. New spec: no shard-weight row
yet (HEL-2087 regenerates them); keep it fast.

## Risks / Trade-offs

- [One tab stop per row with an id adds keyboard travel through a 50-row page] → acceptable for a read-only audit
  table; the whole table is already a single scroll region, and the gain is that no value is pointer-only.
- [Fixed widths can make a short page look sparse on wide screens] → percentages of a 100%-wide table, so columns
  still share the available width; only the minimum is absolute.
- [Sticky header under `table-layout: fixed`] → the header cells keep `position: sticky`; verified in the running
  app in both themes as part of the UI evidence.

## Migration Plan

Frontend-only CSS/markup change; rollback is a revert. No data or API migration.

## Planner Notes

- Self-approved: frontend-only, no new dependency, no API change, no token additions.
- The ticket allows truncation or scrolling; D2+D3 do both: the table scrolls inside its area below its minimum
  width, and an id wider than its column truncates with its value reachable.
