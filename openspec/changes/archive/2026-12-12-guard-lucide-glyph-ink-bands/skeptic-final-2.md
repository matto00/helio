## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD: 1a01f4588223f9a5a9c619a3d5817e5585af3eed. The base was resolved live with resolve-review-base.sh: 4b39fefb3, which equals origin/main, so the branch is current. Spawn-cwd guard: READY.

### What I verified (with evidence)

**Install.** I ran my own `nice -n 19 npm ci` in the worktree's `frontend/`.
- `node_modules/lucide-react/package.json` reads 1.89.0.
- The lockfile resolves lucide-react-1.89.0.tgz.
- The sha256 of `dist/cjs/lucide-react.js` is `8856460e…cb159b19`.
- jest loads this CJS bundle: lucide's `exports` maps `node`/`require` to `dist/cjs/lucide-react.js`. No moduleNameMapper overrides it.
- I never read the main checkout's node_modules.

**Baseline green.** `npx jest --maxWorkers=3 --testPathPatterns='IconThumbnail|svgInkBox|HomePage'` gave 5 suites and 80 tests, all passed. On the four changed files:
- ESLint: zero warnings.
- Prettier: clean.
- `npm run typecheck`: exit 0.

For the full suite I rely on the evaluator's pasted evaluation-2 table: root 133/1373 and frontend 1194/12176. It is unambiguous.

**AC2: the check fails on a real installed-glyph crossing.** I ran my own mutations of the CJS bundle. The edit script is `.concertino/scratch/HEL-2098/skeptic2/mutate.cjs`. It replaces exactly one occurrence, scoped to the icon's `__iconData` block, and refuses anything ambiguous. I predicted each expected ink by hand before running.
- **A. SquareDashed, narrow to wide on y.** Edit: `M9 3h1` became `M9 2h1`. The guard went red: `SquareDashed y: ink 1.000..22.000 is wide but IconThumbnail applies narrow`.
  - In the same run I also edited FileText's top edge. The guard did not flag it, which was correct: FileText's y max is still 22, so its ink is 23 and it stays wide. That was my mis-designed mutation, not a guard miss.
- **B. Arc-math load-bearing.** Edit: SquareDashed's corner `M5 3a2 2 0 0 0-2 2` became the large-arc `…0 1 0-2 2`.
  - By hand: the centre moves to (3,3) and the arc sweeps 270°, so the geometry reaches 1 and the ink reaches 0. Measuring endpoints alone would have given 3.
  - The guard went red: `SquareDashed x: ink 0.000..22.000 reaches outside 1..23 (unsupported)`, plus the same on y.
- **C. ScrollText, wide to narrow on x.** Edits: `h12` became `h11`, and the left arc `a2 2 0 1 0-4 0` became `a1.5 1.5 0 1 0-3 0`.
  - By hand: the geometry is 3..21, so the ink is 2..22.
  - The guard went red: `ScrollText x: ink 2.000..22.000 is narrow but IconThumbnail applies wide`.
- **D. Child stroke width.** I added `strokeWidth: "4"` on Minus's path. The guard threw `<path> has its own stroke-width, which the ink measurement does not support`. It fails closed on the real package.
- **E. Icon grid.** I changed SquareDashed's icon `size: 24` to `size: 16`. lucide 1.89 derives the viewBox from `icon.size`. The guard threw `svg viewBox is "0 0 16 16" but the ink bands assume "0 0 24 24"`.
- **Restoration.** After each mutation set I ran `npm ci`. The final sha256 is again `8856460e…cb159b19`, byte-identical to the first fresh install. `git status` shows only the untracked review reports.

**Bbox math.** I read `svgInkBox.ts` in full.
- Cubic, quadratic and arc extremes are correct:
  - Cubic extremes are the roots of the derivative.
  - Quadratic extremes are at `t = (a-b)/(a-2b+c)`.
  - Arcs use SVG F.6.5 centre parameterisation with radius scale-up.
  - The arc x-extreme angle is `atan2(-ry sinφ, rx cosφ)` and the y-extreme angle is `atan2(ry cosφ, rx sinφ)`.
  - The sweep-containment test is correct.
- I checked the Sparkles arc independently. Its centre y is 2.814 + √(1 − 0.983²) = 2.99761, so the top is 1.99761 and the ink is 0.99761. That matches the evidence file's jest value of 0.9976056.
- Ink = geometry ± strokeWidth/2 is exact for round caps and joins. lucide's default attributes use those, and no app CSS overrides lucide stroke, caps or joins (grep on `src/**/*.css`).
- IconThumbnail renders `<Icon size={ICON_SIZE.md}>` with the default stroke and no LucideProvider anywhere in `src`. Rendering `<Icon />` in the guard therefore measures the same viewBox-unit stroke the app draws.
- The parser fails closed on:
  - unknown commands, elements, transforms and numbers;
  - a missing M;
  - an empty path;
  - a child stroke-width;
  - a non-24 grid.

**AC1: an upgrade cannot pass CI unchecked.**
- `ci.yml` triggers on `pull_request` to main with no paths filter.
- `frontend-jest` (3 shards) runs `npm test`.
- `jest.config.cjs` testMatch `src/**/*.test.ts(x)` picks up both new files.
- `npm run check:jest-shards` reports "every jest suite runs in exactly one shard" (1194 frontend suites).
- `gh pr checks 1446` (the Dependabot lucide bump) shows `frontend-jest (1)`, `(2)`, `(3)` and `ci-complete` all passing.
- `dependabot-auto-merge.yml` gates on `workflow_run` of CI with `conclusion == 'success'`.

**Re-measurement on 1.89.0 against the HEL-2080 bands.** The guard is green on the fresh 1.89.0 install, so every drawn glyph's derived class equals the applied WIDE_X/WIDE_Y sets. No class changed, so I started no servers. UI review is not applicable because the only production-file change is a doc comment.

**The glyph set is derived, not hard-coded.** `drawnGlyphs()` takes the union of `TYPE_ICONS` and `OUTPUT_KIND_GLYPHS` values. The guard compares against the imported sets, and no duplicate copy remains (cycle-2 claim verified in the test file).

**File lengths (limit about 400):**

| File | Lines |
| --- | --- |
| `svgInkBox.ts` | 397 |
| `svgInkBox.test.ts` | 312 |
| `IconThumbnail.inkBands.test.tsx` | 146 |
| `IconThumbnail.tsx` | 101 |

**Evidence-shaped non-evidence check.**
- The real proof of AC2 is the mutations above, which I reproduced independently, not just the evaluator's.
- The red-first runs are compile-time reds (a missing module, then a missing export). The hook-refusal note is disclosed. That is weak as behavioural red, but the mutation set covers it.
- No claim depends on mtime ordering. I found no gate defect under CON-160.

### Verdict: CONFIRM

### Non-blocking notes
- `evidence/mutations-red.txt` M3 cites a failing test "derives exactly the recorded wide sets…". 1a01f4588 removed that test, so the note now describes a test that no longer exists. A one-line annotation would keep it honest.
- A throw from `assertLucideGrid` or `svgInkBox` does not name the glyph: it says "svg viewBox is…" or "<path> has its own stroke-width…". The band-crossing messages do name it. Wrapping the per-glyph measurement to prefix `${name}:` would make an upgrade failure faster to triage.
- Ink = geometry ± h assumes round caps and joins. It does not assert `stroke-linecap`/`stroke-linejoin="round"` on the rendered svg, so a square/miter change in lucide would not fail closed. That is unlikely, and it is a cheap assertion to add later.
- `svgInkBox.ts` is at 397 of about 400 lines. Any future growth must split it.
