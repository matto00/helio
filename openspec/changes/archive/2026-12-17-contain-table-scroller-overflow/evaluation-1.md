## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: a79279f5385fae7c83b6ff9e336b569e1c891b2b (commits 3bed63406 red, a79279f53 implementation).
Diff base: bc6eafd4b13225a70dfd20440a708b441165914f, from resolve-review-base.sh.

### Phase 1: Spec Review — FAIL

The ticket's acceptance criteria are met for the three list pages:
- Containment is applied to all ten table scrollers that lacked it.
- The guard covers every CSS scroller.
- The ConnectorsPage.css paragraph that stood in for this ticket is gone.

The red commit is genuine. 3bed63406 contains only the guard and the planning artifacts, with no CSS edits. Its committed red output names the ten uncontained scrollers, and its code frame (line 49) matches the test file at that commit.

Issues:

1. **The documented "not a table" finding is wrong. It is a table, and the page body scrolls sideways because of it.**
   - design.md ("Finding, not fixed (not a table)") and measurements-other-scrollers.txt (R rows) say the source detail page's `main.scrollWidth` of 401 against 390 is not caused by a table.
   - My probe found the cause: `table.add-source-modal__fields-table`, the FieldDeclarationTable that DatasetSchemaEditor renders on `/sources/:id`. It has no horizontal scroller around it. `.field-declaration-table` (FieldDeclarationTable.css:7) is a flex column with no overflow rule.
   - The table is 356-365 px wide and sticks out of `main` with no clipping ancestor:
     - wide 14-column static source: `main.scrollWidth` 401 at 375 and 401 at 390;
     - one-column static source: 410 at 375 and 410 at 390.
   - Hiding the schema wrapper and the DataGrid (the executor's probe) leaves 401 and 410 unchanged. The executor never hid this table.
   - Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-1026/evidence/.concertino/scratch/HEL-1026/eval1-probe-sd-out.txt`. Probe source is `eval1-probe-sd.cjs` in the same directory. Each `unclipped` entry lists the elements whose right edge passes `main`'s and that have no overflow-clipping ancestor below `main`.
   - The capability's stated purpose (spec.md Purpose: "the app's page body never scrolls sideways because of a table, at any viewport width") is broken today on every static source's detail page at phone widths.
   - It is the hel2010 surface the brief flagged.
   - The mechanism differs: the table is too wide for its box and has no scroller at all, so this is not the `.sr-only` escape. It is still a table on a surface this PR edits.
   - Under CONTRIBUTING.md "Follow-ups" rule 2 (1-2 rounds belongs in the current PR), it is in reach.

2. A planning-artifact accuracy issue follows from 1: the "Probe-Confirmed Root Cause" section of design.md records a false conclusion.

Other checks:

| Check | Result |
|---|---|
| Task checkboxes match the work | PASS, except that 3.3 asked to "commit red, restore, commit green" and no green hel2078 run is committed. I re-ran it green myself (see Phase 2), so this is a non-blocking evidence gap. |
| Scope creep | None. The connectors change is the comment only, which respects HEL-1025. |
| Regressions to other specs | None found |
| Schemas / API | N/A |
| C1 (discovery output is the authoritative inventory) | Honoured. 53 rules are found: 17 table and 36 non-table (I counted both lists). Every table scroller discovery found was measured with a synthetic row and contained. |

Classification spot-checks, all honest:
- `.output-schema-disclosure__panel` renders chips. SchemaFieldViewer's only `<table>` text is in a doc comment, and the panel is also `position: fixed` inline.
- `.spine-body__editor` and `.mobile-body` host the Cast/Rename config tables.
- `.insight-panel`: InsightMarkdownView's allowlist excludes tables.
- `.panel-content--text`: TextRenderer only.

### Phase 2: Code Review — PASS (with notes)

Gates, run fresh by me in WORKTREE_PATH at a79279f53:

| Gate | Result |
|---|---|
| `npm run lint` | Exit 1. All 24 errors are in gitignored `scripts/concertino/**/*.cjs` (CON-313). No other file errors. `eslint --max-warnings=0` on the three new TS files exits 0. |
| `npm run typecheck` | 0 |
| `npm run format:check` | 0 |
| `npm test` (lane DATABASE_URL, 3 workers) | 0. Root: 134 suites / 1382 tests. Frontend: 1312 suites / 13293 tests, all passed. |
| `npm --prefix frontend run build` | 0 |
| Every other `.husky/pre-commit` step | Each exits 0. That is 32 steps: repo-integrity, e2e-types, helio-mcp-types, schemas, spec-structure, openspec (+selftest), ci-complete-needs, dependabot (+selftest), cloud-run-cpu (+selftest), scala-quality, test-temp-dir-hygiene (+selftest), e2e-evidence-paths (+selftest), e2e-user-cleanup (+selftest, core selftest), e2e-guard-boot-wait (+selftest), prune-orphan-conversations selftest, no-credential-leak (+selftest), eslint-ts-rules (+selftest), api-url-guard (+selftest), tokens (+selftest) and e2e-shard selftest. |
| e2e `hel2078-folder-header-pinned` + `hel2010-source-warning-spacing` (2 workers, lane DB, DEV_PORT 6458) | 26 passed |

The verdict was not checked by `sbt`: the diff touches no backend file.

Skipped hooks (CON-185): both commits used `git commit -n`, and both disclosed it.
- The red commit message says it was skipped on purpose because the guard is red by design.
- The CON-313 eslint failure is confined to rendered files, as claimed.
- With the hook's remaining steps all green on this diff, the skip is justified.

Guard mutations, re-run independently in a detached scratch worktree at a79279f53 (now removed):

| Mutation | Result |
|---|---|
| A: `position: relative` removed from `.ui-data-grid` | Red. Names `shared/ui/DataGrid.frame.css: .ui-data-grid`. |
| B: new `.agent-memory-list__scroll { overflow-x: auto; }` | Red. "Unclassified" names it. |
| C: `.message-turn__table-scroll` renamed | Red twice, as unclassified and as stale. |
| G: `@media (max-width: 600px) { .ui-data-grid { position: static; } }` appended | **Green.** The guard accepts a scroller as contained if any rule for the selector declares a containing position, even when another rule switches it back to static at phone widths. |

G matches design D3's wording ("in the same rule or another rule for the same selector"), so it is not a spec divergence. It is a hole and appears under suggestions. Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-1026/evidence/.concertino/scratch/HEL-1026/eval1-mut-G.txt`.

Code quality:
- Files are small: 118, 89 and 144 lines. Imports are unqualified and there are no inline fully qualified names.
- There is no `any`. Parser self-tests cover comma lists, @media, the two-value shorthand, the logical axes, @import preludes and cross-rule containment.
- Comments are tokens-free. There are no DESIGN.md token issues: the CSS change is one `position` declaration per scroller.
- Absolutely positioned descendants of the newly contained scrollers anchor to their own sticky or relative cells, so none moves:
  - DataGrid pin toggle, resize handle and pinned-cell divider: anchored to their sticky cells;
  - spine handles: anchored to `.spine-body` and `.spine-body__editor-split`.

Evidence fidelity against the brief:

- `red-guard-before-containment.txt` is verbatim runner output. The command banner, code frame and summary are present, and the code frame's line numbers match the red commit's file. This meets the brief.
- `mutations.txt` is labelled as excerpts: banner, code frame and summary are omitted. The brief's verbatim rule (owner triage 2026-12-14) names the red run, and the excerpts are honestly labelled and copied, not retyped. I independently reproduced M1-M4-class reds (A, B, C above), so I accept them.
- M5 is weaker:
  - The executor read only the first 70 lines of stdout.
  - "18 of 20 passed" is inferred, not read.
  - The green run after restore (task 3.3) is not committed.
- My fresh hel2078 run on HEAD (green) closes the green half. The red half rests on the two quoted failure blocks (Received: 368), which are consistent with the measured 390 px leak magnitude.
- These evidence gaps are recorded, not blocking.

### Phase 3: UI Review — FAIL

I used my own headless Chromium against the lane dev server (6458, StrictMode on in `main.tsx`), not the shared MCP browser. That page was on another lane's port 7611, so I did not navigate it. Throwaway users were removed by exact id through `deleteUsersAndFolders`.

| Check | Result |
|---|---|
| Pipelines, sources and connectors lists at 375/390/430/768/1100/1440, light and dark, with ~120-character names and ~200-character base URLs | `main.scrollWidth == clientWidth` and `scrollLeft` 0 everywhere. Scrollers are `position: relative`. Screenshots (dark pipelines 390, light connectors 1440) look normal. Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-1026/evidence/.concertino/scratch/HEL-1026/eval1-ui-out.txt`. |
| **Source detail page at 375/390** | **Fails the capability.** `main` scrolls sideways by 11-35 px because of the field-declaration table (Phase 1, issue 1). |
| Console errors | Only two 404s on `/pipelines/:id` for a freshly created root-only pipeline. The diff is CSS and tests only, so they cannot come from this change; noted, not attributed. A 429 burst in my first probe run was my own request rate (120/min/user), fixed by throttling. |

Not verified by me in a browser (the executor's admitted gaps stand):
- the usage card's sticky header (admin-only);
- the assistant message table and the markdown panel table on real content;
- the spine editor with a Cast or Rename step open. My seeded pipeline had no step, so `.spine-body__editor` was absent.

These are one-declaration changes, and none of these surfaces has an absolutely positioned descendant that relies on an outer containing block (static audit above).

### Overall: FAIL

### Change Requests

1. **Fix the field-declaration table's page-body leak on the source detail page.**
   - Where: `frontend/src/features/sources/ui/FieldDeclarationTable.tsx:123-124` and `FieldDeclarationTable.css:7`.
   - What: give the table its own contained horizontal scroller.
     - Wrap the `<table className="add-source-modal__fields-table">` in a `div` whose rule declares `overflow-x: auto; position: relative`, with an accessible name and `tabIndex={0}` if it can scroll. Match the existing list scrollers' pattern.
     - Or put those declarations on an existing wrapper that holds only the table.
     - Then add the new selector to `TABLE_SCROLLERS`.
   - Measure: re-run on `/sources/<static source id>` at 375/390/430, light and dark, with a one-column and a wide static source. `main.scrollWidth` must equal `clientWidth`; today it is 401 and 410 against 375 and 390.
   - Commit the raw before and after output.
   - Re-run `e2e/hel2010-source-warning-spacing.spec.ts`. This is the source detail surface, so a failure there is a finding.
   - Check that the add-source dialog (StaticSourceForm, where the same component renders inside `.ui-modal__body`) is unchanged.
   - If you conclude the fix is out of scope, the alternative is an ESCALATION, not a silent follow-up. The spec's Purpose line promises this exact behaviour.

2. **Correct design.md's "Finding, not fixed (not a table)" bullet and the "Reading the R rows" text in `evidence/measurements-other-scrollers.txt`.**
   - Name the real cause: the unscrolled `add-source-modal__fields-table` from FieldDeclarationTable.
   - State what was done about it, per CR1.
   - Keep the original R rows, because they are raw output.
   - Add a note that the hide-set used there missed this table.

### Non-blocking Suggestions

- **Close the media-query override hole (mutation G).** In `cssOverflowScrollers.ts` `discoverScrollers`, treat a selector as uncontained if any rule for it in the same file declares `position: static` (or `initial`/`unset`/`revert`). Add a parser self-test for that case. Today the guard would pass a scroller that is uncontained exactly at the phone widths where the leak shows.
- Commit the M5 green run, and a complete red run, of `hel2078-folder-header-pinned.spec.ts` under the M1 mutation, read in full. Task 3.3 asked for both.
- Scope note in the guard header: the guard only sees CSS-declared scrollers. An inline `style={{ overflowX: "auto" }}` scroller, or a table with no scroller (CR1's case), is invisible to it. Today `git grep` finds no inline overflow scroller in `frontend/src` `.tsx`, but it is worth a one-line comment.
