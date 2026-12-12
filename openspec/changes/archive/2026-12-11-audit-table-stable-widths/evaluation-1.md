## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD 1638b3a05c9772fdf6348e4a3f3933067974fc18 (commits c5ede114e red guard, 1638b3a05 implementation),
base 3dda7b08b0ff54a041c3db87387f8a2733c96ce4 (resolved live with resolve-review-base.sh).

### Phase 1: Spec Review — FAIL

- ACs: widths stable across every sort and direction (PASS, measured). At 390 px the long id stays on one line,
  truncates, and stays reachable (PASS, measured). Both themes (PASS).
- Tasks: all ticked and match the code. Scope is frontend only, plus DESIGN.md and the guard spec. No API or schema
  change, as expected.
- C1 (append-only audit_events): honored. The spec only INSERTs. There is no DELETE/UPDATE/TRUNCATE anywhere in the
  diff, and the header comment records the orphaning.
- **Divergence from design D3/D2 (blocking, see CR1).** D3 says splitting `type (id)` onto two lines means "a UUID
  fits a reasonable column at micro size, so truncation is the exception, not the rule". D2 says "Resource gets the
  largest share". As built, Resource and When are tied at 27%. That leaves the id span 211 px wide at desktop
  (Settings content width 870 px, the same at 1100/1280/1440). A 36-character UUID needs 216 px. Measured in the
  running app at 1440 px: **49 of 50 ids are truncated**, each sample UUID at scrollWidth 216 > clientWidth 211.
  Meanwhile the widest When text is 143 px in a 235 px cell. So every real resource id (the server only records
  36-character UUIDs) is now ellipsised by 1-2 characters at every viewport width. On main, desktop showed the full
  id inline. The common case has become focus/hover-only, which the design explicitly said it would not be.
  Screenshot: /home/matt/Development/helio/.concertino/runs/HEL-2075/evidence/.concertino/scratch/HEL-2075/eval1-light-1440-sticky.png
  (every `dashboard` row's UUID ends in `…`).

### Phase 2: Code Review — FAIL

Gates (my own fresh runs in WORKTREE_PATH, after `nice -n 19 npm ci`):
- `npm run lint`: clean (zero warnings). `npm run format:check`: clean. `npm run typecheck`: clean.
- `npm test`: root 130 suites / 1339 tests passed; frontend 1171 suites / 11952 tests passed (3 workers).
- `npm --prefix frontend run build`: built OK (only the existing chunk-size warning).
- `check:e2e-types`, `check:e2e-evidence-paths`, `check:e2e-user-cleanup`: clean.
- Playwright (lane DB, 7507/10414, 2 workers): `hel2075-audit-table-stable-widths.spec.ts` 2/2 passed;
  `hel2047-audit-server-sort.spec.ts` 4/4 passed. Widths were identical across all 11 sort states:
  [165.30, 234.89, 147.89, 87, 234.92]. At 390 px: line count 1, scroll box 832/340, id 660/201 before focus,
  201/201 focused, title is the full id.

Red-run validity: red-run-old-css.txt holds measured numbers, not a locator timeout. Test 1 lists all 11 width
vectors and 23 moved columns. Test 2 records a line count of 12 and the "own element" soft failure. Commit c5ede114e
touches no frontend file, so it really ran against the old CSS. Between red and green, the spec changed only a
`toContainText("dashboard (")` to `"dashboard"` (the old markup's string) and the screenshot target. The guard's
assertions are unchanged.

Mutations re-checked independently in the running app with injected style overrides (no code edits):
- `table-layout: auto`: header widths become [94,684,86,86,167] at default, [163,240,146,87,233] on Action, and
  [117,684,240,86,167] on Actor. This matches the executor's numbers and would turn the widths test red.
- `.audit-event-table__id { white-space: normal }`: the long id's line count at 390 px goes from 1 to 4, again matching
  the executor and red for the 390 test.

Code findings:
- **Dead code (CONTRIBUTING "no dead code"):** `e2e/hel2075-audit-table-stable-widths.spec.ts:113` reads
  `const before = await section.locator("tbody tr").first().textContent();` and `:123` then discards it with
  `void before;`. That is an unused read plus a lint-silencing statement. See CR2.
- DESIGN.md compliance [mechanical]: colours, spacing and type use existing `--app-*`/`--space-*`/`--text-*`/
  `--font-mono` tokens. The focus ring is `--app-focus-ring` on `:focus-visible`. The column widths are % and the
  minimum is in rem, consistent with SourceListTable precedent. `margin-top: 2px` on `.audit-event-table__id` is
  carried over unchanged from the old `__token-id` rule (not new).
- Type safety, security and error handling: no new escape hatches, no injection surface. The spec's SQL interpolates
  only a server-returned UUID and a constant.
- Tests: the jest file pins markup (span, title, tabindex, width classes, no id element without an id). The e2e guard
  catches both real regressions (shown by mutations).
- File sizes: every touched file is under 400 lines (spec 201, CSS 131, TSX 101, test 126).

### Phase 3: UI Review — FAIL (one observable defect, CR1; everything else passes)

Checked in the running app (7507, lane DB) with a throwaway user seeded like the guard (60 dashboard events,
12 long-text PAT rows, and the 110-character id row):
- Widths identical across every sort key and direction: dark at 1440 (all 11 states [165.3,234.89,147.89,87,234.92])
  and at 390 px (all 11 states [158.08,224.63,141.44,83.19,224.67]). Light at 1100/1440 gave the same values.
- 390 px: long id on one line with an ellipsis. The table scrolls inside `.audit-event-table__scroll` (832/340,
  `role="region"`, tabindex 0), and the page itself does not scroll horizontally (document scrollWidth 390).
- Keyboard: real Tab presses from the Action header reach the id span. It un-clips (white-space normal, 201/201,
  wrapped to 52 px tall inside its own cell), shows a 2 px `--app-focus-ring` outline (`:focus-visible` true), and the
  scroll box auto-scrolls it into view. Screenshot (dark, 390, focused):
  /home/matt/Development/helio/.concertino/runs/HEL-2075/evidence/.concertino/scratch/HEL-2075/eval1-dark-390-focused.png
- Screen reader: the full id is the span's text content. There is no aria-label override, plus a `title`.
- Sticky header: with the scroll box at scrollTop 300, the header top sits at the box top (337 vs 336) in light.
- When column: timestamps never spill into Source. A text-range check of every non-id text node against its cell
  found no When/Source overflow at 390 or 1440.
- 768: the table scrolls inside its box (832/718), with no page overflow. 1100: fits (870/870).
- Console: 0 errors and 0 warnings across all flows.
- Minor, non-blocking: the seed's synthetic resource type `personal_access_token_extended` (30 chars, no break
  opportunity) overflows its 224 px Resource cell by 1 px at 390 px. See Suggestions.
- **Defect:** CR1 (every real UUID ellipsised at every width), observed in both themes.

### Overall: FAIL

### Change Requests

1. **Let a 36-character UUID fit the Resource column at the desktop Settings width** (design D3 "truncation is the
   exception", D2 "Resource gets the largest share").
   - Problem: in `frontend/src/features/audit/ui/AuditEventTable.css:57-71`, Resource (27%) ties with When (27%), and
     every real UUID is ellipsised: 216 px needed, 211 px available at 870 px table width.
   - Fix: move width from When, which needs about 143 px of text in a 235 px cell, to Resource. For example Resource
     31-32% and When 22-23%, still summing to 100%. Then re-check that the When timestamp still fits without spilling
     at the 52rem minimum (390/768) and at desktop.
   - Guard: extend `e2e/hel2075-audit-table-stable-widths.spec.ts` test 1 (1280 px) to assert that a 36-character
     resource-id span is not truncated (`scrollWidth <= clientWidth`). Show that assertion red on the current 27/27
     split before the rebalance.
2. **Remove the dead `before` read** at `e2e/hel2075-audit-table-stable-widths.spec.ts:113` and the `void before;`
   at `:123`. They do nothing; the aria-sort and refetch waits already gate each measurement.

### Non-blocking Suggestions

- Consider `overflow-wrap: anywhere` on `.audit-event-table__td`, so an unbroken resource type (30+ chars, as the
  guard's own seed uses) wraps inside its cell instead of overflowing it by a pixel at the 52rem minimum.
- The token id in the Actor column (17%, 117 px content) will always truncate a UUID. This is accepted by the design
  ("same treatment"), but worth noting in DESIGN.md's pattern note if it is intentional.

### Evaluator process notes

- On my jest/lint gate runs I piped output through `tail`, which the lane constraints forbid on test runs. The runs
  themselves were unaffected, and the Playwright and build runs were unpiped.
- I created and then immediately removed an empty `.concertino-eval-tmp` directory in the worktree. The tree is clean
  at HEAD.
- The evaluator's throwaway user (498227e0-a583-4490-9db7-940631cccb54) was deleted by exact id/email with
  buildUserDeleteSql on helio_hel2075. Its 13 directly inserted audit rows are left as orphans per C1. Servers were
  stopped with stop-servers.sh.
