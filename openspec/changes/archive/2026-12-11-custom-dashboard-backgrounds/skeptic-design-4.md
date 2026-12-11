## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Scope: slice A only (owner ruling 2026-12-11). The image kind and helio-mcp/proposals are follow-ups, not defects.
Tree: worktree HEAD ae06224dcf3e790674f5d5d90fc20c00d4db4c9e. The planning artifacts are uncommitted files in the change folder.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=feature/custom-dashboard-backgrounds/HEL-2029`.
- **Round-3 CRs are addressed in the text:**
  - CR1: every text floor is now `CONTRACT_RATIO` 4.5:1, and 3:1 applies only to the comparison-series line (D4 table, spec, task 5.2, standing constraint C1).
  - CR2: the scrimmed-flat pinned fill now sits on the card's own `--panel-surface` chain (D5).
  - CR3: task 4.4 now says "`.panel-grid-card` ONLY".
  - Round-3's non-blocking notes are folded in: the D3 grid-only attribute, the texture darkest-pixel model, and the raw `JsValue` canvas.
- **Backend sites (grep of `backend/src/main`):**
  - `DashboardAppearance(` is built at `DashboardServiceValidation:136` and `DashboardSnapshotRepository:155`.
  - The appearance payload is rebuilt from the prior state at `PatchSetApplyRollback:357` and `PatchSetUndoInverse:98`.
  - Equality checks: `PatchSetUndoConflictCheck:150,179`.
  - Duplicate copies the domain value (`DashboardSnapshotRepository:48`), so the canvas rides along.
  - `DashboardContentsOps` (replace contents) never writes appearance.
  - `PatchSetTargetFingerprint` hashes the response JSON allowlist (`:41`). D1's "omit when absent" (spray omits `None`) therefore really does keep pre-deploy fingerprints stable.
  - All formats are `jsonFormat2/5`, as D1 says.
- **Schemas:**
  - `dashboard-appearance.schema.json` has `additionalProperties: false`.
  - `dashboard.schema.json` and `update-dashboard-request.schema.json` both `$ref` it, so one schema edit covers both.
  - The `public-panel-list-response` description says "no ... appearance", which D6 updates.
- **Frontend:**
  - `[style*="--dashboard-background-override"]` appears only at `App.canvas.css:86,91`.
  - `var(--panel-surface` is consumed only at `DataGrid.frame.css:213` and `TableRenderer.css` 145/157/172/184/199/211 (plus the edit, drag and resize card rules).
  - The header (`DataGrid.frame.css:165-176`) and filter row (`DataGrid.chrome.css:80-82`) paint `--app-surface-soft`.
  - `updateDashboardAppearance` is dispatched only by `DashboardAppearanceEditor.tsx`, which is 354 lines.
- **Share view:**
  - The list rows (`public-dashboard-viewer__panel-row`) carry no `.panel-grid-card`, so the card-scoped scrim and pinned rules cannot reach them.
  - `.panel-grid-card` appears on `PublicPanelGrid.tsx:123` and on `PublicStoryGridCard` (`PublicStoryCard.tsx:186`; not named in D4, but the single selector reaches it).
  - `body` paints `--app-bg` and `html` paints nothing (`theme.base.css:20-22`). The body background therefore propagates to the canvas, and a `position: fixed; z-index: -1` pseudo-element paints above it. D6's host works.
- **Helpers:**
  - `getContrastRatio` (`theme/appearanceColor.ts:54`) and `PANEL_TONE_TOKEN_MIRROR` are exported.
  - `CONTRACT_RATIO` (`panelReadableTones.ts:20`) and `themeAppearancePalette` (`appearance.ts:84`) are module-private. D4 says the constant is "exported and reused", which is a trivial change.
- **Contrast model.** I computed this from `theme.colors.css` with the WCAG formula, using the D4 model: a stop tinted 0.55 over the app base, then 82% `--app-bg` over it. Secondary text is `--app-text` at the `--panel-secondary-text-mix` alpha (62% light, 60% dark) over the backdrop. Tones are checked against the backdrop AND their wash. Scripts are in `.concertino/scratch/HEL-2029/skeptic4/{c,a,t,g}.mjs`; output follows.

  | Light theme | text | muted | secondary | worst tone |
  | --- | --- | --- | --- | --- |
  | default canvas (bare `--app-bg`) | 14.96 | 5.73 | **4.54** | 4.86 |
  | black stop under 82% scrim | 11.99 | 4.59 | **4.16** | **3.94** |
  | blue stop under 82% scrim | 12.21 | 4.67 | **4.19** | **4.00** |
  | red stop under 82% scrim | 12.66 | 4.85 | **4.25** | **4.15** |

  - Scrim alpha needed, light theme, black stop:
    - tones reach 4.5 at about **94%**;
    - secondary text reaches 4.5 at about **98.5%**. At 100% it is 4.535, which is today's whole headroom.
  - Dark theme is fine at 82%. The worst case is error tone 4.49 on a white stop, which a slight raise fixes.
  - Soft light presets, bare (0.55 tint over `--app-bg`), worst over all D4 colours:
    - fail: `#dbeafe` 4.46, `#e0e7ff` 4.45, `#fde68a` 4.43, `#e7e5e4` 4.43, `#fce7f3` 4.49;
    - pass: only near-white stops, e.g. `#ffffff` 4.64 and `#fdf6e3` 4.57.
  - Uniform darkening of the light `--app-bg` by black:
    - 1% drops secondary text to 4.499 (fails);
    - 4% drops the warning tone to 4.487 (fails).
  - Grain is fractal noise at opacity 0.1 in light theme (`App.canvas.css:53`). Its darkest composited pixel darkens the base by well over 1%.

### Verdict: REFUTE

One design-level defect remains. The plan's central readability mechanism was sized before round 3 raised the floors, and under the floors the plan now binds (C1) its numbers and two of its claims no longer hold in light theme. This should be settled in design.md now, not discovered by the executor in task 4.2 and fixed unilaterally.

### Change Requests

1. **Under C1, the light theme has about 0.8% luminance of headroom, and D4's 82% scrim, "soft preset", "textures are never strong" and D8 "translucent" carve-out all fail against it (design.md D4, D5, D8; spec "Strong-background scrim"; tasks 4.2, 7.1).**
   - On today's default canvas, light-theme secondary text measures 4.54 and the worst tone 4.86 against the 4.5 floor (table above). Consequences:
     - (a) **82% is not the scrim.** On a dark stop, light theme needs about 94% for tones and about 98.5% for secondary text. D4's "raise the alpha" escape hatch then turns the scrim into an effectively opaque `--app-bg` card in light theme. If one alpha is used for both themes, dark theme gets the same opaque card. The D8 carve-out ("the scrim is translucent") and the D5 composites then describe a surface that does not exist.
     - (b) **Almost every light-theme gradient is "strong" under rule 2.** Typical soft pastel presets fail bare (4.43-4.49). Only near-white stops pass. So "Soft preset has no scrim" and task 7.1's "a strong and a soft preset, both themes" are only reachable if every light preset is near-white, and the design does not say that.
     - (c) **Grain fails the planned texture proof in light theme.** "Textures are never strong" plus the darkest-composited-pixel test cannot both hold for grain at its existing 0.1 opacity. A 1% darkening already fails secondary text, and the only remedy D4 names is lowering *paper's* opacity. Grain reuses HEL-2030's shared `--canvas-grain`, so lowering it would also change the user canvas.
   - Required: design.md must choose and record how light-theme readability is met. Any of these is acceptable if stated with numbers:
     - **Option 1:** keep the scrim translucent, and on a dashboard-canvas card also adapt the text colours against the D4 backdrop with the repo's existing mechanism. `resolvePanelReadableTones` / `pickReadableColor` already set `--panel-tone-*` and `--panel-secondary-text-mix` for a custom panel surface; the hook would feed it the backdrop's worst sample. This is the mechanism the repo already uses to meet `CONTRACT_RATIO` on a custom surface.
     - **Option 2:** per-theme scrim alpha with the light value stated, and D8's wording changed to match an effectively opaque light-theme card.
     - **Option 3:** an explicit, justified scope for which colours the floors bind. For example, secondary text is metric-panel only (`PanelContent.layout.css:39,48`), outside the AC's markdown/table/chart set. If it is dropped from the D4 table, say why. Tones still need about 94%.
   - In every option, also:
     - fix the texture claim: state how grain meets the floors, or how textures are evaluated (e.g. at the tile's mean rather than its darkest pixel), with the reason, and without silently changing HEL-2030's user grain;
     - make sure at least one light-theme gradient preset is genuinely unscrimmed under the chosen rule, so the spec's soft-preset scenario and task 7.1 are reachable. Alternatively, state that light theme has none and adjust 7.1.
   - Floors stay at 4.5 (C1). This CR does not ask to lower them.

### Non-blocking notes

- **D4 host list:** add `PublicStoryGridCard` (`PublicStoryCard.tsx:186`, `panel-grid-card story-card`) to the hosts the single `.panel-grid-card` rule reaches, so the share-grid story card is in the e2e proof.
- **Module-private helpers:** `themeAppearancePalette` (`appearance.ts:84`) is module-private like `CONTRACT_RATIO`. Both need exporting; D4 mentions only the constant.
- **Import validation:** import builds `DashboardAppearance` in the repository (`DashboardSnapshotRepository:155`) after `validateSnapshotPayload`. The canvas decode should run in `validateSnapshotPayload` (service layer, before any write), and the repository should consume the decoded domain value rather than re-parsing the raw `JsValue`.
