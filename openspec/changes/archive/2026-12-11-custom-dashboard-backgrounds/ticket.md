# HEL-2029: Custom dashboard backgrounds: gradients, images and textures per dashboard

## Description

Panels no longer have card backgrounds, so the dashboard canvas sits directly behind every panel. That makes the canvas part of each dashboard's look. Today a dashboard can only set a flat background colour, and behind every dashboard sits the same dot pattern, which reads as decoration in view mode.

A canvas prototype on branch `task/flat-panels-redesign/design` compares a few default canvases. This ticket covers letting each dashboard choose its own.

## What to build

- **Per-dashboard background**, stored in dashboard appearance, with these kinds:
  - the app default canvas
  - a flat colour (today's option)
  - a soft gradient (two or three stops, a direction or radial)
  - an uploaded image (cover or fit, with a darkening or lightening scrim so panel content stays readable)
  - a subtle texture (grain, paper)
- **Readability guard:** panel text sits directly on the background now, so each choice must keep body text readable in both themes. Either check contrast and warn, or always apply a scrim behind panel content when the background is an image or a strong gradient.
- **Agents can set it** through `update_dashboard` (helio-mcp) and dashboard proposals.
- Export/import, duplicate and the share views carry the background. An uploaded image follows the same rules as panel image uploads (see HEL-2024 for retention).

## Acceptance criteria

- A dashboard can be set to each background kind from its appearance settings, and the choice is kept across reloads and devices.
- Text in markdown, table and chart panels stays readable on every preset in both themes.
- The public share view shows the same background.
- Schemas in `schemas/` are updated in the same change as the code.

## Out of scope

Animated or video backgrounds. Backgrounds set per panel group (HEL-2028 may add that later).

## Owner ruling (2026-12-09, relayed by the driver)

Readability guard = ALWAYS apply a scrim behind panel content when the background is an image or a strong gradient (not contrast-check-and-warn). "Strong gradient" must be defined concretely in design.md (e.g. by stop contrast), with proof that text in markdown, table and chart panels stays readable on every preset in both themes.

## Agent notes (verified against main ae06224dc, see premise-validation evidence)

- `--dashboard-background-override` (`app/App.tsx`, `resolveDashboardBackground` in `theme/appearance.ts`) and `--dashboard-grid-background-override` (`features/panels/ui/PanelList.tsx`), painted in `app/App.shell.css`, `PanelList.css`, `PanelGrid.layout.css`.
- The canvas prototype shipped in HEL-2030 as a per-USER preference (`data-canvas`: plain/dots/tonal/grain) in `app/App.canvas.css`; there is no dot field in `App.layout.css`. The prototype branch no longer exists.
- Scroll fades are already mask-image fades (`features/panels/ui/panelScrollFade.css`, HEL-2030). Remaining solid-colour painters are opaque sticky/pinned cells (`--canvas-fill-layer`, TableRenderer.css, DataGrid.frame.css).
- Dashboard appearance is a JSON text column (`DashboardRepository`), so a new optional appearance field needs no migration.
