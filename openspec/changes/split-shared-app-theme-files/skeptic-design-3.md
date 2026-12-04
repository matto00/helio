## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD 8774fe15e6ee7a8db06ec5dc82d0b065618d437e. The worktree is clean apart from the untracked change dir. The spawn-cwd guard returned READY.

Artifacts read: ticket.md, driver-brief.md, proposal.md, design.md (all 443 lines), tasks.md, workflow-state.md, skeptic-design-1.md and skeptic-design-2.md. I checked every claim below against the live tree with `git grep`, `grep` and `sed`.

### What I verified (with evidence)

- **Round-2 CR1 (stale non-jest repoint instruction): fixed.**
  - `proposal.md:15-19` now states R1/R2/R3 and says "No resolver is added to any file that does not read a stylesheet by path".
  - `tasks.md` C4 (:61-65) states R1/R2/R3 and the "NO resolver or code change" clause.
  - `tasks.md` 1.4 (:81-83) names the one R2 walk, `scripts/check-tokens.mjs`.
  - All three now agree with design D3's "Forbidden" clause (:210-211).
  - workflow-state.md's C8 wording now reads "post-stylesheet commit plus r1-substitutions.txt", which matches design D3/D7 and tasks C8. Round 2's note on this is resolved.
- **Round-2 CR2 (R1 sites cite read sites): fixed and re-measured.** `git grep -n readFileSync` under theme/app/shared gives:
  - `App.css.test.ts:5`
  - `shell.css.test.ts:4`, the `read` wrapper
  - `accentTextSourceSyncGuard` :102, :307, :313 and :325
  - `themeParityGuard:205`
  - `theme.css.test.ts:16`
  - `appearance.paletteSync:8`
  - `appearanceTokens:8`
  - `panelReadableTones:6`
  - `tokenContrastGuard:161`
  - `focusRingTokenGuard` :64, :72 and :840
  - `DataGrid.test.tsx` :136, 381, 1004, 1202, 1330, 1535, 1563 and 1603

  The out-of-area readers are also confirmed: `DashboardTabBar.css.test.ts:14`, `HomePage.css.test.ts:83`, `PanelContent.metricSecondaryText.css.test.ts:10` and `panelGridConfig.test.ts:61`. Every entry in design.md:177-189 matches, and the C8 count of 12 (8 + 3 + 1) is correct.
- **No unlisted code reader.** I ran a fresh `git grep -nE '(theme|App|DataGrid)\.css'` over frontend, scripts, e2e, .github, package.json and .husky, with comments and side-effect imports filtered out. Every other hit is a comment, a describe/it title, the `hel1735-feature-hover.ts:78` label, or `check-tokens.selftest.mjs`'s in-memory fixture name.
  - No `?raw`/`?inline` imports exist.
  - `vite.config.ts` does not read theme.css.
  - `frontend/app.html:28/44` mention theme.css only in comments. D5's grep scope (`frontend/`) covers them.
  - The remaining `readFileSync(abs|f|file)` sites are walks: elevationTokenGuard :358/:400, focusRingTokenGuard :276/:301/:505, motionTokenGuard, reducedMotionScopeGuard, accentTextClosureGuard and sharedHoverGating. These are R2, picked up automatically.
  - `tokenAuditSweep`'s `SWEPT_FILES` (:59-71) contains none of the three stylesheets.
- **Path-keyed pins.**
  - The `shared/ui/DataGrid.css` exceptions at `elevationTokenGuard` :191/:198/:205 and the `app/App.css` `OUTLINE_EXCEPTIONS` entry at `focusRingTokenGuard:242` fall under D3's "Allowlist / exception pins" rule.
  - The `accentTextSourceSyncGuard` `theme.css` exclusion is named, with a plant/ignore/collect red proof.
- **StrictMode / HEL-787 interlock: sound.** The hook map is unchanged from round 2:
  - `useOverlay` :110, drag state/refs :111-113, refs :123-125, `attemptFired` :142
  - effects :152, :182, :200, :217, :243 and :256
  - the early `return null` at :272, with the pointer handlers after it

  The design states this exactly (design.md:149-152). K2 is contiguous-only, so it cannot reorder effects. The D6(e4) RTL StrictMode probe is feasible (`@testing-library/react` ^16.3.2 supports `configure({ reactStrictMode: true })`). The committed guard follows an existing pattern (`features/dashboards/ui/DashboardList.strictMode.test.tsx` exists), and its red mutation (reorder effects, or split a shared ref) targets the HEL-773 failure mode. The K3 render-time side-effect ban carries 3c's evaluation-3 regression forward.
- **Fit check.** `MobileNavSheet.tsx` is 465 lines and its component starts at :98, so K1 moves alone bring it under 400. `DataGrid.tsx`'s ~880-line component needs heavy K2 work. D2 and the Risks section give the executor a stop-and-escalate path, never a trim.
- **Mutual consistency.** Ticket ACs map to design D1-D7 and tasks 1-6:
  - line limits: D1, task 6.5
  - structure only: C2
  - title multiset: D6a
  - export surface: D6c
  - gates: D6d
  - visual: D6g
  - e2e: D6h
  - StrictMode: D6e4
  - byte-identical CSS: D6f
  - HEL-787: D2 ruling, D6e4iii, D6h
  - four citations: D5, task 5.1
  - before/after counts: D7, task 6.5

  I found no contradiction among proposal, design, tasks, workflow-state and driver-brief.

### Verdict: CONFIRM

Both round-2 Change Requests are addressed. The round-1 fixes still hold. The reader inventory matches ground truth exactly. The method can prove no behaviour or visual change: facades, K1-K3 with the StrictMode bans, the D6(e3)/(e4) DOM identity with and without StrictMode, the interlock map plus the committed StrictMode guard, built-CSS byte identity, R1 red proofs, and D4/D4a parity with the C8 collision rule.

### Non-blocking notes

1. **reducedMotionScopeGuard pairs rules within one file.** `missingOffTwins(source)` (:96-103) requires every `:root:not([data-motion])` selector in a `@media (prefers-reduced-motion: reduce)` block to have its `:root[data-motion="off"]` twin in the SAME file. D3's cut rule ("never separate rules a guard groups together") names only focusRingTokenGuard's grouping. Cutting a theme.css or App.css part between a reduced-motion block and its Off twin would turn the guard red rather than blind it, so this is not silent. Treat each reduced-motion block plus its Off twins as one uncuttable group for that guard, to avoid a wasted round.
2. **app.html comments.** `frontend/app.html:28` and `:44` mention theme.css in comments only (R3). They are not in design D3's R3 list, but D5's search finds them.
3. **Hard-coded line references.** Design D2's MobileNavSheet line numbers (:272, :274-300, ~:111-113) and D3's R1 line list are base-only. After the source commit (D7 order: source modules before stylesheets), only the stylesheet-reader test files keep those line numbers. The executor should match R1 sites by text, not line, once anything above them has moved. That matters most in `DataGrid.test.tsx`, which is unchanged until the stylesheet commit, so its lines still hold there.

Reviewed head_sha: 8774fe15e6ee7a8db06ec5dc82d0b065618d437e
