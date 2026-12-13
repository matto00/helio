## Skeptic Report — design gate (round 1, skeptic-design-1.md)

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` -> `READY ambient=.../scratch/driver branch=task/glyph-ink-guard-caps/HEL-2116`.
- Read ticket.md, proposal.md, design.md, tasks.md, specs/home-page/spec.md, and the lane constraints file.
- Ground truth for the guard: `frontend/src/features/home/ui/IconThumbnail.inkBands.test.tsx` (146 lines).
  `inkBandProblems` calls `assertLucideGrid(svg)` (line 38) then `svgInkBox(svg)` (line 39) with no glyph context.
  `${name} rendered no <svg>` (line 37) is the one throw that already names the glyph. The existing grid test
  (lines 94-98) matches only `/viewBox is "0 0 16 16"/`, so a `${name}: ` prefix does not break it.
- `frontend/src/test/svgInkBox.ts` is 397 lines. Its throw sites (lines 49, 180-205, 284-297, 306-356, 374, 385,
  390) name the attribute or command but never the glyph. The file does not read `stroke-linecap`/`-linejoin`
  anywhere (grep). That confirms both gaps the ticket describes.
- D1 (rethrow at the guard boundary): sound. Every refusal, geometry ones included, passes through one point in
  `inkBandProblems`, so a single wrap covers them all without changing helper messages or `svgInkBox.test.ts`.
  Threading a name through `shapeBox`/`parsePath`/`attr`/`strictNumber` would touch about 15 throw sites in a file
  with 3 lines of headroom. `new Error(msg, { cause })` typechecks: frontend tsconfig `target` is `ES2022`.
- D2 (effective value per shape; absent = not round): correct per SVG. The `stroke-linecap` and `stroke-linejoin`
  initial values are `butt` and `miter`, and both properties inherit. The installed lucide-react (stale main checkout,
  1.75.0) gives the mechanism: `shared/src/build/defaultAttributes.mjs` sets `'stroke-linecap': 'round'` and
  `'stroke-linejoin': 'round'` on the root. `buildLucideIconForReact.mjs` maps them to `strokeLinecap`/`strokeLinejoin`,
  so the DOM gets `stroke-linecap="round"` on `<svg>`. `buildLucideIconNode.mjs` passes each child's icon-node attrs
  through verbatim, so a future per-shape cap would land on the child, where D2 looks. No 1.75 icon sets a per-shape
  cap (grep of `dist/esm/icons`, 0 hits). D3 re-records this on the version `npm ci` installs (^1.89.0) and escalates
  on a mismatch, which handles the version gap correctly.
- Other cap/join vectors I checked: `style` attribute (D2 fails closed on it); CSS classes (non-goal, and jsdom
  applies no stylesheet; HEL-2098 D1 precedent); `<g>` inheritance and `<marker>`/`<defs>` (any non-shape child is
  already refused by `shapeBox`'s default branch, so a marker definition cannot be present; only an external-document
  `marker-*` URL could slip by, which is negligible); `paint-order` (changes stacking, not extent);
  `stroke-miterlimit` (irrelevant once the join must be round); `inherit` (failing closed is conservative and fine).
  `vector-effect` is the one real extra vector: lucide-react 1.75 has a `nonScalingStroke` prop/context that adds
  `vector-effect="non-scaling-stroke"` to every child (`buildLucideIconNode.mjs:57`). The guard renders `<Icon />`
  with no props and no provider, and `frontend/src` has no `LucideProvider`/`nonScalingStroke`/`absoluteStrokeWidth`
  use (grep, 0 hits). So it is outside this ticket's AC; see the notes.
- D5 (red first and mutations) proves both ACs. On the unchanged guard: tests 1-2 go red because the message lacks
  the glyph name (AC1), and tests 3-7 go red because no cap/join check exists, so `inkBandProblems` returns without
  throwing (AC2; this is the "remove the check entirely" mutation). Mutation (a) re-proves AC1 against the
  implementation; (b) and (c) cover the two plausible wrong implementations (root-only, absent-as-round). A
  child-only mutation (ignoring the root) would turn the real-glyph test red, because lucide sets caps only on the
  root, so that direction is covered too.
- Spec delta: diffed the MODIFIED requirement against `openspec/specs/home-page/spec.md`. All existing text and
  scenarios are kept verbatim; only the new sentences and two scenarios are added. No API or schema contract applies
  (test-only change).
- Scope: both ACs are covered by tasks 2.1, 3.1 and 3.2. The extras (unit test module, runtime record) are small and
  justified. The fix-in-PR file-length rule is handled by the new module (D2, task 3.4).

### Verdict: CONFIRM

### Non-blocking notes

1. Tests 5-7 in D5 only say "fails". Have each of tests 3-7 assert the glyph name and the attribute
   (`stroke-linecap` or `stroke-linejoin`), as the new spec scenario requires ("names the glyph and the attribute").
   Otherwise mutation (a) proves naming only for the grid and stroke-width paths.
2. Before implementation, the red run of `lucideStrokeStyle.test.ts` fails with module-not-found rather than on
   behaviour. That is acceptable because mutations (b) and (c) supply the behavioural red, but say so in the evidence
   so nobody reads it as a behaviour red.
3. Design's "lucide-react's `dist/esm/shared/src/build/defaultAttributes.mjs` sets `\"stroke-linecap\"`" is accurate.
   Rendering goes through the camelCase map in `buildLucideIconForReact.mjs`. D3's DOM recording is the right ground
   truth either way.
4. Optional hardening, not required by the ACs: `vector-effect="non-scaling-stroke"` (lucide's `nonScalingStroke`)
   also breaks the "half stroke in grid units" model whenever the render size is not 24. Failing closed on any
   `vector-effect` in `assertRoundStrokes` costs one line. If it is not done here, consider a follow-up per the
   CONTRIBUTING follow-up policy.
5. A case-variant such as `ROUND` is valid CSS but fails the exact-`round` match. This is conservative and acceptable.
