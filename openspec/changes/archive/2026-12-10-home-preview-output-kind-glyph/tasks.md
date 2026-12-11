## Standing Constraints

- [C1] The panel-list statement-count spec is a labelled GUARD: it counts BOTH the app and privileged pools, asserts the standing statement appears exactly once, pins the total with `==` to the base count, and is mutation-proven red by adding one statement.
- [C2] Liveness (`removed`) comes from the standing statement's row set alone; an undecodable kind never marks a panel removed or fails the page.

## 1. Red first

- [x] 1.1 Create lane DB `helio_hel2048`; run `cd frontend && nice -n 19 npm ci`; re-confirm the 7 lucide exports
- [x] 1.2 Write RED tests: kind/audience spec (literal per-audience key sets), seam fixture `outputKind`, drift-spec
  entry anchored to `outputKind.enum`, jest iconBlocks/IconThumbnail (incl. removed -> chart glyph), e2e
  `hel2048-home-output-kind-glyph.spec.ts`, and a resolver-level spec overriding `liveOutputKinds` with a bogus kind
  (panel stays un-removed, no `outputKind`, page 200); run them, commit the red run as .txt before implementation code
- [x] 1.3 Write the GUARD statement-count spec (both pools, standing statement exactly once, total pinned with `==` to
  the base count; identify the standing statement by SQL text, not by its column label); run green on base; record

### Backend

- [x] 2.1 Add `liveOutputKinds` (id -> raw kind text) to `OutputStandingOps`; leave `liveOutputIds` untouched
- [x] 2.2 Use it in `PublicPanelListResolver.panelList` (liveness from keys; undecodable kind -> no field + WARN); add
  `outputKind` to `PanelResponse`; verify kind/audience specs green and the guard count unchanged
- [x] 2.3 Add `outputKind` to `schemas/panels/panel.schema.json`; verify `SharedDashboardPanelsSeamSpec` and
  `OutputKindDriftSpec` green

### Frontend

- [x] 3.1 Add `outputKind?: OutputKind` to the output `Panel` type; verify `npm run typecheck`
- [x] 3.2 Add `features/home/utils/outputKindGlyphs.ts`; carry `outputKind` through `buildIconBlocks`; verify jest
- [x] 3.3 Draw the kind glyph in `IconThumbnail.tsx` with `data-glyph`, update its stale TYPE_ICONS comment; verify jest, lint

### Tests

- [x] 4.1 Mutations, each recorded red: revert the resolver change; revert the glyph lookup; decode-failure marks
  removed; add one statement (second `SELECT o.kind` or per-panel kind read) -> the guard goes red
- [x] 4.2 Run the new e2e in the running app at 1280 and 390 px, light and dark; save screenshots as evidence
- [x] 4.3 Run `e2e/hel1578-home-changed-dot.spec.ts` unchanged (zero diff to it); record the pass
- [x] 4.4 Run touched backend specs, the home jest suite, lint, typecheck; record results
