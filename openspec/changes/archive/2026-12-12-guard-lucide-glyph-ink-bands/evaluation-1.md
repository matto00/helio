## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed commit: 190d16045c26e55f110748ab81440803320efb29 (single commit on top of base 4b39fefb3, resolved live with
resolve-review-base.sh). Gates and measurements were run by the evaluator on a fresh `npm ci` (root and frontend) in the
worktree. The worktree's installed lucide-react is 1.89.0 (`frontend/node_modules/lucide-react/package.json`, and the
lockfile resolves to 1.89.0).

### Phase 1: Spec Review — PASS
- AC1 (an upgrade cannot pass CI without re-checking the sets): PASS. `IconThumbnail.inkBands.test.tsx` renders each drawn
  glyph from the installed package (the set is derived as `TYPE_ICONS` ∪ `OUTPUT_KIND_GLYPHS`, 13 glyphs) and compares
  the derived classes with `WIDE_X_GLYPHS`/`WIDE_Y_GLYPHS`. CI coverage was checked independently:
  - `ci.yml` runs on `pull_request` to main.
  - `gh pr checks 1446` (the Dependabot lucide bump) shows `frontend-jest (1)`/`(2)`/`(3)` and `ci-complete` passing.
  - `dependabot-auto-merge.yml` merges only when `workflow_run.conclusion == 'success'`.
  - `testMatch` is `src/**/*.test.ts(x)`, and `npm run check:jest-shards` passes ("every jest suite runs in exactly one
    shard").
- AC2 (fails on a band crossing, shown by mutation): PASS. Evaluator mutations are below.
- Driver brief "measure 1.89.0 first": PASS. The evaluator measured independently with a separate script
  (`/home/matt/Development/helio/.concertino/scratch/HEL-2098/eval-measure.mjs`). It runs Chromium `getBBox` over the
  WORKTREE's `dist/esm/icons/*.mjs` `__iconData` and adds ±1 for the stroke:

  | glyph | x | y | class |
  | --- | --- | --- | --- |
  | table | 2..22 | 2..22 | narrow |
  | hash | 3..21 | 2..22 | narrow |
  | chart-column | 2..22 | 2..22 | narrow |
  | layout-grid | 2..22 | 2..22 | narrow |
  | chart-gantt | 2..22 | 2..22 | narrow |
  | scroll-text | 1..23 | 2..22 | WIDE-x |
  | sparkles | 0.9976..23.0024 | 0.9976..23.0024 | WIDE-x and WIDE-y |
  | image | 2..22 | 2..22 | narrow |
  | text-align-start (AlignLeft) | 2..22 | 4..20 | narrow |
  | minus | 4..20 | 11..13 | narrow |
  | file-text | 3..21 | 1..23 | WIDE-y |
  | clipboard-list | 3..21 | 1..23 | WIDE-y |
  | square-dashed | 2..22 | 2..22 | narrow |

  This matches the executor's evidence table and the applied sets exactly. No glyph crossed a band, so there is no
  classification change and Phase 3 is not triggered.
- Tasks: all checked, and each matches the diff. No scope creep: the only app-file change is a comment in
  `IconThumbnail.tsx`. The spec delta (`specs/home-page/spec.md`) matches the behaviour.
- CONSTRAINTS (workflow-state): empty. The driver constraints were honoured by this review.

### Phase 2: Code Review — PASS
Gates, all run fresh by the evaluator:

| Gate | Result |
| --- | --- |
| `npm run lint` | exit 0 |
| `npm run format:check` | clean |
| `npm run typecheck` | exit 0 |
| `npm test`, root | 133 suites / 1373 tests passed |
| `npm test`, frontend | 1194 suites / 12173 tests passed |
| `npm --prefix frontend run build` | exit 0 |
| `check:jest-shards` | pass |

`svgInkBox` does not appear in `frontend/dist`, so the helper is not bundled.

Helper correctness (`frontend/src/test/svgInkBox.ts`):
- **Arcs:** follow F.6.5 correctly.
  - Lambda radius scale-up and centre sign `(fa === fs ? -1 : 1)` are correct.
  - The theta1/theta2 and sweep adjustment are correct.
  - The x-extremum angle `atan2(-ry sinφ, rx cosφ)` and the y-extremum angle `atan2(ry cosφ, rx sinφ)` are correct, both
    with +π, and they are filtered by the swept range.
  - Degenerate cases are handled: equal endpoints and zero radius.
  - The rotated-ellipse unit test (`2 - √3`) checks out by hand.
- **Curves:** cubic derivative roots and quadratic extremum are correct. S/T reflection resets after a non-matching
  command.
- **Number parsing:** the sticky regex handles packed numbers (`1.704.706`, sign-as-separator, exponents). Packed arc
  flags are read one character at a time (`011`). An implicit lineto after M/m is handled.
- **Fail-closed:** unknown commands, a missing number, a path that does not start with M, transforms, unknown elements,
  strict attribute numbers (units throw) and an empty svg all throw.
- **Cross-check:** the jest numbers agree with real Chromium on all 13 glyphs, in the executor's evidence and in the
  evaluator's independent table above.

Evaluator mutations on the REAL installed package (`dist/cjs/lucide-react.js`, the bundle jest resolves, confirmed via
`require.resolve`):
1. Minus `M5 12h14` -> `M2 12h17`, a genuine narrow -> wide crossing (not "unsupported"). RED:
   `"Minus x: ink 1.000..20.000 is wide but IconThumbnail applies narrow"`. The recorded-sets test also went red
   (wide-x gained Minus).
2. A `transform: "scale(2)"` attribute added to Minus's path. RED, fail-closed:
   `"<path> has a transform, which the ink measurement does not support"`.

After both, `npm ci` restored the package. The bundle is byte-identical to the pre-mutation copy (`cmp`), and the
mutation strings count 0.

C12 red-first: `evidence/red-before-implementation.txt` is the run against a missing `svgInkBox` module, so it is a
compile red. Behavioural reds are recorded in `evidence/mutations-red.txt` (set edit, real scroll-text package edit) and
in the synthetic crossing tests. Per the brief, the pre-commit hook refused the tests-only commit, so the red run was
kept as .txt and committed with the implementation. This is acceptable under C12.

File sizes: `svgInkBox.ts` 371, `svgInkBox.test.ts` 279, `inkBands.test.tsx` 148. All are under about 400.

No dead code, no `any`, no new dependency, and the code is in keeping with the existing jest-helper directory
(`frontend/src/test/`).

### Phase 3: UI Review — N/A
This is a test-only change plus one comment edit in `IconThumbnail.tsx`. Independent measurement shows no
classification change, so there was nothing to render. Per the orchestrator's instruction, no servers were started.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- `evidence/red-before-implementation.txt` does not record that the pre-commit hook refused the tests-only red commit.
  C12 asks to "say so". Add one line there, or in the PR body, stating it.
- `IconThumbnail.inkBands.test.tsx:62`: the `syntheticIcon` doc comment ("spans x1..x2 at the vertical middle and
  y1..y2 ...") does not describe the function, which takes an arbitrary `d`. Reword it to "A synthetic icon drawing the
  single path `d` with lucide's stroke width 2."
- `svgInkBox.ts:364-370`: a child element's own `stroke-width` attribute is silently ignored, because only the `<svg>`'s
  value is read. lucide does not emit one today (Chromium ±1 agrees on all glyphs). Throwing when a child carries
  `stroke-width` would keep the helper fully fail-closed.
- `IconThumbnail.inkBands.test.tsx:99-100` hard-codes the wide sets a third time, alongside `IconThumbnail.tsx` and the
  HEL-2080 pin in `IconThumbnail.test.tsx`. A future legitimate reclassification must edit all three. This is
  acceptable as a "still the HEL-2080 result" pin, but consider dropping it, since the applied-sets test already
  enforces equality.
