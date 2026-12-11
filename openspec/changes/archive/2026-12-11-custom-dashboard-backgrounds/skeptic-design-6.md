## Skeptic Report — design gate (round 6, skeptic-design-6.md)

Scope: slice A only (owner ruling 2026-12-11). Extra round under C6, for the round-5 carrier, chart-read-site and
wiring-proof defect. Tree: worktree HEAD ae06224dcf3e790674f5d5d90fc20c00d4db4c9e; the planning artifacts are
uncommitted files in the change folder.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=feature/custom-dashboard-backgrounds/HEL-2029`.
- **Round-5 CR1 is answered on the desktop grid.**
  - D4 now names a carrier: `--dashboard-*` values on the host, plus one card-scoped rule that re-binds
    `--app-text-muted`, `--panel-tone-*` and `--panel-secondary-text-mix`.
  - It reaches the direct `--app-text-muted` consumers through inheritance.
  - `.panel-grid--editing` exists (`DesktopPanelGrid.tsx:225`).
  - `PanelCard`/`getPanelCardStyle` writes `--panel-surface-override` inline only when the user picked a colour
    (`PanelCard.tsx:33-38`), so the `:not([style*=...])` opt-out works as intended.
  - The share grid root is `panel-grid public-dashboard-viewer__grid` (`PublicPanelGrid.tsx:87`), so it already
    matches `.panel-grid`.
- **Round-5 CR3 (wiring proof) is added:** D4 Proof "Wiring" and task 4.1a. It has mutation notes for the carrier
  rule and the chart host argument.
- **Round-5 CR2 is only partly answered (defect 2 below).**
  - `resolveChartTheme()` (`utils/chartAppearance.ts:91-120`) reads `--app-text-muted` for `textMuted`, and
    `--app-success`, `--app-warning` and `--app-error` for the tones.
  - Reference-line labels paint `referenceToneColour(tone, tokens)` as label text (`referenceMarksOption.ts:25-39`
    and `:97-109`). That is `tokens.success|warning|error` for a toned line and `tokens.textMuted` otherwise.
  - The carrier re-binds `--panel-tone-*`. Its CSS consumers are the table and stat tone sites only
    (`TableRenderer.css:149-215`, `PanelContent.layout.css:63-71`, `PanelContent.compact.css:16-24`).
  - It does not re-bind `--app-success|warning|error`, and the host-read change keeps the same token names.
  - So a toned reference-line label stays unadapted, although D4 says "the tone colours where reference-line labels
    use them" are adapted.
- **Measured** (script `.concertino/scratch/HEL-2029/skeptic6/tones.mjs`, same model as skeptic5/mid.mjs).
  - On D4's own wiring gradient (`#9ca3af -> #a1a1aa`, light, unscrimmed) the unadapted tones measure:
    - success 3.72;
    - warning 3.71;
    - error 3.69;
    - muted 3.74.
  - All are below `CONTRACT_RATIO` 4.5.
- **The phone stack is outside `.panel-grid` (defect 1 below).**
  - `PanelGrid.tsx:96-115` renders `<div className="panel-grid-shell">`, holding EITHER `<MobilePanelStack>` OR
    `<DesktopPanelGrid>`.
  - Only `DesktopPanelGrid` emits `.panel-grid`.
  - The phone stack's cards (`MobilePanelStack.tsx:337,346`, and `StoryStackCard`) sit under
    `.panel-grid-shell > .mobile-panel-pull > .mobile-panel-stack`, with no `.panel-grid` ancestor.
  - Therefore the D4 carrier selector `[data-dashboard-adapted] .panel-grid:not(.panel-grid--editing) .panel-grid-card...`
    and D5's stated selector `[data-dashboard-canvas=...] .panel-grid:not(.panel-grid--editing) .panel-grid-card`
    never match a phone card.
  - D4's scrim section says the one `.panel-grid-card` rule "already reaches ... the `MobilePanelStack` panel items".
    That contradicts the view-mode gating D5 says all card-scoped rules use.
- **The proofs would not catch either defect.**
  - Task 4.1a (the wiring e2e) is light theme and does not name a width or a phone stack.
  - Its chart assertion is "a chart reference-line label", with no tone. A default-tone (muted) line passes while
    toned lines stay at about 3.7.
  - Task 7.1 at 390 px asserts the scrim pixel only, not subordinate text colours.
- Everything else re-checked holds, with no change since round 5: the backend construction sites, the D1 model and
  validation, the D6 seam, the C1 floor reuse, and the D8 carve-outs.

### Verdict: REFUTE

These are two narrow defects in exactly the area this extra round is for: the carrier's reach, and the chart read
site. Each leaves reachable text below 4.5:1, which the AC "readable on every preset in both themes" and the C1
floors forbid, and the planned proofs pass anyway. Both are one-selector or one-token-name fixes in design.md and
tasks.md, so the fix is cheap.

### Change Requests

1. **Make the card-scoped selectors reach the phone stack (design.md D4 Carrier, D4 Scrim target, D5 opening
   paragraph; tasks 4.4, 5.1).**
   - The phone stack (`.mobile-panel-stack`, `PanelGrid.tsx:96-104`) has no `.panel-grid` ancestor, so the carrier
     rule, the D5 pinned-fill rules and (by D5's convention) the scrim all miss every 390 px app card.
   - Name the phone-stack branch in each selector list. For example, add
     `[data-dashboard-adapted] .mobile-panel-stack .panel-grid-card:not([style*="--panel-surface-override"])`,
     and the matching canvas/scrim forms. The phone stack has no edit mode.
   - State the scrim rule's own selector explicitly, so D4's claim that the scrim reaches mobile items is true under
     D5's gating.
2. **Carry the adapted tones to the chart (design.md D4 Charts; task 4.1).**
   - Reference-line labels read `tokens.success|warning|error`, which come from `--app-success|warning|error`
     (`chartAppearance.ts:108-118`, `referenceMarksOption.ts:25-39`). The carrier re-binds only `--panel-tone-*`.
   - Specify one mechanism. Either:
     - (a) `resolveChartTheme(host)` reads `--panel-tone-success|warning|error` (falling back to `--app-*`) and
       `--app-text-muted`;
     - or (b) the carrier rule also re-binds `--app-success|warning|error`, which also changes the table tone washes
       derived from them, so the sample list would have to say so.
   - Option (a) is narrower.
3. **Make the wiring proof fail on both gaps (task 4.1a, D4 Proof "Wiring").**
   - Add a toned (e.g. `success`) chart reference-line label to the asserted set. Unadapted it measures 3.72 on
     `#9ca3af -> #a1a1aa`.
   - Run the table-meta and chart-label assertions at 390 px on the app's phone stack as well as at 1280.
   - Add mutation notes: removing the phone-stack selector branch, or the chart tone read, turns it red (C12).

### Non-blocking notes

- **Chart re-read trigger.** `useChartOption` re-reads tokens on theme, accent and type style (`useChartOption.ts:48-100`).
  The adapted values also change when the dashboard canvas changes (editor preview, save), so the chart memo needs a
  dependency on the canvas/adapted values. Executor detail; 4.1a would not catch a stale chart after a live preview.
- **Label halo.** The reference-line label halo (`textBorderColor: tokens.surfaceStrong`) helps legibility, but
  the design does not credit it and need not.
- **Flat-preset table** (from round 5, still owed in task 4.2): light → 8 dark presets scrimmed and 4 light
  unchanged; dark → the mirror image.
