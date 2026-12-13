## Evaluation Report — Cycle 2 (evaluation-2.md)

**Reviewed commit:** HEAD 1a01f4588223f9a5a9c619a3d5817e5585af3eed (the delta since 190d16045, which evaluation-1 already
reviewed). Base is 4b39fefb3.

**Install:** the worktree's lucide-react is 1.89.0, installed by a fresh `npm ci` in cycle 1. After every mutation below I
re-ran `npm ci`, and the restored bundle is byte-identical to the original.

### Phase 1: Spec Review — PASS

The cycle-2 delta changes test code and evidence only. It closes all five non-blocking notes from skeptic-final-1.md and
evaluation-1.md:

1. **A child shape's own `stroke-width` now fails closed.**
   - `svgInkBox.ts` throws when any child carries one.
   - It has a unit test.
   - It also throws when the child's value equals the svg-level width. That is deliberately strict, and acceptable.
2. **`assertLucideGrid` is added and wired into the guard.**
   - It requires `viewBox="0 0 24 24"`, `width="24"` and `height="24"`, naming the attribute that fails.
   - It has unit tests and a guard-level test, which runs `syntheticIcon` with a 16-unit viewBox and expects a throw.
   - The real lucide icons pass it: the full suite is green.
3. **The `syntheticIcon` doc comment** now describes what the function does.
4. **The third hard-coded copy of the wide sets is removed.**
   - The guard compares only against the imported `WIDE_X_GLYPHS`/`WIDE_Y_GLYPHS`.
   - The HEL-2080 pin in `IconThumbnail.test.tsx` is unchanged.
   - AC1 and AC2 still hold through the applied-sets test. I re-proved this with mutation 2 below.
5. **Red evidence and the Sparkles comment are added.**
   - The hook-refusal note is added to `red-before-implementation.txt`.
   - `red-cycle2.txt` records the cycle-2 red run (a missing export) before implementation.
   - The `INK_EPS` comment now records Sparkles' 0.048 margin.

None of these changes reaches past the ticket.

### Phase 2: Code Review — PASS

**Gates, all run fresh by the evaluator:**

| Gate | Result |
| --- | --- |
| `npm run lint` | exit 0 |
| `npm run format:check` | clean |
| `npm run typecheck` | exit 0 |
| `npm test`, root | 133 suites / 1373 tests, all passed |
| `npm test`, frontend | 1194 suites / 12176 tests, all passed (+3 tests compared with cycle 1) |
| `npm --prefix frontend run build` | exit 0 |
| `check:jest-shards` | pass |

**Real-package mutations, run by the evaluator** on `frontend/node_modules/lucide-react/dist/cjs/lucide-react.js`, the
bundle jest loads:

1. **Child stroke width.** I added `strokeWidth: "3"` to Hash's first `<line>` node. The guard went RED with `"<line> has
   its own stroke-width, which the ink measurement does not support"`. This shows the new fail-closed path triggers on
   the real rendered package. lucide's `strokeWidth` prop renders as the `stroke-width` attribute.
2. **Band crossing.** I changed Minus from `M5 12h14` to `M2 12h17`, which moves it from narrow to wide on the x axis.
   The guard went RED with `"Minus x: ink 1.000..20.000 is wide but IconThumbnail applies narrow"`. With the recorded-set
   pin removed, the applied-sets test alone still catches the crossing.

After each mutation, `npm ci` restored the package, and `cmp` confirms the bundle is identical to the original.

**File-size rule:** `svgInkBox.ts` is 397 lines. The rule is "split any file this PR creates or grows past ~400". At 397
the file is under 400, so it **honours the rule**, but with only 3 lines to spare. This is not a defect today; see the
suggestion below. The other files are well under the limit: `svgInkBox.test.ts` is 312 lines and
`IconThumbnail.inkBands.test.tsx` is 146.

**Code quality:** no dead code, no `any` and no new dependency. The new error messages name the element or attribute
that failed.

### Phase 3: UI Review — N/A

This is a test-only change. The glyph classification has not changed: cycle 1 measured it independently with Chromium
and found every glyph in its recorded band. I started no servers.

### Overall: PASS

### Change Requests

None.

### Non-blocking Suggestions

- `svgInkBox.ts` has 3 lines of headroom under the ~400 rule. If anything more is added to it in this PR, split it first.
  The obvious seam is moving `pathBox` and its curve/arc maths into `svgPathBox.ts`, leaving `svgInkBox.ts` with the
  shape and ink code.
