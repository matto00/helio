## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 8774fe15e6ee7a8db06ec5dc82d0b065618d437e (worktree clean apart from the untracked change dir).
Artifacts read: ticket.md, driver-brief.md, proposal.md, design.md, tasks.md, workflow-state.md; 3b/3c archive
design.md and the 3c evaluation-3.md StrictMode findings.

### What I verified (with evidence)

- **Scope and line counts: confirmed.** `git ls-files frontend/src/{shared,app,theme} | xargs wc -l` gives exactly the
  20 files over 400 lines, 14,113 lines total, with per-file counts matching design.md Context. No `test/` folder
  exists under shared/app/theme today.
- **Test-file shape claims: confirmed** for the five I spot-checked (first top-level `describe` line, describe count,
  top-level `jest.mock` count): elevationTokenGuard 383/1/0, tokenContrastGuard 231/3/0, App.test 272/1/11,
  MobileNavSheet.test 142/1/0, DataGrid.test 34/25/0.
- **Mocks: confirmed, with one addition.**
  - `jest.mock("../../../theme/appearance", ...)` with a requireActual spread overriding `getDashboardBgContrastRatio`
    appears in exactly `DashboardAppearanceEditor.test.tsx:12` and `DashboardAppearanceEditor.placement.test.tsx:9`.
    D2's "no sibling imports the facade" rule preserves base interception semantics.
  - Not named in the design: `app/connectMcpReturnTo.test.tsx:26` `jest.mock("./App", () => ({ AppShell: ... }))`. D2's
    App ruling (AppShell stays defined in, and exported from, App.tsx) keeps it valid. D5's grep would find it.
- **Session guard: confirmed.** `sessionResetGuard.test.ts:44` skips directories named `test`, `__tests__` and
  `node_modules`, so new `shared/test/` helpers are tolerated there. It imports `MODULE_STATE_NOT_USER_DATA` from the
  facade path, so the D2 data-class spread facade works.
- **The four stale citations: confirmed stale, and the intended targets are locatable.**
  - `DESIGN.md:1988` and `:1990` cite `DashboardList.tsx:210` and `:321`. The `aria-label="Add dashboard"` control is
    now at `DashboardListSections.tsx:45`.
  - The e2e spec at `:141` cites `DashboardList.controls.css:244` (now a `.dashboard-list__button` flex rule). The
    `:focus-within` rules live at `controls.css:278`.
  - `contrast-audit.md:212` cites `DashboardList.rows.css:78` (a `font-size` line inside a rule whose colour is
    `--app-error`).
  - D5's "identify, verify the line, escalate if ambiguous" rule is adequate.
- **StrictMode / MobileNavSheet interlock: sound.**
  - I read `MobileNavSheet.tsx:98-310`. Effect order: attemptFired reset `[open]`, then create-dismiss, focus/return-focus,
    Tab trap, overlay open/close, then the external-close effect on `[overlay.isActive]` that reads `wasActiveRef`.
    The effects are contiguous, so D2's contiguous-only K2 rule, the interlock map and the committed StrictMode guard
    (red on a mutation that duplicates `wasActiveRef` into a second hook instance) can prove ordering.
  - The drag handlers sit after `if (!open) return null`, so a K2 covering them would be a conditional hook. D2's
    "unconditionally" wording and `rules-of-hooks` forbid that. See note 1.
  - The only render-relevant ref writes in the four components are inside effects or handlers: `DataGrid.tsx:623, 764,
    776, 943`; `App.tsx:426`. There are no render-time counters in the component bodies (`DataGrid.tsx:352` and `:376`
    are inside a module-level pure function).
  - `App.tsx:426`'s HEL-1620 StrictMode dedupe sits in `App`, which D2 keeps in place, and `App.test.tsx` already
    carries its StrictMode test, which D6a's title multiset preserves.
- **Readers of theme.css / App.css / DataGrid.css: the design's inventory is wrong** (Change Requests 1-3). I grepped
  every code-level path literal and `readFileSync`/`readdirSync` in frontend, scripts and e2e.

### Verdict: REFUTE

The method (facades, K1/K2/K3 with the new StrictMode bans, D4/D4a, D6 evidence) is sound and carries 3c's lessons
faithfully. D3, however, rests on a reader inventory that ground truth contradicts, and the design does not resolve the
one structural collision that is new to this wave. It is a stylesheet read from inside a test file that is itself
being split. A literal executor would either add dead code to scripts that never read CSS, or fail D6(b) parity on the
first DataGrid test part. Both are cheap to fix in the artifacts now.

### Change Requests

1. **Fix D3's non-jest reader list (design.md:166-179, Risks bullet 4).** None of the named non-jest "readers" reads
   these stylesheets as text:
   - `scripts/fonts/fallback-metrics.py` fetches fonts over the network and prints blocks to paste. It never opens
     theme.css.
   - `frontend/pwa-assets.config.ts` mentions theme.css only in a comment (`:12`).
   - `e2e/support/stateContrast.mjs`, `settleTransitions.ts`, `touchTargetProbe.ts`, `hel1735-feature-hover.ts`,
     `stateContrast-selftest/composite-cases.mjs`, `focusPresenceProbe/*` and `state-surface-contrast-guard/*`, and
     the specs `focus-presence-guard.spec.ts`, `hel520-…regression.spec.ts` and `hel1756-…spec.ts`, mention the files
     only in comments or in label strings (`hel1735-feature-hover.ts:78`'s `rule:` is a label).
   - `scripts/check-tokens.mjs` walks every `*.css` under its root (`:149-173`), so it reads the parts automatically.
     The import-only entry contributes no `var()` reference.

   As written, D3's (a)/(b) dichotomy says (b) is impossible for an import-only entry. That leaves only (a): build a
   resolve-imports helper in `e2e/support/` and `scripts/`, plus an inline resolver in the Python script, for code that
   reads nothing. Required revision:
   - Replace the list with the measured inventory.
   - Add a third disposition: "comment-only or label-only: no code change; recorded in `name-pins.txt`".
   - Classify `check-tokens.mjs` as a walk: identical base/head output, red once by planting an undefined `var(--x)`
     in a moved theme part.
   - Explicitly forbid adding a resolver to any file that does not read a stylesheet by path.

2. **Enumerate the real jest readers and resolve the split-test collision (D3 vs D4 non-goal / D6b).** The actual
   text readers are jest tests, and the design names none of them:
   - `App.css.test.ts:4`
   - `shell.css.test.ts:6, :98`
   - `DashboardTabBar.css.test.ts:14`
   - `HomePage.css.test.ts:83`
   - `PanelContent.metricSecondaryText.css.test.ts:10`
   - `panelGridConfig.test.ts:61`
   - `theme.css.test.ts:15`
   - `appearance.paletteSync.test.ts:8`
   - `appearanceTokens.css.test.ts:8`
   - `panelReadableTones.css.test.ts:6`
   - `themeParityGuard.css.test.ts:55/205`
   - `accentTextSourceSyncGuard.css.test.ts:22`
   - `tokenContrastGuard.css.test.ts:161`
   - `focusRingTokenGuard.css.test.ts:64, :72, :840`
   - `DataGrid.test.tsx:136, 381, 1004, 1202, 1330, 1535, 1563, 1603` (8 reads of `DataGrid.css` inside describe/test
     bodies)

   Three of these files are among the 11 being split: DataGrid.test, focusRingTokenGuard and tokenContrastGuard. Their
   reads must become `readCssWithImports(...)`, or they read an import-only entry. That edit changes test bodies and
   header helpers, which D4 ("verbatim") and the Non-Goals ("changing any … body or assertion") forbid, and which
   D6(b)'s leaf parity against base 8774fe15e would flag. Required revision, stating:
   - (a) the per-site list above;
   - (b) that `readFileSync(<same path expr>, "utf8"|"utf-8")` → `readCssWithImports(<same path expr>)` (plus its
     import line) is the one permitted body edit, listed in `allowed-diffs.txt` with an exact expected count;
   - (c) how D6(b) treats it: either the parity tool normalises exactly that substitution, or parity compares the
     test parts against the post-stylesheet commit and the stylesheet commit's diff is shown to be exactly those
     substitutions;
   - (d) one red proof per reader: plant the guarded violation, or remove the asserted rule, in a MOVED part.

   Also fix the D7 ordering note so the executor knows which commit D6(b)'s base side is.

3. **Name-keyed exclusions must follow to the parts (accentTextSourceSyncGuard).**
   `accentTextSourceSyncGuard.css.test.ts:72-79` walks every stylesheet EXCEPT `theme.css` by exact path
   (`full !== THEME_CSS_PATH`) when collecting inline accent tints. After the split, every `theme.<topic>.css` part
   enters that walk. theme.css currently has no `background(-color): color-mix(in srgb, var(--app-accent) N%` (grep:
   zero hits), so the guard would stay green while its scope silently changes. That is the "blinded or changed guard"
   case C4 forbids.

   Required revision: name this guard in D3. Generalise the re-pin rule from "allowlist/exception entries" to "any
   inclusion or exclusion keyed on an original path (equality, `endsWith`, or a list)". Require the exclusion to cover
   every theme part, or the entry plus parts via `readCssWithImports`, with a red proof: plant a matching tint in a
   theme part, and show it is ignored with the re-pinned exclusion and collected without it. Also confirm that the
   self-test at `:324-344` (regex-replace on the full theme text) still matches against the concatenated text.

### Non-blocking notes

1. **MobileNavSheet seams.** HEL-787's "drag gesture hook" cannot contain `handlePointerDown/Move/Up`. They are plain
   functions after `if (!open) return null` (around :264-300) and close over `dragY` and the refs, so only the
   `useState`/`useRef` declarations at :111-113 are K2-movable. It would help to say so, so the executor does not burn
   a round discovering it.
2. **Citations inside moved stylesheets.**
   - `theme.css:213/216` cites `App.css:424`. The DESIGN.md / `focusRingTokenGuard.css.test.ts:208` citations of
     `App.css:43`, `Toast.tsx:292`'s `theme.css:279-287`, `DashboardList.controls.css:255`'s `theme.css:340` and
     `focusPresenceProbe/readers.ts:8`'s `theme.css:449` are all already stale at base, so D5 "stale at base, left,
     triage" applies.
   - D3's "stylesheet comments are NOT reworded" and D5's "update line citations" would conflict for a live citation
     inside a moved stylesheet. None exists today; state which rule wins.
   - `SourcePreviewSkeleton.tsx:6`'s `DataGrid.css:34-39` is near-current and should be checked.
3. **Count-based self-checks in walks.** Walks that pick up new parts automatically (elevationTokenGuard "walks every
   CSS file … not an empty or truncated set", focusRingTokenGuard's `:115` ">= 9 literal surfaces") may have count
   thresholds. Those are fine to exceed, but record them in `name-pins.txt`.
4. **e2e cost.** D6(h)'s "theme/appearance behaviour" selection criterion will select a very large share of the
   suite. Expect that, and budget Playwright time under the 2-worker cap.

Reviewed head_sha: 8774fe15e6ee7a8db06ec5dc82d0b065618d437e
