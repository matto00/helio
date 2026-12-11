## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Scope: slice A only (owner ruling 2026-12-11). The image kind and helio-mcp/proposals are follow-ups, not defects.
Tree: worktree HEAD ae06224dcf3e790674f5d5d90fc20c00d4db4c9e. The planning artifacts are uncommitted files in the change folder.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=feature/custom-dashboard-backgrounds/HEL-2029`.
- **Round-2 CRs, checked against the current text:**
  - CR1 (pinned fill on a scrimmed flat colour): addressed in D5 with `--canvas-pinned-bg`. CR 2 below finds a new problem with where that token is defined.
  - CR2 (sticky header): decision (a) was taken. The sites are named (`DataGrid.frame.css:165-176`, `DataGrid.chrome.css:80-82`), and I confirmed both paint opaque `--app-surface-soft` with `--app-text-muted` header text.
  - CR3 (grid-only colour): derivation and backdrop fixed. Default clears both colours, and a unit case is named.
  - CR4 (wire name): proposal.md now says `dashboardBackground`.
  - CR5 (story entries): D4 is corrected and says "No separate rule is written for `.mobile-panel-stack__item`". However, task 4.4 still says to scrim "`.panel-grid-card` and story `.mobile-panel-stack__item`" (CR 3 below).
- **Scrim targets in the tree:**
  - These are `.panel-grid-card`: `PanelCard.tsx:210`, `StoryPanelCard.tsx:229`, `StoryStackCard.tsx:84`, the mobile items `MobilePanelStack.tsx:337,346`, and `RemovedPanelCard.tsx:82`.
  - Group members (HEL-2028, `GroupRenderer.tsx`) do not render a nested `.panel-grid-card`. The only `.panel-grid-card` producers are the five sites above plus the skeleton.
- **Card surface chain:**
  - The view-mode card paints `var(--panel-surface-override, transparent)`.
  - `--panel-surface` is set ON THE CARD as override → grid → dashboard → `--app-bg` (`PanelGrid.layout.css:69-72`).
  - Edit, drag and resize reset `--panel-surface` to `var(--panel-surface-override, var(--app-surface))` (`:88-114`).
  - The only consumers of `var(--panel-surface…)` are pinned cells: `DataGrid.frame.css:213` and `TableRenderer.css:142-211` (6 sites).
- **Backend sites match D2:**
  - grep of `backend/src/main` finds `PatchSetUndoInverse:98`, `PatchSetApplyRollback:357`, `DashboardServiceValidation:136`, `DashboardSnapshotRepository:110/155`, `DashboardProtocol:160/252/256/260`;
  - `PatchSetUndoConflictCheck:150,179` (equality), and `PatchSetTargetFingerprint:41` (fingerprints `appearance`).
  - Import (`DashboardSnapshotRepository:155`) builds `DashboardAppearance` directly without calling `normalizeAppearance`. D1's "import included" therefore requires the executor to add validation there. The design names this site, so it is covered.
- **The existing contrast contract for text on a custom surface is 4.5:1, not 3:1.**
  - `theme/panelReadableTones.ts:19` sets `CONTRACT_RATIO = 4.5`.
  - `resolvePanelReadableTones` holds tone colours (against the surface AND the tone-wash backdrops), `--app-text-muted` and the `--panel-secondary-text-mix` blend to 4.5:1 (+0.05) on a custom panel background.
  - DESIGN.md:220 states the 4.5:1 normal-text floor.
- **Today's muted text clears 4.5:1 on the default canvas** (computed from `theme.colors.css` with the WCAG formula; script output in this session):
  - dark: muted 7.81 on `--app-bg`, 7.38 on `--app-surface-soft`;
  - light: muted 5.73 and 5.43.
- **The scrim at 82% can meet a 4.5:1 muted floor** (modelled: stop tinted 0.55 over app base, scrim 82% `--app-bg` over it):
  - light theme, black stop: text 11.99, muted 4.59;
  - light theme, white stop: muted 5.79;
  - dark theme: muted ≥ 6.13.
  - So raising the muted floor needs no new mechanism (at most a slightly higher alpha, which D4 already allows).
- **Flat presets on the D4 grid backdrop (0.62 over the grid base):**
  - The 8 dark presets fail in light theme (text 3.44–4.09).
  - The 4 light presets fail in dark theme (text 2.31–2.38).
  - The design's recorded decision covers these. Floor choice does not change this set.

### Verdict: REFUTE

Three gaps remain. The first sets a readability bar below the one the app already enforces, and the spec would codify it. The other two are cheap, concrete fixes.

### Change Requests

1. **The D4 floors for muted, secondary and tone text (3:1) are below the repo's own contract and today's canvas (design.md D4 table, D5 header measurement, spec.md "Strong-background scrim" and "Pinned cells over a gradient").**
   - The texts involved are normal-size: table meta, the sticky header's semibold `--app-text-muted`, chart axis labels, and conditional-format tone text.
   - WCAG AA for normal-size text is 4.5:1. The 3:1 figure applies to large text and to non-text indicators.
   - The repo already guarantees 4.5:1 for exactly these colours on a custom panel surface (`panelReadableTones.ts:19`, `CONTRACT_RATIO`; tones are checked against their wash backdrops too), and DESIGN.md:220 states the 4.5:1 normal-text floor. Today muted text measures 5.43–7.81 on every default-canvas surface.
   - Under the plan, a soft gradient (stop contrast < 1.25) that leaves muted text at 3.0–4.4:1 is "not strong" and goes unscrimmed. That is a readability regression the spec would make normative.
   - Required:
     - Set the floor for `--app-text-muted`, chart `textMuted` (where it is used as text, e.g. axis/meta labels), secondary text, conditional-format tone text and the sticky-header muted text to **4.5:1**, the `CONTRACT_RATIO` already in `panelReadableTones.ts`. Reuse that constant rather than restating it.
     - Evaluate tones against the tone-wash backdrops as well, as `resolvePanelReadableTones` does.
     - Drop the "else 3:1" hedge in the tone row.
     - Update spec.md's "(4.5:1 for body text, 3:1 for muted text)" and its "muted text meets 3:1" header clause, and the D5 header measurement and task 5.2, to match.
     - If 82% fails 4.5:1 for some input, raise the alpha per D4's existing rule.
   - The only acceptable alternative is a 3:1 floor limited to a colour that is genuinely non-text (e.g. the chart `textMuted` comparison-series line). If a 3:1 floor is kept anywhere, name that colour and its role.

2. **`--canvas-pinned-bg` on a scrimmed flat colour is defined at the host, so it ignores the card's actual surface (D5).**
   - D5 defines it on the host (`.app-shell` / `.public-dashboard-canvas` via data attributes) as `color-mix(app-bg 82%, <backdrop>)`. Consumers then write `var(--canvas-pinned-bg, <today's fill>)`, so the token beats `--panel-surface` wherever it is set. That produces a visible band in three reachable cases:
     - (a) a panel with its own colour (`--panel-surface-override`), where the pinned cell should match the panel colour;
     - (b) edit, drag and resize cards, which paint `--app-surface` (`PanelGrid.layout.css:88-114`);
     - (c) the share view's 390 px opaque `--app-surface` list rows, which inherit the token from the `.public-dashboard-canvas` ancestor. D6 asserts "no pinned-cell tokens apply to list rows", but nothing in the plan prevents the inheritance.
   - Required: put the scrimmed-flat composite on the card's own surface chain. For example, the view-mode scrim rule on `.panel-grid-card` sets `--panel-surface: var(--panel-surface-override, color-mix(in srgb, var(--app-bg) 82%, <backdrop>))`. The existing edit/drag/resize rules then override it, and list rows never see it.
   - Alternatively, keep `--canvas-pinned-bg` but define it in that scrim rule rather than at the host. In either case, state which, and add the three cases to the unit/e2e proof: one pinned-cell sample on a user-coloured panel and one in edit mode on a scrimmed flat preset.
   - The gradient case (`transparent` + blur) is unaffected, because it shows whatever the card paints.

3. **Task 4.4 contradicts D4 on the story scrim target.**
   - Task 4.4 says "scrim on `.panel-grid-card` and story `.mobile-panel-stack__item`".
   - D4 says ONE rule on `.panel-grid-card` and "No separate rule is written for `.mobile-panel-stack__item`".
   - This is the exact ambiguity round-2 CR5 asked to remove, because a second rule (e.g. on a pseudo-element) would paint a second 82% layer.
   - Required: make task 4.4 say "scrim on `.panel-grid-card` only (one rule; it already reaches mobile stack items and story entries)".

### Non-blocking notes

- **D3 says flat colour's "painted result is unchanged".** Today a grid-only colour (`background: transparent`) sets no `--dashboard-background-override`, so the user's canvas texture still paints on `.app-content` around `.panel-list`. If the hook sets `data-dashboard-canvas="color"` for every derived flat colour, as D1's derivation implies, it starts suppressing that texture. Either set the attribute only when `background != "transparent"`, or record the change.
- **Texture backdrop.** "Textures are never strong" is proven against the app base only. With a 4.5:1 muted floor, light-theme margin is about 5.4–5.7. The unit test should model the texture's darkest composited pixel at its declared max opacity, not the bare base. Paper is a new tile, so pin its max opacity in the test as well.
- **Validation error naming.** D1 puts validation in `DashboardServiceValidation`. If the payload's `canvas` is a strictly typed spray-json format, a bad value fails in the entity unmarshaller with a generic message, before any validator runs. The payload should carry the raw `JsValue`, or an explicit `Either` decoder, so the `400` names the field as the spec scenarios require.
- **Refinement patch-sets** can now set `canvas` through `UpdateDashboardRequest`. The proposal acknowledges this. Fine.
