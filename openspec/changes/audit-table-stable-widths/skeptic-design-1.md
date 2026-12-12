## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 3dda7b08b0ff54a041c3db87387f8a2733c96ce4 (planning artifacts untracked in the change dir).

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` -> `READY ambient=... branch=bug/audit-table-stable-widths/HEL-2075`.
- Current code matches design Context: `AuditEventTable.tsx` builds `resourceLabel` as `type (id)` (one text node),
  all five `HEADER_COLUMNS` share `className: "audit-event-table__th"`; `AuditEventTable.css` has `width: 100%`, no
  `table-layout`, no column widths, sticky `th`; `__token-id` is `display: block`, mono, `--text-micro`.
- D1 mechanics: `SortableTable` forwards `column.className` to `SortableTh`'s `<th>` (SortableTable.tsx, the
  `columns.map`), so modifier classes work without touching the shared API. `<thead>` is the first row, so
  `table-layout: fixed` sizes from the header. Header cell content is a `button.sortable-th__btn`
  (`display: inline-flex`, padding 0); all three glyphs use the same `ICON_SIZE.sm`, so the sort state cannot change
  header width. Sticky `th` is independent of table layout algorithm. D1 is sound. `<colgroup>` rejection is accurate
  (SortableTable renders `<table><thead>` with no slot before it). Precedent `SourceListTable.css` (`table-layout:
  fixed` + `th` widths + ellipsis span with `title`) exists as cited.
- D4 lint premise: the repo's `eslint.config.cjs` loads only js/recommended, typescript-eslint, react and
  react-hooks. There is NO `eslint-plugin-jsx-a11y` anywhere in the config, so `no-noninteractive-tabindex` cannot
  fire; a focusable `<span tabIndex={0}>` passes lint without a disable comment. Precedent for a focusable
  non-interactive element carrying a `title` exists: `features/panels/provenance/ProvenanceContent.tsx:28` and `:91`
  (`<time tabIndex={0} title=...>`, comment "Focusable so the absolute time (title) is reachable by keyboard").
  D4's mechanism is acceptable; its contingency paragraph is moot (see note).
- Page size: `AUDIT_PAGE_SIZE = 50` (`AuditHistorySection.tsx:21`). Existing sibling spec
  `e2e/hel2047-audit-server-sort.spec.ts` seeds 51 `dashboard.create` events via the API plus register/login.
- Seeding capability: no e2e spec or `e2e/support/db.cjs` helper inserts `audit_events`; every backend `record`
  call I sampled passes a server-generated id (dashboard/panel UUIDs). So the API alone produces only 36-char UUIDs.
- Scope: ACs map to tasks (AC1 -> 2.1/3.2; AC2 -> 2.2/2.3/3.2; AC3 themes -> 1.1/3.3). No API/schema change, so no
  contract delta needed. No TODO/TBD placeholders; D2's min-width is a bounded executor measurement with an acceptance
  signal (task 2.1), acceptable.

### Verdict: REFUTE

The layout design (D1-D4) is sound. The proof design (D5) cannot reliably go red for the reasons the ticket exists,
and the spec contradicts D4. Both are cheap to fix in the artifacts now and expensive to discover in execution.

### Change Requests

1. **D5 width guard can be vacuously green on the old CSS (defect 1).** D5 says it "seeds a full page (50)" of
   events. Under `table-layout: auto`, column widths depend on the SET of rows shown, not their order. If every
   seeded event fits on page 1, every sort shows the same rows reordered and the widths are identical: the guard
   passes on the buggy CSS. Even with 52+ events (register/login push it to two pages), if the seed is 50
   near-identical `dashboard.create` rows, page 1 differs by only one or two rows per sort and may not move a column
   edge. Revise D5 to require: more than one page of events (>= 51), and a deliberate content mix so page 1's text
   differs materially by sort key/direction (e.g. a cluster of events whose action label / resource / actor text is
   much longer or shorter than the rest, positioned so it lands on page 1 under some sorts and page 2 under others).
   State the expected red: at least one header width differs from the default sort by more than 0.5 px on the old
   CSS, recorded with the measured numbers in the committed red .txt.

2. **D5 390 px assertion would go red for the wrong reason on the old CSS (defect 2).** On the old markup there is
   no id element: the id is inside the text node `type (id)`. An assertion that locates "the long id's element" fails
   with a missing locator, which is a structural failure, not proof that the id wraps. Revise D5 so the 390 px check
   locates the id by its TEXT within the Resource cell (exists in both old and new markup) and measures wrapping
   directly, e.g. a DOM `Range` over the id's text and a count of distinct line tops in `getClientRects()` (> 1 =
   wrapped). Prefer this over "height equals its line height": `line-height` here is likely `normal`, which does not
   compute to a px value to compare against. The red .txt must show the wrap measurement failing, not a
   locator timeout.

3. **D5 does not say how a resource id "longer than its column" is produced.** The API only records 36-char
   server-generated UUIDs, and D3 itself argues a UUID will usually fit its column on its own line, so the
   truncation, `scrollWidth > clientWidth` and focus-reveal assertions may have nothing to truncate. Name the seed
   mechanism in D5: either (a) a direct `audit_events` insert through `e2e/support/db.cjs`'s `psql` with an over-long
   `resource_id` (free-form `Option[String]`), deleted by exact id in teardown, and run with the lane `DATABASE_URL`
   per C14 (db.cjs silently falls back to the shared dev DB otherwise); or (b) column widths chosen so a UUID is
   provably truncated at the tested width, with that stated. Same for the actor token id if the guard claims
   coverage of it (otherwise say the token-id treatment is covered by jest structure checks only).

4. **Spec contradicts D4.** `specs/audit-events-ui/spec.md` says a resource id and token id "SHALL each render on a
   single line that never wraps", while D4 deliberately wraps the id in place on `:focus-visible`
   (`white-space: normal; overflow-wrap: anywhere`). Reword the requirement to "renders on a single line that never
   wraps, except while focused, when it is shown in full within its cell" (or equivalent), so the spec and the guard's
   focus-reveal assertion agree.

### Non-blocking notes

- D4's lint contingency ("if `no-noninteractive-tabindex` refuses...") is moot: jsx-a11y is not installed. Replace
  it with the fact and cite `ProvenanceContent.tsx:28` as the precedent, so task 2.3 does not chase a rule that
  cannot fire.
- `:focus-visible` vs a programmatic focus: after the guard clicks sort headers with the mouse, a later
  `locator.focus()` may not match `:focus-visible` in Chromium. Have the guard reach the id with keyboard `Tab`
  presses (which is also the user path the AC names), or reveal on `:focus` (a click-focus expanding the id is
  harmless). Decide which and say it in D4/D5.
- `min-width` on a `<table>` is honoured by Chromium/TablesNG but is formally undefined in CSS 2.1; if cross-engine
  certainty matters, `width: max(100%, <N>rem)` is an equivalent single declaration.
- Keep the five percentage widths summing to 100% (or leave exactly one column unsized) so the fixed algorithm does
  not redistribute.
- Consider a one-line DESIGN.md note (list-table section already names `AuditEventTable`) for the "truncated value:
  full text in DOM + `title` + focusable reveal" pattern, so the next table copies it rather than reinventing it.
