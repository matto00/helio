## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD dda48edb45eaa17b9c99456122533da4f4ca1338 (change dir untracked, planning only).

### What I verified (with evidence)

- **Spawn guard**: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio/.concertino/scratch/driver branch=bug/neutral-home-preview-glyph/HEL-2082`.
- **Design's premise about the selection path (D1) holds in the tree.** `frontend/src/features/home/ui/IconThumbnail.tsx`:
  `TYPE_ICONS.output = ChartColumn`; render picks `OUTPUT_KIND_GLYPHS[kind]` when `kind !== undefined`, else
  `TYPE_ICONS[block.type]`, with `data-glyph = kind ?? block.type`. `iconBlocks.ts:47` reduces an unknown value to
  `undefined` via `knownOutputKind` (`outputKindGlyphs.ts`, `OUTPUT_KINDS.find`). So `TYPE_ICONS.output` is drawn
  only for an Output block with no known kind; swapping that one entry is the full selection change, and `ChartColumn`
  remains drawn for the `chart` kind. `TYPE_ICONS` is not referenced outside `IconThumbnail.tsx`/its test (grep over
  `frontend/src` and `e2e`: no hits).
- **HEL-2080 classification check exists as described**: `IconThumbnail.test.tsx` builds the drawn set from
  `TYPE_ICONS` + `OUTPUT_KIND_GLYPHS`, requires each in `WIDE_X`/`WIDE_Y`/`NARROW`, and pins the sets exactly.
  Adding `SquareDashed` to `TYPE_ICONS` without classifying it would fail; plan task 2.2 adds it.
- **Existing jest test asserts the bug** ("falls back to the chart glyph", only checks `data-glyph` == `output`), so
  the plan's rewrite to compare SVG markup is what makes it red-first; with unchanged source the rewritten test draws
  `ChartColumn` markup and fails, and the mutation (revert to `ChartColumn`) re-reds it. Sound.
- **Lucide version claim**: `frontend/package.json` `^1.86.0`, lockfile resolves 1.86.0; the worktree's current
  `frontend/node_modules/lucide-react` is **1.75.0** (stale), so task 1.1's `npm ci` is genuinely required before
  measuring. Constraint C3 covers this.
- **SquareDashed exists and the expected ink is plausible**: in the (1.75.0) installed data,
  `square-dashed.mjs` paths span x,y 3..21 (corner arcs at 3/21, dashes `M9 3h1`... `M21 14v1`); stroke 2 -> ink
  2..22 on both axes, i.e. narrow, matching D2's expectation. D2 still requires measuring on 1.86.0 — correct.
- **Distinctness**: no kind glyph (Table, Hash, ChartColumn, LayoutGrid, ChartGantt, ScrollText, Sparkles) or panel-type
  glyph (FileText, AlignLeft, Image, Minus, ClipboardList) is a dashed outline. `SquareDashed`/`CircleDashed` are not
  used anywhere else in `frontend/src`, so no existing meaning collides.
- **e2e assumptions (task 4.1)**: `hel2048` asserts `data-glyph` contains `table`/`metric` only; `hel2080` uses
  table/insight Outputs and reads `data-glyph` for sizing. Neither depends on `output` meaning the chart. Unknown-kind
  via route interception is feasible: the shelf reads `GET /api/dashboards/:id/panels` through `fetchPanels`
  (`useShelfContent.ts:91`).
- **Spec delta**: diffed the delta's `Dashboard shelf` requirement against `openspec/specs/home-page/spec.md` — only
  the "chart glyph when the kind is not known" clause changes and one scenario is added; no scenario dropped.
  `openspec validate neutral-glyph-unknown-output-kind --strict` -> `Change 'neutral-glyph-unknown-output-kind' is valid`.
- **AC coverage**: AC1 (neutral, distinct, legible both themes) -> D1 + task 4.2 screenshots 390/1280 both themes;
  AC2 (live keep kind glyph) -> jest live-chart assertion + existing per-kind test; AC3 (test for removed and unknown)
  -> D3 jest + e2e. No scope drift; no API/schema change, so no contract delta needed.
- No TODO/TBD/deferred decisions; the one conditional (CircleDashed fallback) has a stated trigger and acceptance rule.

### Verdict: CONFIRM

### Non-blocking notes

1. The spec requires the neutral glyph be distinct from every panel-type glyph too, but D3's jest assertion only
   compares against the seven kind glyphs and `ChartColumn`. Cheap to extend the inequality to all `TYPE_ICONS`
   values other than `output`.
2. Besides the two comments D1 names, the inline render comment in `IconThumbnail.tsx` ("one without keeps the type
   glyph (the chart)") also becomes stale and should be updated.
3. Sibling consistency: the dashboard grid already renders a removed Output panel with `CircleSlash` ("Unavailable")
   or `Lock` ("Access removed") in `features/panels/ui/removed/RemovedPanelState.tsx`. D1 rejects a ban glyph without
   acknowledging that sibling. The single-neutral-glyph choice is defensible (it must also cover live unknown-kind
   panels, for which "unavailable" would be wrong), but the design rationale should say so; the final gate will judge
   the visual.
4. `SquareDashed`'s dashes are 1-unit strokes at 16 px (~1.3 px each with caps); legibility in dark theme at the
   preview's muted stroke colour is the real risk. The fallback rule is in place; the final gate will look at the
   screenshots.
