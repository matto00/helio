## Context

`IconThumbnail.tsx` picks each large block's glyph: an Output block with a known kind (`block.outputKind`, set by
`iconBlocks.ts` via `knownOutputKind`, so an unknown value is already reduced to `undefined`) draws
`OUTPUT_KIND_GLYPHS[kind]`; every other block draws `TYPE_ICONS[block.type]`, and `TYPE_ICONS.output` is
`ChartColumn`, the same glyph as the `chart` kind. So a removed, unbound or unknown-kind Output panel renders exactly
like a live chart. HEL-2080 then added per-axis wide-ink sets (`WIDE_X_GLYPHS`, `WIDE_Y_GLYPHS`) and a jest check that
every glyph in `TYPE_ICONS` and `OUTPUT_KIND_GLYPHS` is classified (wide-x, wide-y or narrow).

## Goals / Non-Goals

**Goals:** a neutral glyph for an Output block with no known kind; live kinds unchanged; the glyph-fit rule keeps
holding for the new glyph; red-first jest coverage of the removed and unknown-kind cases; running-app evidence.

**Non-Goals:** any backend or panel-list change; distinguishing removed from unknown-kind visually (the ticket asks for
one neutral glyph); changing glyph sizing CSS; changing the dashboard grid's own removed-panel rendering.

## Decisions

### D1. The neutral glyph is lucide `SquareDashed`, as the `output` entry of `TYPE_ICONS`

`TYPE_ICONS.output` is only ever drawn for an Output block with no known kind (a known kind always takes
`OUTPUT_KIND_GLYPHS`), so changing that one entry from `ChartColumn` to the neutral glyph is the whole selection change;
no new branch in the render, and `data-glyph` stays `"output"` for that block (kind blocks keep `data-glyph=<kind>`).
`SquareDashed` (a dashed square outline) reads as "an empty slot / nothing resolved here", which is neutral for removed,
unbound and unknown alike, unlike a question mark (implies a question to answer) or a ban/x (implies an error the
user caused). It is visually distinct from all seven kind glyphs (Table, Hash, ChartColumn, LayoutGrid, ChartGantt,
ScrollText, Sparkles) and from the other panel-type glyphs (FileText, AlignLeft, Image, Minus, ClipboardList): none is a
dashed outline. The comments above `TYPE_ICONS`, the inline render comment ("one without keeps the type glyph (the
chart)") and `OUTPUT_KIND_GLYPHS`'s doc (which says `ChartColumn` "already stood for an Output") are updated to match.

Sibling note: the dashboard grid draws a removed Output panel with `CircleSlash` ("Unavailable") or `Lock` ("Access
removed") (`features/panels/ui/removed/RemovedPanelState.tsx`). The preview does not reuse those: its one glyph must
also cover a live panel whose kind this build does not know, for which "unavailable" or "access removed" would be wrong,
and the preview cannot tell the removed reasons apart (the panel list gives only the absence of `outputKind`).

Alternative considered: a separate `UNKNOWN_OUTPUT_GLYPH` constant with its own branch and `data-glyph="unknown"`.
Rejected: it would leave `TYPE_ICONS.output` as a dead `ChartColumn` entry still counted by the classification check,
and adds a branch for no behaviour difference.

If the executor's legibility check in the running app (both themes, 390 and 1280 px) finds `SquareDashed` illegible at
16 px (dashes too faint at the preview's stroke colour), it may substitute `CircleDashed`, recording why with a screenshot;
any other substitute must also satisfy the distinctness rule above.

### D2. Classify the neutral glyph from measured ink on the installed lucide

The executor runs `cd frontend && nice -n 19 npm ci` in the worktree, confirms the installed lucide-react version, and
measures the neutral glyph's ink with HEL-2080's recorded method (`__iconData` rendered in headless Chromium, union of
getBBox grown by 1 unit per side; see `openspec/changes/archive/2026-12-11-fit-home-preview-glyphs/evidence/ink-bands-lucide-1.86.0.txt`).
Expected from the icon's path data: x 2..22, y 2..22 (narrow both). It is added to `WIDE_X_GLYPHS`/`WIDE_Y_GLYPHS`
only if measurement says so; in either case the test's `WIDE_X`/`WIDE_Y`/`NARROW` lists gain it, and `ChartColumn`
stays in `NARROW` (it is still drawn for the `chart` kind). The measurement output is saved as evidence in the change
directory.

### D3. Tests

- Jest (`IconThumbnail.test.tsx`): the existing "falls back to the chart glyph" test is rewritten to assert the removed
  (no `outputKind`) and unknown-kind (`"not-a-kind"`) blocks draw the neutral glyph: same SVG markup as
  `<SquareDashed>`, and not equal to the markup of any of the seven kind glyphs nor of any other `TYPE_ICONS` value; a live `chart`
  panel in the same render draws `ChartColumn`. Red first: run against the unchanged code, commit the red output as
  `.txt` evidence, then implement. A mutation (revert `TYPE_ICONS.output` to `ChartColumn`) must turn it red again.
- Playwright: one new, fast spec seeds (lane-private DB) a dashboard with a large removed Output panel (Output
  deleted), a large Output panel whose panel-list `outputKind` is unknown (route-intercepted response rewriting
  `outputKind` to an unknown value, since the server never sends one), and a large live `chart` Output panel; at 390
  and 1280 px in both themes it asserts the removed and unknown blocks' `data-glyph="output"` SVG differs from the
  chart block's SVG, and captures screenshots. It reuses the seeding helpers of `e2e/hel2048-home-output-kind-glyph.spec.ts`.

## Risks / Trade-offs

- A lucide bump could move `SquareDashed`'s ink; same risk HEL-2080 already documents for every glyph, mitigated by
  the same recorded measurement method.
- `data-glyph="output"` now means "Output with no known kind" rather than "the chart"; the two existing e2e specs that
  read `data-glyph` (hel2048, hel2080) are checked for any assumption that `output` means the chart glyph.
