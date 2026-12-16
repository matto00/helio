export interface Pin {
  file: string;
  declaration: string;
  count: number;
  note: string;
}

// D0 / task 2.1b — the 9 zero-blur spread rings ("focus ring" family). None
// carries a y-offset with a blur (the shape of an elevation shadow), which
// is the positive evidence no elevation token applies to any of them.
// `--app-focus-ring` (theme.css) is an OUTLINE token, a different mechanism
// (`outline:`, not `box-shadow:`) — converging these onto it is HEL-1022's
// remit, not this guard's.
export const BOX_SHADOW_EXCEPTIONS: Pin[] = [
  {
    file: "features/auth/ui/auth.css",
    declaration: "box-shadow: 0 0 0 3px var(--app-accent-dim);",
    count: 1,
    note: "zero-blur focus ring (D0) — HEL-1022 owns converging these onto --app-focus-ring",
  },
  ...Object.entries({ controls: 2, rows: 1, folders: 1 }).map(([part, count]) => ({
    file: `features/dashboards/ui/DashboardList.${part}.css`,
    declaration: "box-shadow: 0 0 0 3px var(--app-accent-dim);",
    count,
    note: "zero-blur focus ring (D0) — HEL-1022",
  })),
  {
    file: "shared/ui/inputs.css",
    declaration: "box-shadow: 0 0 0 3px var(--app-accent-dim);",
    count: 1,
    note: "zero-blur focus ring (D0) — HEL-1022",
  },
  {
    file: "shared/ui/inputs.css",
    declaration: "box-shadow: 0 0 0 3px var(--app-error-surface);",
    count: 1,
    note: "zero-blur error focus ring (D0) — HEL-1022",
  },
  {
    file: "shared/chrome/AccentPicker.css",
    declaration: "box-shadow: 0 0 0 2px var(--app-surface-strong), 0 0 0 4px var(--app-accent);",
    count: 1,
    note: "double-ring zero-blur selection indicator (D0) — HEL-1022. Was count 2 (shared with :focus-visible) until HEL-1050 D5/3.8 gave :focus-visible its own conforming ring colour (--app-focus-ring-color) instead of the raw accent, and a third shadow layer so the focused-but-not-selected state is visually distinct from --selected (design.md D5/3.8 — the two states previously declared a byte-identical box-shadow).",
  },
  {
    file: "shared/chrome/AccentPicker.css",
    declaration:
      "box-shadow: 0 0 0 2px var(--app-surface-strong), 0 0 0 4px var(--app-focus-ring-color), 0 0 0 6px var(--app-border-strong);",
    count: 1,
    note: "triple-ring zero-blur focus indicator (D0), HEL-1050 D5/3.8 — recolours the ring to the contrast-derived focus-ring token and adds a third, neutral-and-therefore-backdrop-independent layer so :focus-visible stays visually distinct from --selected above even for the zero-darkening accent presets (evaluator cycle-2 correction: a --app-surface-strong 3rd layer is invisible in this picker's one real render context and, for those presets, left the two states pixel-identical).",
  },
  {
    file: "shared/chrome/BottomNav.css",
    declaration: "box-shadow: inset 0 0 0 1px var(--app-text);",
    count: 1,
    note: "HEL-1583 D10 (owner answer opaque-pill-text-ring): the active bottom-nav pill's 1px full-strength --app-text ring. An inset zero-blur ring, not an elevation: it adds no geometry (the pill's box never shifts on activation) and carries the >=3:1 pill-edge contrast floor (DESIGN.md §3 carve-out).",
  },
  // D0 / task 2.1b — the 13 horizontal scroll-fade insets, in FOUR distinct values
  // (not byte-identical). Reported as a spinoff candidate for the scroll-
  // fade duplication itself, not absorbed here.
  {
    file: "features/connectors/ui/ConnectorsPage.css",
    declaration:
      "box-shadow: inset 12px 0 12px -12px color-mix(in srgb, var(--app-text) 35%, transparent);",
    count: 1,
    note: "scroll-fade inset, left edge (D0)",
  },
  {
    file: "features/connectors/ui/ConnectorsPage.css",
    declaration:
      "box-shadow: inset -12px 0 12px -12px color-mix(in srgb, var(--app-text) 35%, transparent);",
    count: 1,
    note: "scroll-fade inset, right edge (D0)",
  },
  {
    file: "features/connectors/ui/ConnectorsPage.css",
    declaration:
      "box-shadow: inset 12px 0 12px -12px color-mix(in srgb, var(--app-text) 35%, transparent), inset -12px 0 12px -12px color-mix(in srgb, var(--app-text) 35%, transparent);",
    count: 1,
    note: "scroll-fade inset, combined form (D0)",
  },
  {
    file: "features/connectors/ui/ConnectorsPage.css",
    declaration:
      "box-shadow: inset 8px 0 8px -8px color-mix(in srgb, var(--app-text) 35%, transparent);",
    count: 1,
    note: "scroll-fade inset, ConnectorsPage's own 8px variant (D0) — the fourth distinct value",
  },
  // HEL-1858: the Settings API-tokens table reuses the Connectors scroll-edge cue (DESIGN.md: shared `useScrollEdges`
  // shadows and the sticky Actions recipe, whose edge cue moves onto the sticky column).
  {
    file: "features/settings/ui/ApiTokensSection.css",
    declaration:
      "box-shadow: inset 12px 0 12px -12px color-mix(in srgb, var(--app-text) 35%, transparent);",
    count: 1,
    note: "scroll-fade inset, left edge — same value as ConnectorsPage (HEL-1858)",
  },
  {
    file: "features/settings/ui/ApiTokensSection.css",
    declaration:
      "box-shadow: inset -12px 0 12px -12px color-mix(in srgb, var(--app-text) 35%, transparent);",
    count: 1,
    note: "scroll-fade inset, right edge — same value as ConnectorsPage (HEL-1858)",
  },
  {
    file: "features/settings/ui/ApiTokensSection.css",
    declaration:
      "box-shadow: inset 12px 0 12px -12px color-mix(in srgb, var(--app-text) 35%, transparent), inset -12px 0 12px -12px color-mix(in srgb, var(--app-text) 35%, transparent);",
    count: 1,
    note: "scroll-fade inset, combined form — same value as ConnectorsPage (HEL-1858)",
  },
  {
    file: "features/settings/ui/ApiTokensSection.css",
    declaration:
      "box-shadow: inset 8px 0 8px -8px color-mix(in srgb, var(--app-text) 35%, transparent);",
    count: 1,
    note: "sticky Actions column's own-edge cue, same 8px value as ConnectorsPage (HEL-1858)",
  },
  {
    file: "features/pipelines/ui/PipelineListTable.css",
    declaration:
      "box-shadow: inset 12px 0 12px -12px color-mix(in srgb, var(--app-text) 35%, transparent);",
    count: 1,
    note: "scroll-fade inset, left edge (D0)",
  },
  {
    file: "features/pipelines/ui/PipelineListTable.css",
    declaration:
      "box-shadow: inset -12px 0 12px -12px color-mix(in srgb, var(--app-text) 35%, transparent);",
    count: 1,
    note: "scroll-fade inset, right edge (D0)",
  },
  {
    file: "features/pipelines/ui/PipelineListTable.css",
    declaration:
      "box-shadow: inset 12px 0 12px -12px color-mix(in srgb, var(--app-text) 35%, transparent), inset -12px 0 12px -12px color-mix(in srgb, var(--app-text) 35%, transparent);",
    count: 1,
    note: "scroll-fade inset, combined form (D0)",
  },
  {
    file: "features/sources/ui/SourceListTable.css",
    declaration:
      "box-shadow: inset 12px 0 12px -12px color-mix(in srgb, var(--app-text) 35%, transparent);",
    count: 1,
    note: "scroll-fade inset, left edge (D0)",
  },
  {
    file: "features/sources/ui/SourceListTable.css",
    declaration:
      "box-shadow: inset -12px 0 12px -12px color-mix(in srgb, var(--app-text) 35%, transparent);",
    count: 1,
    note: "scroll-fade inset, right edge (D0)",
  },
  {
    file: "features/sources/ui/SourceListTable.css",
    declaration:
      "box-shadow: inset 12px 0 12px -12px color-mix(in srgb, var(--app-text) 35%, transparent), inset -12px 0 12px -12px color-mix(in srgb, var(--app-text) 35%, transparent);",
    count: 1,
    note: "scroll-fade inset, combined form (D0)",
  },
  {
    file: "shared/ui/DataGrid.frame.css",
    declaration:
      "box-shadow: inset 12px 0 12px -12px color-mix(in srgb, var(--app-text) 35%, transparent);",
    count: 1,
    note: "scroll-fade inset, left edge (D0)",
  },
  {
    file: "shared/ui/DataGrid.frame.css",
    declaration:
      "box-shadow: inset -12px 0 12px -12px color-mix(in srgb, var(--app-text) 35%, transparent);",
    count: 1,
    note: "scroll-fade inset, right edge (D0)",
  },
  {
    file: "shared/ui/DataGrid.frame.css",
    declaration:
      "box-shadow: inset 12px 0 12px -12px color-mix(in srgb, var(--app-text) 35%, transparent), inset -12px 0 12px -12px color-mix(in srgb, var(--app-text) 35%, transparent);",
    count: 1,
    note: "scroll-fade inset, combined form (D0)",
  },
  // HEL-1449 (owner ruling scroll-hint) — the panel edit form's VERTICAL scroll-fades: three more
  // distinct values (top, bottom, combined), all on the pointer-transparent overlay that
  // `EditFormScrollArea` renders over the form (an inset shadow on the form itself would paint
  // under its opaque children). Same 12px/35% family as the horizontal fades above.
  {
    file: "features/panels/ui/detailModal/PanelDetailModal.css",
    declaration:
      "box-shadow: inset 0 12px 12px -12px color-mix(in srgb, var(--app-text) 35%, transparent);",
    count: 1,
    note: "scroll-fade inset, top edge, edit-form overlay (HEL-1449)",
  },
  {
    file: "features/panels/ui/detailModal/PanelDetailModal.css",
    declaration:
      "box-shadow: inset 0 -12px 12px -12px color-mix(in srgb, var(--app-text) 35%, transparent);",
    count: 1,
    note: "scroll-fade inset, bottom edge, edit-form overlay (HEL-1449)",
  },
  {
    file: "features/panels/ui/detailModal/PanelDetailModal.css",
    declaration:
      "box-shadow: inset 0 12px 12px -12px color-mix(in srgb, var(--app-text) 35%, transparent), inset 0 -12px 12px -12px color-mix(in srgb, var(--app-text) 35%, transparent);",
    count: 1,
    note: "scroll-fade inset, combined top+bottom, edit-form overlay (HEL-1449)",
  },
  // HEL-1840 -- the multi-denial toast's row-list overflow cue pairs its surface fade with the same bottom-edge inset
  // (same 12px/35% family) so the cue shows wherever the clip lands, even in an inter-row gap.
  {
    file: "shared/ui/toast.css",
    declaration:
      "box-shadow: inset 0 -12px 12px -12px color-mix(in srgb, var(--app-text) 35%, transparent);",
    count: 1,
    note: "scroll-fade inset, bottom edge, toast row-list overflow cue (HEL-1840)",
  },
  // HEL-2161 -- the Google button's hover state. Google gives no state rules, so no specified value changes; the hover
  // is a 1px zero-blur ring outside the button in Google's stroke colour (an elevation token would add a shadow Google
  // does not specify). Google's rules win for this button only (DESIGN.md exception).
  {
    file: "features/auth/ui/GoogleSignInButton.css",
    declaration: "box-shadow: 0 0 0 1px var(--google-stroke);",
    count: 1,
    note: "zero-blur 1px hover ring in Google's stroke colour; Google's branding rules win for this button only (HEL-2161)",
  },
];

// D2 — the five sub-scale radii, all below the 6px floor. Default is LEAVE
// (task 3.1): snapping any of these to the nearest token is a visible 2-5px
// increase on decorative detail, the exact HEL-441 trap ("locally tidier,
// globally worse"). Each is pinned individually so a future literal radius
// added anywhere else still fails the guard.
//
// HEL-1037 INTERACTION, resolved: this list originally also pinned
// PipelineDetailPage.css's two `border-radius: var(--radius-sm)` declarations
// — an undefined custom property (HEL-1037's defect in that file), excepted
// rather than silently fixed here. HEL-1037 merged (#601) and removed them, so
// the pin matched nothing and this guard's staleness check went RED on rebase
// exactly as designed. The pin is deleted rather than loosened: an exception
// that cannot expire is a permanent hole, and this one expired on schedule. HEL-1582 deleted PipelineDetailPage.css's
// other `border-radius: 1px` (the river card's drag-handle rule) with the river view, so that pin went the same way.
export const BORDER_RADIUS_EXCEPTIONS: Pin[] = [
  {
    file: "features/panels/ui/DividerPanel.css",
    declaration: "border-radius: 1px;",
    count: 1,
    note: "sub-scale, below the 6px floor — D2 default LEAVE, decided 2026-09-08",
  },
  {
    file: "features/panels/ui/MarkdownPanel.css",
    declaration: "border-radius: 3px;",
    count: 1,
    note: "sub-scale — D2 default LEAVE",
  },
  {
    file: "features/panels/ui/MarkdownPanel.css",
    declaration: "border-radius: 4px;",
    count: 1,
    note: "sub-scale — D2 default LEAVE",
  },
  {
    file: "features/pipelines/ui/PipelineDetailPage.base.css",
    declaration: "border-radius: 4px;",
    count: 1,
    note: "sub-scale — D2 default LEAVE",
  },
  {
    file: "features/auth/ui/GoogleSignInButton.css",
    declaration: "border-radius: 4px;",
    count: 1,
    note: "HEL-2161: Google's branding guidelines specify the rectangular button's 4px corner; Google's rules win for this button only (DESIGN.md exception), so a token sweep must not change it",
  },
];
