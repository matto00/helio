## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD d8c853d3ed6c9813df910f4a6832542e808374f4 (new this cycle: 54f5005dc, the red guard for CR1; d8c853d3e,
the fix). Base 3dda7b08b (resolved live).

### Phase 1: Spec Review — PASS

- **CR1 (evaluation-1):** resolved. Resource is now 32% and When 22%; the five widths still sum to 100. This matches
  design D2 (Resource has the largest share) and D3 (truncating an id is the exception). 0 of 49-50 standard UUIDs are
  truncated in any sort state, at 390, 768 and 1440 px, in both themes.
- **CR2:** resolved. The dead `before` read and `void before;` are gone.
- **Acceptance criteria:**
  - Widths stay stable across every sort and direction.
  - The long id never wraps at 390 px and stays reachable.
  - Both themes were checked in the running app.
- **Constraint C1:** honored. Neither spec nor evaluator deletes, updates or truncates `audit_events`.
- **Scope:** unchanged (frontend + DESIGN.md + spec). Tasks and the evidence files match the code.

### Phase 2: Code Review — PASS

**Gates.** All are fresh runs in WORKTREE_PATH with no pipes, reading stdout directly.

| Gate | Result |
| --- | --- |
| lint, format:check, typecheck | clean |
| check:e2e-types, check:e2e-evidence-paths, check:e2e-user-cleanup | clean |
| `npm test` (3 workers), root | 130 suites / 1339 tests passed |
| `npm test` (3 workers), frontend | 1171 suites / 11952 tests passed |
| `npm --prefix frontend run build` | OK |

**Playwright** (lane DB, 7507/10414, 2 workers):
- Light theme: hel2075 2/2 and hel2047 4/4 passed.
- Dark theme (`HEL2075_THEME=dark`): hel2075 2/2 passed.
- At 1280 px, all 11 sort states gave identical widths: [165.30, 278.39, 147.89, 87, 191.42]. 0 ids were truncated.
- At 390 px: the long id sits on 1 line, the scroll box is 832/340, and the id measures 660/242 before focus and
  242/242 when focused. The `title` is the full id.

**Red run for CR1 is genuine.**
- Commit 54f5005dc changes only the spec and the red .txt, with no CSS, so it ran on the 27/27 split.
- The .txt records the measured failure: 49 ids at 216 > 211 px, not a timeout.
- My cycle-1 measurement in the running app found the same 49/50 at 216/211.

**Mutations re-confirmed independently** in the running app, using injected CSS overrides with no code edits:
- `table-layout: auto`: widths 86,684,240,86,170 before the sort and 157,266,140,86,183 after the Action sort, so the
  widths test goes red.
- `.audit-event-table__id { white-space: normal }`: the long id takes 3 lines instead of 1, so the 390 px test goes red.
  This matches the executor's evidence.
- When 12% / Resource 42%: the spec's `spilledWhenCells` detector flags 50 cells, so the new When-spill assertion can
  fail.
- `overflow-wrap: anywhere`, probed through the DOM (one type cell lengthened to 49 unbroken characters at 768 px):
  - With the rule, the text wraps onto 2 lines and stays 16 px inside the cell.
  - With `overflow-wrap: normal` forced, it stays on 1 line and overflows the cell by 84.9 px.

**Other checks:**
- **Code quality:** no dead code remains. The `overflow-wrap` rule has an explanatory comment and does not affect the
  nowrap id span (that span has its own rule).
- **DESIGN.md mechanical rules:** only existing tokens are used. The widths are percentages, as in the SourceListTable
  precedent.
- **File sizes:** spec 224 lines, CSS 134 lines, both well under 400.

### Phase 3: UI Review — PASS

Checked in the running app (7507, lane DB) with my own throwaway user. The seed:
- 60 dashboard events;
- 12 rows with the unbroken 30-character type `personal_access_token_extended` and PAT token ids, made the newest so
  they sit on page 1 under the default sort;
- the 110-character id row, newest of all.

Results:
- **Widths, light, 390 px:** identical in all 11 sort states: 158.08 / 266.23 / 141.44 / 83.19 / 183.06.
- **Widths, light, 1440 px:** identical in all 11 states: 165.3 / 278.39 / 147.89 / 87 / 191.42.
- **Widths, dark, 768 px:** a single distinct width vector across all 11 states.
- **No text spills past its cell** in any state at 390 (light), 768 (dark) or 1440 (light). This is a text-range check
  of every non-id text node against its cell edge.
- **The 30-character unbroken type** (the cycle-1 1 px overflow) now sits on 1 line inside its cell at 390, 768 and
  1440 px, because the Resource column is wider. Longer types wrap inside the cell (see the overflow-wrap probe above).
- **When column:** 0 cells spill and every timestamp stays on 1 line, at 390, 768 and 1440 px. It never runs into
  Source.
- **Narrow viewports:** at 390 and 768 px the table scrolls inside its own box (832/340 and 832/718; the box has
  `role="region"`). The page has no horizontal overflow (document scrollWidth equals the viewport). At 1100 and above
  the table fits.
- **Keyboard (dark, 390):**
  - A real Tab from the When header reaches the 110-character id span.
  - Focused, it shows in full (242/242, `white-space: normal`, wrapped to 39 px tall inside its own cell).
  - It gets the `--app-focus-ring` outline, matches `:focus-visible`, and the scroll box brings it into view.
  - Screen readers get the full text from the DOM (110 characters) and from `title` (110 characters).
- **Sticky header:** with the box scrolled 300 px (dark, 390), the header top stays at the box top (213 vs 212).
- **Console:** 0 errors and 0 warnings during the tested flows.
- **Screenshots:**
  - /home/matt/Development/helio/.concertino/runs/HEL-2075/evidence/.concertino/scratch/HEL-2075/eval2-light-1440.png
    shows full UUIDs, the long types and the When column.
  - /home/matt/Development/helio/.concertino/runs/HEL-2075/evidence/.concertino/scratch/HEL-2075/eval2-dark-390-focused.png
    shows the focused long id, fully revealed with its focus ring.

### Overall: PASS

### Non-blocking Suggestions

- The `overflow-wrap: anywhere` cell rule is shown failable only by my DOM probe. No spec asserts it, because the
  seeded 30-character type now fits. That is acceptable for a preventive rule, but a seed type longer than about 40
  characters would let the guard pin it.
- An Actor-column token id (UUID) is still truncated at every width (17% column). This is accepted by design D3's
  "same treatment", and the full value is reachable.

### Evaluator housekeeping

- The throwaway user a33a8a08-a675-4f80-94dc-30326e3da1c5 was deleted by exact id and email via buildUserDeleteSql on
  helio_hel2075. Its 13 inserted audit rows remain as orphans, per C1.
- Servers were stopped with stop-servers.sh, and the worktree is clean at HEAD.
- No pipes were used on test runs this cycle.
