## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: 190d16045c26e55f110748ab81440803320efb29. The base was resolved live with resolve-review-base.sh as
4b39fefb3. The diff is one commit. Its only app-file change is the comment in `IconThumbnail.tsx`. It also adds the
test-only helper `frontend/src/test/svgInkBox.ts`, its unit tests, and the guard `IconThumbnail.inkBands.test.tsx`.
Scratch files are under `/home/matt/Development/helio/.concertino/scratch/HEL-2098/skeptic/`.

### What I verified (with evidence)

- **Spawn-cwd guard:** `READY ambient=/home/matt/Development/helio branch=task/remeasure-lucide-glyph-ink/hel-2098`.
- **Fresh install:** I ran `nice -n 19 npm ci` in the worktree's `frontend/`. The installed lucide-react is `1.89.0`.
  `require.resolve('lucide-react')` points to the worktree's `frontend/node_modules/lucide-react/dist/cjs/lucide-react.js`.
  The bundle's sha256 is `8856460e9616487524163e8622cf4e87bef0c3eb0528d6dc3edbd9d2cb159b19`.
- **No mock hides the package:** `jest.config.cjs` has no `moduleNameMapper` entry for lucide-react. `jest.setup.ts`
  does not mock lucide. No test file `jest.mock`s lucide-react. So the guard renders the real installed CJS bundle.
- **Baseline:** I ran `npx jest --maxWorkers=3` on `IconThumbnail.inkBands.test.tsx`, `svgInkBox.test.ts` and
  `IconThumbnail.test.tsx`. Result: `Test Suites: 3 passed, 3 total`, `Tests: 51 passed, 51 total`.
- **AC2, my own mutations of the real bundle jest loads:**
  - Scope: two band crossings, one in each direction, on glyphs the executor and evaluator did not mutate. I
    anchored each edit to its icon's `name:` block, and the script (`skeptic/mutate.cjs`) checks that each edit matches
    exactly once.
  - Mutation 1, narrow to wide: Table's rect y changed from 3..21 to 2..22.
  - Mutation 2, wide to narrow: ClipboardList's rect y changed from 2 to 3, and the frame's `v14` changed to `v13`.
  - The mutated bundle's sha256 was `77913e58...`. I ran the guard with `--no-cache`. It went RED with exactly the
    crossings named:
    - `"ClipboardList y: ink 2.000..22.000 is narrow but IconThumbnail applies wide"`
    - `"Table y: ink 1.000..23.000 is wide but IconThumbnail applies narrow"`
    - The recorded-sets test also failed: ClipboardList was dropped and Table was added.
    - Totals: `Tests: 3 failed, 4 passed, 7 total`.
  - Restoration: `npm ci` brought the bundle back to sha256 `8856460e...`, byte-identical to the pre-mutation hash.
    The three suites are green again (51/51), and `git status` shows no tracked change.
- **The bbox math, checked independently:**
  - **Fuzz against Chromium:** `skeptic/fuzz.cjs` transpiles `svgInkBox.ts` and compares `pathBox` with headless
    Chromium `getBBox`. I launched my own Playwright process, not the shared MCP browser. The input was 3001 random
    paths mixing C/c/S/q/T/A/a/l/z/m/h. They include packed arc flags (`a… 0110.154`), sign-as-separator numbers,
    implicit commands, and the real Sparkles path.
    - Result: 0 throws.
    - At icon scale (box inside -2..26), the worst difference is 9.7e-3, which is under ε = 0.05.
  - **The worst case is Chromium's error, not the helper's:**
    - The case is a degenerate, radius-scaled arc (ry 0.272, lambda > 1).
    - I brute-force sampled it with 2M points along the half-ellipse (`skeptic/arccheck.cjs`). That gives minX 2.5977
      and minY 1.6609, which match the helper exactly. Chromium gave 2.5880 and 1.6539.
  - **Arc extrema are load-bearing in the green run:**
    - Sparkles' ink reaches 0.9976 on both axes only through its `a1 1 0 0 1 1.966 0`-style arc extrema.
    - If only endpoints were counted, its ink would be 1.814, which is narrow, and the guard would fail on main.
    - The green baseline therefore exercises the arc code on real data.
- **Fail-closed paths:** read in the code. Unknown element, unknown command, `transform`, non-numeric attribute and an
  empty svg all throw. The evaluator's transform mutation went red. An unnamed glyph (no `displayName`) would make
  `glyphs.has("ScrollText")` fail loudly.
- **1.89.0 leaves every class unchanged:** confirmed by the green baseline on the fresh 1.89.0 install. The guard checks
  every drawn glyph, all 13 (`TYPE_ICONS` ∪ `OUTPUT_KIND_GLYPHS`), and its applied-sets test passed. That agrees with
  the executor's and evaluator's Chromium tables. There is no classification change, so there is no UI change and I
  started no servers.
- **CI on Dependabot PRs:**
  - `ci.yml` runs on `pull_request` to main with no path filter.
  - The `frontend-jest` job runs `npm ci`, `npm --prefix frontend ci` and `npm test` over 3 shards. It is in
    `ci-complete`'s `needs` (line 980).
  - `npm run check:jest-shards` reports "every jest suite runs in exactly one shard", with 1194 frontend suites.
  - `gh pr checks 1446` covers the lucide 1.86.0 to 1.89.0 bump (author `app/dependabot`, files
    `frontend/package.json` and `package-lock.json`). It shows `frontend-jest (1)`, `(2)` and `(3)` and `ci-complete`
    passing.
  - The guard measures the lockfile-installed version, which is exactly what a Dependabot bump changes.
- **AC1:** traced to `IconThumbnail.inkBands.test.tsx:83-85`. That test re-derives both sets from the installed package
  and compares them with `WIDE_X_GLYPHS`/`WIDE_Y_GLYPHS`, and it runs in the CI job above.
- **AC2:** traced to the same test plus the synthetic crossings at `:103-147`, and to my real-package mutation above.
- **Gates (fresh):**
  - `npm run lint`: exit 0.
  - `npm run typecheck`: exit 0.
  - Prettier `--check` on every changed file: clean.
  - File lengths are 371, 279 and 148 lines, all under about 400.
  - `svgInkBox` is imported only by test files, so it is not in the app bundle.
- **Evidence-shaped non-evidence check:**
  - `red-before-implementation.txt` is a compile red (the module is missing), not a behavioural red. The behavioural
    reds are the mutation runs, which both earlier agents and I reproduced on the real package.
  - No claim here rests on mtime or directory ordering. My restoration proof is a content hash. No gate defect to
    record.

### Verdict: CONFIRM

### Non-blocking notes

- **Child `stroke-width` is ignored:** `svgInkBox.ts:364-370` reads stroke width only from `<svg>`, so a child's own
  `stroke-width` would be silently ignored. Throwing on one would keep the helper fully fail-closed. The evaluator noted
  this too.
- **`viewBox` is not checked:** the guard assumes lucide's 24-unit `viewBox`. Asserting `viewBox="0 0 24 24"` on the
  rendered svg would catch a grid change.
- **Wrong doc comment:** the `syntheticIcon` doc comment (`IconThumbnail.inkBands.test.tsx:62`) does not describe the
  function.
- **A third copy of the sets:** `:99-100` hard-codes the wide sets again. A legitimate reclassification must then edit
  three places.
- **Thin margin on Sparkles:** Sparkles' ink (0.9976) is only 0.048 inside ε of "unsupported". That is correct as
  designed, but a future sub-0.05 lucide nudge could flip it to "unsupported" and need a judgement call.
