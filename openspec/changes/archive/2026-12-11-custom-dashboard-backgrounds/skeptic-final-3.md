## Skeptic Report — final gate (round 3, skeptic-final-3.md)

- **Reviewed:** HEAD `aa7ff217feafb52fc6f5a082f5a6874d01fd0bd0`.
- **Base:** `e7acd522a12a0f1c58f791158a48349b845ef7ae`, resolved live with `resolve-review-base.sh`.
- **Scope of this round:** `git diff 0383614aa..HEAD` touches 5 files and nothing else:
  - `DashboardAppearanceEditor.css` (+6)
  - the new `e2e/hel2029-backgrounds-editor-indicator.spec.ts`
  - `files-modified.md`, `mutations.md` and `skeptic-final-2.md`
- **No backend file changed** since 0383614aa, so no sbt shard was re-run. skeptic-final-2 reviewed 0383614aa in full.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` returned `READY ambient=/home/matt/Development/helio branch=feature/custom-dashboard-backgrounds/HEL-2029`.

- **The rung matches the HEL-866 table.**
  - DESIGN.md §3 (line ~170) and Appendix A.2 both say: on an `--app-surface-strong` backdrop (modal, popover or menu
    interior), the state rung is `--app-surface-soft`, with no theme split. A.2 records the measured ratios as
    1.167 dark and 1.179 light.
  - The fix, at `DashboardAppearanceEditor.css:161-165`, is
    `.dashboard-appearance-editor__kinds .ui-segmented__indicator { background: var(--app-surface-soft); }`.
  - Its specificity is (0,2,0). The shared `.ui-segmented__indicator` at `SegmentedRadioGroup.css:15-18` is (0,1,0) and
    unchanged.
  - The class `dashboard-appearance-editor__kinds` is used once, in `DashboardBackgroundKindPicker.tsx:27`, so no other
    use of the control is affected.
  - Live in the running app, the backdrop resolved to `popover__panel dashboard-appearance-editor__panel`:

    | Theme | Indicator | Popover | Ratio | HEL-866 table |
    | --- | --- | --- | --- | --- |
    | Light | rgb(239,236,230) | rgb(255,255,255) | 1.179:1 | 1.179 |
    | Dark | rgb(22,21,20) | rgb(38,35,32) | 1.167:1 | 1.167 |

  - Both ratios match the table exactly.
  - The indicator's rect equals the selected radio's rect (x 1046, width 76 with Gradient selected), so the pill sits
    under the right segment.

- **The guard can fail, and cannot pass vacuously.**
  - **Mutation.** In the live app I re-applied the shared rung (`--app-surface-raised`) to the scoped selector, using
    the same computed-colour and contrast arithmetic as the spec. Light measured 1.000:1. Dark measured 1.040:1
    (rgb(35,32,25) on rgb(38,35,32)). Both are below 1.1, so the spec would go RED.
  - These values match the executor's M10 red, and skeptic-final-2's measurements.
  - **No vacuous pass.**
    - If the indicator is missing, `getComputedStyle(null)` throws.
    - If no opaque ancestor exists, `parseCssColor("none")` throws.
    - Either way the test fails rather than passes.
  - I did not edit any source file. The mutation was a runtime style injection.

- **The floor matches the repo's stated floor.**
  - The repo defines `CONTRAST_THRESHOLD = 1.1` once, in `e2e/support/stateContrast.mjs:19`. The state-surface guard
    uses it.
  - Its derivation comment names the same pairs this spec measures: raised on strong is 1.000 / 1.040, and soft on
    strong is 1.179 / 1.167.
  - The new spec's `MIN_INDICATOR_RATIO = 1.1` is numerically the same floor and rests on the same derivation.
  - It is a local literal, not an import. That matches existing precedent: `hel1822-auto-run-trigger-badge.spec.ts:23`
    has `STATE_SURFACE_FLOOR = 1.1`, and `hel1582-...-state-contrast.spec.ts:326` uses a literal `1.1`.
  - Constraint C1's single-definition rule covers text floors (`CONTRACT_RATIO`), not this one. See the note below.

- **The selected segment is plainly visible in both themes** (1280 px, pointer away, slide settled). Screenshots:
  - `/home/matt/Development/helio/.concertino/runs/HEL-2029/evidence/.concertino/scratch/HEL-2029/skf3-kinds-light.png`
    (light, Default selected): a soft warm pill under "Default".
  - `/home/matt/Development/helio/.concertino/runs/HEL-2029/evidence/.concertino/scratch/HEL-2029/skf3-kinds-gradient-light.png`
    (light, Gradient selected): the pill is clearly distinct from the white popover, and the label is in full-text
    colour.
  - `/home/matt/Development/helio/.concertino/runs/HEL-2029/evidence/.concertino/scratch/HEL-2029/skf3-kinds-texture-dark.png`
    (dark, Texture selected): a recessed dark well under "Texture" with bright text. In round 2 it was darker than the
    popover and unreadable.
  - The result is the same treatment the HEL-866 table gives every popover and menu selected state, so the picker is
    consistent with its sibling screens.
  - No console errors after login.

- **All hel2029 e2e, in full, 2 workers:** `npx playwright test e2e/hel2029- --workers=2` reported **84 passed
  (5.7m)**. That is the earlier 82 plus the 2 new indicator tests.
  - The servers were started only through `start-servers.sh` with the lane database, and `assert-phase servers` passed.
  - I re-ran the indicator spec alone (2 passed) to read its log lines. It measured the ratios in the table above.

- **Hook gates:** I ran every `npm run` line in `.husky/pre-commit` (31 checks). All 31 passed, including lint,
  typecheck, format:check, check:tokens, check:e2e-evidence-paths and check:e2e-user-cleanup.
  - `npm test` (jest, 3 workers) exited 0:
    - root: 128/128 suites, 1309 tests
    - frontend: 1171/1171 suites, 11949 tests
  - Outputs are in `/home/matt/Development/helio/.concertino/scratch/HEL-2029/skf3-hook-*.txt` and `skf3-npm-test.txt`.

- **Rounds 1 and 2 still hold.** This round changes no file that those findings rest on, and the full hel2029 e2e set
  is green. The ticket's acceptance criteria were traced in skeptic-final-2 at 0383614aa. Since then the only behaviour
  change is the scoped indicator colour, so that trace still applies.

- **Cleanup:**
  - I deleted my throwaway MCP-browser user by exact id with `buildUserDeleteSql` (count afterwards: 0).
  - I stopped the servers with `stop-servers.sh` (`STOPPED ports=7461,10368`), and both ports are free.
  - I left the MCP browser on about:blank.

### Verdict: CONFIRM

The one round-2 defect is fixed with the rung the HEL-866 table prescribes, and the fix is scoped to this use. A
failable rendered guard now covers it, red at 1.00 / 1.04 and green at 1.18 / 1.17. Nothing regressed: 84/84 hel2029
e2e and every hook gate passed.

### Non-blocking notes

- **Import the floor instead of copying it.** `hel2029-backgrounds-editor-indicator.spec.ts` could import
  `CONTRAST_THRESHOLD` from `e2e/support/stateContrast.mjs` instead of its own literal 1.1. Then a future change to the
  repo floor would reach this guard too. The value is the same today, and the repo already has literal precedent
  (hel1822, hel1582), so this does not block.
- **skeptic-final-2's notes are all still non-blocking.** This round touched none of the files involved:
  - the faint dark grain swatch
  - the share view's heading sizes, which come from `PublicPanelGrid`, outside this diff
  - the phone appearance editor being unreachable, which is pre-existing per design.md D7
- **The hel2029 specs have no weights in `e2e/shard-weights.tsv`.** This was true in earlier rounds too, and the shard
  selftest passes.
- **No gate defect.** No report I drilled into discloses unsound evidence mtimes, and no conclusion here depends on
  mtime ordering.
