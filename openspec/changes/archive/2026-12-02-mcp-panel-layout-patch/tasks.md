## Standing Constraints

## 1. Red first

- [x] 1.1 Write failing jest specs for every spec scenario (movePanels handler, seam via real MCP client, create_content_panel sizing, descriptions); commit the red run as .txt evidence
- [x] 1.2 Record mutation results for the retry guard, the 3-attempt bound and the untouched-panels rule (each mutation turns a spec red)

## 2. helio-mcp: move_panels

- [x] 2.1 Add zod-free `src/tools/movePanelsHandler.ts` (read, live-panel check, patch named items, CAS write with version, guarded rebase-retry, post-write check, move_panels conflict result); verify handler specs green
- [x] 2.2 Add `src/tools/movePanels.ts` registration (zod schema, guarded result incl. layout_conflict + attempts) and register it beside the layout tools; verify seam spec green
- [x] 2.3 Add `layoutVersion?: number` to helio-mcp's `PanelResponse` type; verify typecheck
- [x] 2.4 Point `update_dashboard_layout`'s description at `move_panels`; verify description specs green

## 3. helio-mcp: create_content_panel sizing

- [x] 3.1 Add optional `w`/`h` to `create_content_panel` schema and handler (create, then single-panel auto-layout, conflict naming the created panel); verify sizing specs green
- [x] 3.2 Add `auto_layout_dashboard` / `move_panels` pointer sentences to `place_outputs` and `create_content_panel` descriptions as separate trailing sentences; verify a 4096-char test covering the five layout tools (place_outputs, create_content_panel, update_dashboard_layout, auto_layout_dashboard, move_panels) is green

## 4. Docs and verification

- [x] 4.1 Document `move_panels` and content-panel sizing in helio-mcp/README.md's layout section
- [x] 4.2 Run the full helio-mcp test suite, lint and typecheck; verify no touched/created file exceeds ~400 lines
- [x] 4.3 Live seam probe against a lane backend on `helio_hel1768`: deterministic (a fetch wrapper performs the competing PATCH just before forwarding move_panels' PATCH): unnamed-panel move survives a retry, named-panel move surfaced, unknown id refused, sized content panel; save transcript under the change dir
