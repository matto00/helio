## Context

HEL-2098 (archive `2026-12-12-guard-lucide-glyph-ink-bands`, merge 112445887) added a jest guard that renders every
glyph the Home icon preview draws and re-derives its per-axis ink band. `IconThumbnail.inkBands.test.tsx`
(`inkBandProblems`) calls `assertLucideGrid(svg)` then `svgInkBox(svg)` from `frontend/src/test/svgInkBox.ts`
(397 lines). Both throw messages that name the attribute but not the glyph (e.g. `svg viewBox is "0 0 16 16" but ...`,
`<path> has its own stroke-width, which ...`); the geometry refusals inside `shapeBox`/`parsePath` don't name it
either. HEL-2098 design.md "Risks" already states the ink model is exact only for round caps/joins, and lucide's
`defaultAttributes` (lucide-react's `dist/esm/shared/src/build/defaultAttributes.mjs`) sets
`"stroke-linecap": "round"` and `"stroke-linejoin": "round"` on the `<svg>` root; no shape sets its own (to be
confirmed against the installed version — the main checkout's `node_modules` is stale at 1.75.0, the worktree's
`npm ci` installs `^1.89.0`).

## Goals / Non-Goals

**Goals:** every refusal raised while measuring a glyph names the glyph; the guard fails closed on a non-round
effective cap or join; both proved by mutation, red first; guard runtime measured before and after.

**Non-Goals:** CSS-applied stroke styles (the app's `HomePage.glance.css` / `PanelContent.compact.css` set round, and
jsdom applies no stylesheet to these renders; the guard measures what lucide-react emits, as HEL-2098 D1 decided);
changing the ink bands, glyph sets or any app code; `<g>` inheritance (the helper already refuses any non-shape
child, so shapes are always direct children of the `<svg>`).

## Decisions

### D1. Name the glyph once, at the guard's per-glyph boundary

`inkBandProblems` wraps the per-glyph measurement (`assertLucideGrid`, the new stroke-style check, `svgInkBox`) in one
try/catch that rethrows `new Error(\`${name}: ${original message}\`, { cause })`. This names the glyph on every
refusal (grid, per-shape stroke width, cap/join, and every geometry refusal such as an unknown path command), with no
glyph-name parameter threaded through the helper. The helpers keep their attribute-naming messages unchanged, so
`svgInkBox.test.ts` is untouched. The pre-existing `${name} rendered no <svg>` throw is outside the wrap (already
named; not double-prefixed). Alternative rejected: a `glyph` parameter on each helper — touches every throw site in a
397-line file and still misses geometry refusals unless threaded through `shapeBox`/`parsePath` too.

### D2. Round caps/joins: a separate precondition, effective value per shape

New test helper `assertRoundStrokes(svg: Element): void` in a NEW module `frontend/src/test/lucideStrokeStyle.ts`
(with `lucideStrokeStyle.test.ts`), so `svgInkBox.ts` does not grow past ~400 lines. For each attribute
`stroke-linecap` and `stroke-linejoin`, for each direct child shape: effective value = the child's attribute if
present, else the `<svg>`'s attribute if present, else absent. Pass only when the effective value, trimmed, is exactly
`round`. Absent means the SVG initial value (`butt` / `miter`), which is not round, so it fails; `inherit` and any
other keyword (`butt`, `square`, `miter`, `miter-clip`, `arcs`, `bevel`) fail. A `style` attribute on the `<svg>` or
any child whose text mentions `stroke-linecap` or `stroke-linejoin` fails closed (the helper does not parse CSS).
The thrown message names the element, the attribute, the effective value (or `(absent)`) and that the ink model
needs `round`. A `vector-effect` attribute on the `<svg>` or any child (lucide's `nonScalingStroke` emits
`vector-effect="non-scaling-stroke"` per child) also fails closed, naming it: it breaks the "half the stroke in grid
units" model (design-gate skeptic note 4). Checking per shape rather than once on the root is what makes a per-shape override visible.

Why not inside `svgInkBox`: `svgInkBox.test.ts` builds dozens of synthetic svgs without cap/join attributes; making
`svgInkBox` require them would rewrite those fixtures for no gain. The guard calls the precondition explicitly, like
`assertLucideGrid`.

### D3. What lucide-react actually renders is recorded, not assumed

The executor renders each drawn glyph in jsdom and records the root's and every child's `stroke-linecap` /
`stroke-linejoin` (and the installed lucide-react version) as evidence
(`openspec/changes/name-glyph-check-round-strokes/evidence/lucide-stroke-attrs.txt`). If any drawn glyph is not round
under D2's rule, stop and escalate (that would be a real finding, not a test to loosen).

### D4. Synthetic test icons

`syntheticIcon` in the guard test gains `strokeLinecap="round"` / `strokeLinejoin="round"` on its `<svg>` by default
(matching lucide), plus optional per-svg and per-path overrides so mutations can be expressed. Existing band tests
keep their exact expected messages.

### D5. Red first and mutations

Red commit (before any implementation): the new tests, run against the unchanged helper/guard, fail; output committed
as `.txt` under the change's `evidence/`. Tests (in the guard file, through `inkBandProblems`, i.e. the real guard
path):
1. grid refusal names the glyph: synthetic `SmallGridGlyph` on `0 0 16 16` → message contains `SmallGridGlyph` and
   `viewBox`;
2. per-shape stroke-width refusal names the glyph: a path with its own `stroke-width` → contains the glyph name;
3. root `stroke-linecap="butt"` → fails naming glyph and `stroke-linecap`;
4. root `stroke-linejoin="miter"` → fails naming glyph and `stroke-linejoin`;
5. root round, a path overriding `stroke-linecap="square"` → fails;
6. root round, a path overriding `stroke-linejoin="bevel"` → fails;
7. both attributes absent everywhere → fails (absent is not round).
Each of tests 3-7 asserts the message contains BOTH the glyph name and the attribute name (`stroke-linecap` or
`stroke-linejoin`). The red run of `lucideStrokeStyle.test.ts` before the module exists is module-not-found, not a
behaviour red; the evidence says so, and mutations (b)/(c) supply the behavioural red for that file.
Plus unit tests in `lucideStrokeStyle.test.ts` covering the same rules directly (incl. `style` attribute and
`inherit`). Mutation of the implementation (each recorded red then reverted): (a) drop the try/catch wrap → tests 1–2
red; (b) make the cap/join check read only the root → tests 5–6 red; (c) treat absent as round → test 7 red.
The real-glyph test stays green on the installed lucide-react.

### D6. Runtime

Record wall time of `npm --prefix frontend test -- --testPathPatterns=IconThumbnail.inkBands` (jest's reported test
time for the file) before the change and after, in evidence. Expected negligible (one extra attribute walk per glyph).

## Risks / Trade-offs

- [lucide later sets caps/joins per shape instead of on the root] → D2 resolves per shape, so that still passes when
  round.
- [a future glyph legitimately uses a non-round join] → the guard goes red by design; the fix is to extend the ink
  model, not to loosen the check.
- [rethrow loses the stack] → `cause` keeps the original error.

## Planner Notes

- Self-approved: name at the guard boundary (D1); separate module for the precondition so `svgInkBox.ts` stays at 397
  (D2); absent = not round (D2, SVG initial values).
- Driver claims verified at planning: file sizes (397/146), no cap/join check exists, lucide defaultAttributes set
  round on the root.
