## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 4b39fefb3c8cddfc89a98a9568692fb8e7977b3e (planning artifacts untracked in the change dir).

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=task/remeasure-lucide-glyph-ink/hel-2098`.
- Installed package: `frontend/node_modules/lucide-react/package.json` version `1.89.0` in the worktree (not the main checkout).
- Ticket ACs are covered: AC1 (an upgrade cannot pass CI without re-checking) -> D1/D3 jest guard re-derives classes from the
  installed package, D6 + spec requirement place it in `frontend-jest`; AC2 (fails on a band crossing, mutation shows it) -> D3
  failure semantics + D5 mutations (set edit, synthetic narrow->wide, wide->narrow, unsupported, real package edit). The
  driver-brief "measure 1.89.0 first, fix if crossed, show 390 px both themes" -> D4 + tasks 1.2/1.3.
- Current code matches the design's description: `IconThumbnail.tsx` holds `WIDE_X_GLYPHS = {ScrollText, Sparkles}`,
  `WIDE_Y_GLYPHS = {Sparkles, FileText, ClipboardList}` and the comment admitting the pin "cannot see lucide moving a glyph's ink";
  `IconThumbnail.test.tsx` is 156 lines.
- jest really renders lucide (no mock): `frontend/jest.config.cjs` `moduleNameMapper` has no lucide entry; `testEnvironment: jsdom`;
  `testMatch` covers `src/**/*.test.ts(x)`, so `src/test/svgInkBox.test.ts` and `IconThumbnail.inkBands.test.tsx` match.
- The helper's element coverage fits the real shapes. I dumped the 1.89.0 `__iconData` of every drawn glyph: only `path`, `rect`,
  `circle`, `line` occur, no `transform`; paths use M/m, H/h, V/v, l, a, z (relative arcs incl. Sparkles' arcs whose extreme lies
  between endpoints, e.g. `M11.017 2.814a1 1 0 0 1 1.966 0` reaches y ~1.998, ink ~0.998, inside D3's 1-eps band). D2 covers all of
  these and fails closed on anything else.
- Stroke: no CSS overrides `stroke-width` for `.home-thumb__icon` (`HomePage.glance.css` 217-245; the only `stroke-width: 1.5` is
  `.home-spark__line` and a panels stylesheet), so lucide's default 2 read from the rendered `<svg>` is what the browser draws.
- Bands consistent with HEL-2080: archive `evidence/ink-bands-lucide-1.86.0.txt` and design.md D5 define narrow 2..22 / wide 1..23
  with ink = centreline box +-1; D3 is the same rule plus eps 0.05.
- CI: `.github/workflows/ci.yml` runs on `pull_request` to main; `frontend-jest` (3 shards via `scripts/run-jest-suites.cjs`
  `--shard`), `check:jest-shards` proves the partition; `dependabot-auto-merge.yml` runs on `workflow_run` of CI and requires
  `conclusion == 'success'`. D6 still has the executor prove #1446 actually ran it (appropriate: not assumed).
- Spec delta: `openspec/specs/home-page/spec.md` exists (sibling requirement "Preview glyphs stay inside their blocks"); the ADDED
  requirement's scenarios match D3's semantics (pass / band crossing named with glyph, axis, ink, class / outside 1..23).
- No placeholders/TBDs; no contract/schema/API impact; non-goals (no thresholds, no pin, no Dependabot config) are consistent
  across proposal/design/tasks.

### Verdict: CONFIRM

### Non-blocking notes

1. Glyph count is wrong: design Context says "12 glyphs incl. SquareDashed"; the union of `TYPE_ICONS` (6: FileText, AlignLeft,
   Image, Minus, ClipboardList, SquareDashed) and `OUTPUT_KIND_GLYPHS` (7: Table, Hash, ChartColumn, LayoutGrid, ChartGantt,
   ScrollText, Sparkles) is 13 distinct glyphs. The guard must derive the set, never hard-code a count. SquareDashed was not in
   HEL-2080's 1.86.0 table (it was added by HEL-2082), so the 1.89.0 evidence has no prior row for it; note that in the table.
2. D5 mutation (3) target: jest resolves lucide through `exports.require` -> `dist/cjs/lucide-react.js` (one bundle containing
   every icon), NOT `dist/esm/icons/scroll-text.mjs` (which is what D4's Chromium method and the Vite build read). The mutation
   must edit the scroll-text node inside `dist/cjs/lucide-react.js`, or it will stay green and look like a guard defect. Restore
   with `npm ci` as planned.
3. Corollary of 2: the guard measures the CJS bundle while production ships the ESM build. They are generated from one source,
   and D4's 1.89.0 cross-check (Chromium on ESM vs jest on CJS, within 0.05) is the evidence they agree; say so in the evidence file.
4. Path tokenizer: lucide packs numbers like `a2.4 2.4 0 0 1 1.704.706` (two numbers `1.704` `.706`) and `0-4`; SVG also allows
   packed arc flags (`a1 1 0 011 0`). Unit-test both the consecutive-decimal and packed-flag forms so the fail-closed path is
   reserved for genuinely unknown syntax.
5. eps 0.05 means ink up to 0.05 units (0.033 px at 16 px) past a band edge still classifies inside it; the CSS thresholds carry
   larger margins (13.33 -> 13.5 px, 14.67 -> 15 px), so this is safe; worth one comment line next to the constant.
