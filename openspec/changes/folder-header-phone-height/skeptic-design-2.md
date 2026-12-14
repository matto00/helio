## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 8fb38903e471c6254552b6f8c45303e92c06ca93 (change dir untracked; artifacts read from the working tree).

### What I verified (with evidence)

- Spawn guard: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio/.concertino/scratch/driver branch=task/folder-header-phone-height/HEL-2127`.
- I read ticket.md, proposal.md, design.md, tasks.md, specs/resource-folders/spec.md and skeptic-design-1.md in full.
- **Round-1 CR1 (scope the gated padding to the header pin) is addressed in all three places:**
  - design.md Decision 2 names the selector `.folder-table__header-row .folder-table__pin` (or `:not(.folder-table__pin--extra)`), forbids a bare `.folder-table__pin`, and states that extra-row insets are unchanged under the gate.
  - tasks.md 1.3 repeats the selector. Task 2.2a adds a CSS unit assertion that the rule does not match `--extra`, plus a 390 px e2e inset check on one extra row. Task 2.2 adds the "selector unscoped" mutation.
  - The spec's ADDED requirement now says the extra rows' vertical inset SHALL be unchanged under the touch gate.
  - Checked against the markup (`FolderedTableBodies.tsx`): the header pins are at lines 112 and 147, inside `tr.folder-table__header-row`. All three extra pins (lines 66, 86 and 129) sit inside `tr.folder-table__extra-row`. So the named descendant selector matches header pins only. Its specificity is (0,2,0), which beats the base `.folder-table__pin` (0,1,0), wherever the rule is placed.
- **Round-1 non-blocking notes:**
  - The Density citation was reworded in Decision 2: the "phone idiom" clause is now named as load-bearing and Density as supporting context.
  - The `findRuleBody` vacuity check is now a task (2.2a).
  - The `::after` expander overlap is recorded in after-measurements (Decision 2).
  - The Unfiled selector is now `tbody[aria-label='Unfiled'] tr.folder-table__header-row` (Decision 4).
  - All four are taken up.
- **`findRuleBody` behaviour** (`frontend/src/shared/ui/tapTargetTestUtils.ts:26-35`): the regex `\.folder-table__pin\s*(?:,[^{]*)?\{` is unanchored and returns the FIRST match. A later `.folder-table__header-row .folder-table__pin {` rule also contains the substring `.folder-table__pin {`. If it is placed after the base rule (for example in the existing touch block at the end of the file), the existing tests still get the base rule. If it is placed before the base rule, they read the wrong body. The design makes "confirm findRuleBody still returns the base rule" an explicit step, so this risk is covered.
- **Arithmetic and tokens:**
  - `--density-row-pad-y` is `--space-2` at the root (theme.root.css:109) and `--space-1` in Compact (theme.appearance.css:38).
  - The gated `min-height: 44px` on the toggle and static title is at `DashboardList.folders.css:130-134`.
  - `--control-sm` is 28px (theme.root.css:59).
  - The design's expected values follow: 60.5 -> 44 and 52.5 -> 44.
- **Scope and AC coverage:**
  - AC1 (decide with DESIGN.md, before/after at 390/1280 x themes x densities): covered by Decisions 1-2 and tasks 1.1, 1.2 and 1.5.
  - AC2 (Unfiled = folder): covered by Decision 3 and task 1.4.
  - AC3 (guard updated and failable): covered by Decision 4 and tasks 2.1-2.2a, with a red run committed first and four single mutations.
  - Non-goals exclude the hel2078:162 candidate flake, the side list and the phone sheet. No scope drift. CSS only, with no API, schema or token change, so no contract delta is needed.
- **Placeholders and hand-waving:** the Unfiled fix depends on a measurement ("if the measured cause differs ..."). That is a deliberate probe-first gate under systematic-debugging, with a constraint attached: an existing token, never a magic offset. It is not a deferred decision that blocks implementation.

### Verdict: CONFIRM

### Non-blocking notes

- **Specificity hazard in Decision 3 (the guard catches it, but say it up front).**
  - Decision 3 says the Unfiled rule is "a selector under `.folder-table__pin`" with `min-height: var(--control-sm)`. If that rule is written ungated (for example `.folder-table__pin .dashboard-list__folder-static-title { min-height: var(--control-sm); }`), its specificity is (0,2,0). That beats the gated `.dashboard-list__folder-static-title { min-height: 44px }` (0,1,0) in `DashboardList.folders.css:131-133`.
  - Under the gate the Unfiled header would then drop to 28 px (pin padding 0) while the folder header is 44 px. This contradicts the design's "Under the gate both are 44 px rows (Decision 2), so they match".
  - The planned 390 px "Unfiled = folder within 1 px" assertion would fail red on this, so it cannot ship silently.
  - Simplest fix: put the Unfiled `min-height` rule outside the touch gate (e.g. under `@media not ((max-width: 768px) or (pointer: coarse))`), or restate the 44 px inside the gate at equal specificity.
- The Planner Notes still say the decision "rests on ... 'Density (HEL-1572)'". Decision 2 now says the Density clause is supporting context, not the basis. Align the two when measurements.md is written.
- For the 2.2a unit assertion, extract the touch block with `findMediaBlock(css, "max-width: 768px), (pointer: coarse")`, or match the full header-row selector. A bare `findRuleBody(css, ".folder-table__pin")` cannot distinguish the rules, for the first-match reason above.
