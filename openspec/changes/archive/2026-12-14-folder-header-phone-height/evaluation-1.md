## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD 3fe2e6ab920824f1afec2b0c1de20d7a3014f6fa against the live-resolved base 8fb38903e471c6254552b6f8c45303e92c06ca93
(commits 8073671f6 red run, 3fe2e6ab9 fix).

### Phase 1: Spec Review — FAIL

- AC1 (DESIGN.md-grounded phone height, 44 px target kept, before/after at 390 and 1280, both themes and densities):
  addressed. measurements.md has before/after tables for all 24 cells (light = dark, stated), and the decision cites
  DESIGN.md "The 44px touch floor". PASS.
- AC2 (Unfiled = folder header): addressed, now equal in every cell. The cause was probe-confirmed (above the gate only,
  28 px trigger vs 26 px static title). PASS.
- AC3 (HEL-2107 guard updated and still failable): addressed. See Phase 2 for the mutation re-checks. PASS.
- Tasks: all checked, and they match the diff. No scope creep: the CSS selectors are all under `.folder-table__pin`, and only
  `FolderedTableBodies.tsx` uses that class (C2 honoured: the side list and phone sheet are untouched).
- C1 (no magic offset; an overturned decision is recorded with its basis): honoured. See the 0.5 px judgment below.
- **Issue (spec divergence, blocking):** `specs/resource-folders/spec.md` contradicts itself and the shipped code. The
  Requirement paragraph says "at 390 px viewport width the folder header row SHALL be 44 px tall (within 1 px)". The
  scenario under it says "45 to 45.5 px measured; at most 46 px", and the guard accepts 43.5..46. Sources measures
  45.5 px (my run and the executor's), which is outside 44 ± 1. This text becomes the synced `openspec/specs` contract, so it must
  match what ships.
- Minor, same root: design.md Decision 2 still gives `padding-block: 0` and an expected 44 px. measurements.md records
  the overturn (which is what C1 asks for), but Decision 2 has no pointer to it.

**Judgment on the 0.5 px (orchestrator point 1).** This fixes a root cause the executor confirmed by probing. It does not hide anything:

- I reproduced the cause on the connectors table at 390 px, dark, Comfortable (header row top y = 182.5, a fractional
  offset). With the header-pin padding forced to 0, the actions trigger's elementFromPoint y-extent drops by 0.5 px
  compared with the shipped `0 0.5px` (my scan: 43.75 vs 44.25). Before the change, with density padding, it was 44.75.
  The header row is 44.5 px with padding 0 and 45 px shipped.
- So with padding 0, the 44 px expander does not fit inside its row, and the next row's cell takes the strip. The
  0.5 px is half the 1 px collapsed border.
- DESIGN.md §Spacing allows literal "small optical tweaks ≤ 4px". It is documented in the CSS comment and
  measurements.md, and pinned by the unit test. It is not a magic offset under C1.
- The resulting 45–45.5 px still meets the ticket. The 44 px disclosure is kept (toggle 44, trigger hit extent ≥ 43.75
  on every table), both densities give one height, and it sits inside the 34–52.5 px item-row range.
- What needs fixing is the spec wording above, not the value.

### Phase 2: Code Review — PASS

My own fresh gate runs, in WORKTREE_PATH after `cd frontend && nice -n 19 npm ci`:

| Gate | Result |
| ---- | ------ |
| `npm run lint` | clean (0 warnings) |
| `npm run format:check` | clean |
| `npm run typecheck` | clean |
| `npm run check:tokens` | OK |
| `npm test` (root, 3 workers) | 134/134 suites, 1377 tests; frontend 1214/1214 suites, 12301 tests, all passed |
| `npm --prefix frontend run build` | succeeded |

E2E, full files, 2 workers, lane DB: `hel2107-folder-header-heights` plus every neighbour spec in the design's Risks
list (`hel2035-resource-folders-layout`, `hel2078-desktop-unchanged`, `-folder-header-pinned`, `-move-picker-pinned`,
`-overview-widths`, `-phone-sheet-folders`, `hel2097-move-picker-hit-areas`, `hel2106-empty-folder-width`,
`hel2108-folder-move-error`): **90 passed, 0 failed, 0 flaky**. My M| lines match measurements.md's "after" table cell for cell,
in both themes: 390 px header 45.5/45/45 in both densities, Unfiled equal, toggle 44; 1280 px 45/44.5/44.5 and 37/36.5/36.5,
Unfiled equal; extra-row inset 8/8 and 4/4.

Guard failability (orchestrator point 2):

- The committed red run, on the unchanged CSS, is the "rule removed" and "Unfiled rule removed" mutations: 8 of 8
  width x density x theme tests failed, 390 px at 60.5–61 / 52.5–53 and 1280 px Unfiled at 2 px short.
- I re-ran mutations live in the browser by injecting CSS, without editing code:
  - pin padding back to density: header 60.5, outside the guard's 46 bound;
  - pin padding 0: trigger extent loses 0.5 px. The neighbour guard `hel2078-folder-header-pinned` and the unit test's
    exact `padding-block: 0 0.5px` regex catch this.
- I checked the remaining two mutations by reading the code:
  - Ungated rule: the 1280 header would be about 29 px against the 45/37 baselines, so the desktop assertion fails.
  - Bare `.folder-table__pin` after the `--extra` rule: the extra-row inset e2e (expected value derived live from
    `--density-row-pad-y`, not a constant) and the unit test's single-rule/exact-selector check both fail.
- The guard is not vacuous.

Standards:

- Literals: the gated `min-height: 44px` follows the existing convention in `DashboardList.folders.css:133-142`. The
  0.5 px is within DESIGN.md's ≤ 4 px literal allowance. No new tokens; the existing `--control-sm` is used.
- Specificity: the hazard the design named is handled. The gated restatement sits at equal specificity, after the
  ungated rule.
- File lengths (orchestrator point 5): spec 320, CSS 106, CSS test 127, all under ~400.
- No dead code, no TODOs, no new `any`.

### Phase 3: UI Review — PASS

Servers were started with `start-servers.sh` (lane DB) and are now stopped with `stop-servers.sh`.

- Probe user on /connectors at 390, 768, 1100 and 1440:
  - header = Unfiled at every width: 45/45, 45/45, 44.5/44.5 and 44.5/44.5;
  - no horizontal document overflow;
  - the screenshot at 390 px dark looks correct (folder header, Unfiled header and item rows align).
- Light theme and both densities at 390/1280 are covered by the 12 guard tests above (orchestrator point 3).
- The only console error was a 401 on `/api/auth/me` from the login page, before sign-in, so not part of this change.
- Keyboard/accessible names are unchanged: CSS only, and the toggle and trigger keep their names (pinned spec green).
- The probe user was deleted by exact id via `deleteUsersAndFolders`.

### Overall: FAIL

### Change Requests

1. `openspec/changes/folder-header-phone-height/specs/resource-folders/spec.md`, Requirement paragraph (line 7–9):
   replace "at 390 px viewport width the folder header row SHALL be 44 px tall (within 1 px)" with wording that
   matches the scenario and the guard. For example: "at 390 px viewport width the folder header row SHALL be the 44 px
   disclosure row plus its row border and 0.5 px hit-region compensation (at most 46 px), the same height in the
   Comfortable and Compact densities and both themes". Sources ships at 45.5 px, which violates the current sentence.
   Also add one sentence to design.md Decision 2 saying the planned `padding-block: 0` became `0 0.5px` under C1, with
   a pointer to measurements.md, so the planning artifacts reflect the final behaviour.

### Non-blocking Suggestions

- The 0.5 px compensation depends on the table's sub-pixel offset. Connectors, at a .5 offset, still measures 0.5 px
  less trigger extent than sources/pipelines (44 vs 44.5 by the bisect). It passes the 43.75 floor, but at another
  DPR or offset it may sit at the epsilon. Worth a line in measurements.md; no change needed.
- The guard does not assert "identical in both densities" directly (each density only falls in 43.5..46). A
  `comfortable == compact` assertion at 390 px would pin the spec's "identical" claim. This is optional because it
  would need a cross-test comparison.
- Follow-up candidates: none.
