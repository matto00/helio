## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Deliverable: HEL-1965 (sub-wave 3a, features/panels). Reviewed at HEAD 64a64faed9bda0b88a4309e060c816e04a363a05.
That is the base: there are no commits yet and the change dir is untracked. I formed my view before reading
skeptic-design-1.md.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/split-panels-files-over-400/HEL-1965`.
- **Inventory:** `git ls-files frontend/src/features/panels | xargs wc -l` returns 27 files over 400 lines: the
  4,051-line JSON fixture plus 26 files totalling 16,389 lines. The names and counts match design.md's Context and
  HEL-1965 (Linear) exactly.
- **Round-1 CRs are really resolved, not just re-worded:**
  - CR1: D6(b) now has a per-part check of file-level setup, with a red proof.
  - CR2: `buildChartOption.ts` moved to the plumbing class, and the slice is compared at leaf level with the
    builder shells pre-declared.
  - CR3: `evidence/split-map.txt` exists, and new part names must not equal any existing path.
  - CR4: D3 now says comments inside the CSS stay verbatim.
  - The round-1 notes on the sessionResetGuard, the focus-ring grouping, the line citations and the probe/build
    alignment were all taken up.
- **Name pins:** I grepped every source file's path and basename across frontend, scripts, e2e, .github,
  package.json, .husky, helio-mcp, backend, schemas and docs, and every `readFileSync`/`readdirSync` user under
  frontend/src and scripts.
  - D5's list is complete for files that are read by path. Extra hits:
    - `PanelFullscreenOverlay.test.tsx:221` asserts `import type { PanelDataResult } from "../hooks/usePanelData"`.
      The facade rule satisfies it, because the type stays exported from `usePanelData.ts`.
    - `check-schema-drift/panel-types.mjs`, `warmListeners.test.ts:265-277`, `DashboardRefreshLine.test.tsx:126`,
      `tokenAuditSweep` (SWEPT_FILES) and `elevationTokenGuard` (pins by file) name no file in scope.
    - `check-tokens.mjs:93` is a documentation string, not a check.
  - `crossFilterTrigger.sourceScan.test.ts:11-39` was confirmed, including its `/test/` skip. `setCrossFilter` is
    named only at `panelsSlice.ts:253` and `:520`, never in `extraReducers`.
- **D4's split rule tested against the actual describe structure:** I ran grep over the 18 test files for top-level
  and nested `describe` blocks, `it`/`test` calls and hooks. See CR1.
- **D3's entry shape tested against the CSS guards' parsers:**
  - `focusRingTokenGuard.css.test.ts:471-481` (`extractRules`) and `test/cssHoverGating.ts:32-61` (`parseRules`, used
    by `featureHoverGating.css.test.ts:66`) were read in full.
  - Both logics were replicated verbatim in a scratch probe, `.concertino/scratch/HEL-1947/skeptic-design-2/probe-import-prelude.mjs`.
  - The probe's output is quoted in CR2.
  - No other test under frontend/src uses that prelude logic. A `git grep` for `startsWith("@")` returns only these
    two files.
- **buildChartOption locals:** `buildChartOption.ts:336-424` was read. See CR3.
- **Precedent:** the repo's existing split stylesheet, `PanelDetailModal.{,binding,sections,appearance,mobile}.css`,
  is wired with side-effect `import` lines in `PanelDetailModal.tsx:4-8`. No `frontend/src` stylesheet uses CSS
  `@import` today (`git grep "@import" -- 'frontend/src/**/*.css'` returns 0 hits).

### Verdict: REFUTE

The scope, the fixture exclusion, the source-module facades, the export-surface, runtime and build-CSS proofs, and
the pin list hold up against ground truth. Two defects remain in the parts of the plan that replace red-first, and
one decision is stated wrongly enough to trip a literal executor:

- One proof can only see file-level setup, but six of the 18 files need a describe that is itself split. In that
  case a correct split fails the proof and a broken one passes it.
- The CSS entry shape blinds two existing guards.

All three fixes are text-only.

### Change Requests

1. **D4 and D6(b) do not cover a describe that must be split. In that case D6(b) is inverted: a correct split goes
   red and a broken one stays green.**
   - **The files affected.** Ground truth shows six of the 18 test files cannot reach 400 lines without splitting one
     top-level describe across parts:
     - `PanelList.test.tsx`: `describe("PanelList")` runs :128 to about :1073, with a describe-level `beforeEach` at
       :129.
     - `PanelGrid.test.tsx`: `describe("PanelGrid")` runs :139 to :872, with a describe-level `beforeEach` at :140
       that calls `jest.useFakeTimers()`, and an `afterEach` at :151.
     - `panelsSlice.test.ts`: :40 to :1013.
     - `usePanelData.test.ts`: `beforeEach` at :65.
     - `OutputPicker.test.tsx`: one describe, :92 to :664, with a `beforeEach` at :93 that stubs `showModal`/`close`
       and resets mocks, and with **no nested describes at all**.
     - `FormPanelView.test.tsx`: the "compact single-counter-field layout" describe runs :350 to :1210 (about 860
       lines). It holds describe-level `const counterConfig`, `counterSchemaFields`, a `beforeEach` at :362 and an
       `async function renderCompact()` that the `it`s call, and it has **no nested describes**.
     - `FormFieldControl.test.tsx`: the describe runs :35 to :466 and is flat except for a 40-line nested describe at
       :426.
   - **The rule cannot be followed.** D4's only rule, "split by its nested describes, its header repeated", cannot be
     applied to the flat describes. D4 gives no rule for which describe-scoped setup each part repeats: hooks,
     `let`/`const` and helper functions such as `renderCompact`.
   - **D6(b)'s per-part check is file-level only.** It checks "file-level setup leaves", so it never looks at a
     split describe's hooks.
   - **The multiset check gets it backwards.** It keys leaves by the header text, and that text is byte-identical in
     every part, so all parts' leaves fall into one bucket:
     - If part 2 drops `PanelGrid`'s `beforeEach` (fake timers, mock resets), the count stays at base's 1, and the
       check passes.
     - If part 2 repeats it correctly, the count becomes 2, and that is not one of D6(b)'s allowed differences, so
       the check fails.
     - This is the round-1 CR1 hole one level down, now in the opposite direction.
   - **Required changes:**
     - (a) D4 states how to split a describe over about 400 lines that has no usable nested describes. The `it`/`test`
       list is cut between calls, in order, and the describe header is repeated byte-identically.
     - (b) D4 lists what each part repeats verbatim for every describe it re-opens. That is every hook, `let`/`const`
       and helper function declared directly in that describe's scope (and in each enclosing describe's scope) that
       the part's tests or hooks reach. Describe-scoped helpers are repeated in place, never hoisted into a `test/`
       module, because hoisting changes their scope chain.
     - (c) D6(b)'s per-part check covers the setup of every re-opened describe, not only the file level. It also
       requires the per-scope setup set to equal the original's, with any omission listed in `serial-check.txt`.
     - (d) D6(b)'s multiset check treats those repeats as allowed, each byte-identical to base, the same way it treats
       file-level repeats.
     - (e) The red proof gains a third arm: delete a describe-level `beforeEach` from one part of a split describe
       while another part keeps it, and the per-part check reports it.
     - (f) `split-map.txt` (or a sibling file) also maps each new `features/panels/test/` helper module to the one
       original it came from. D6(b) currently says it groups "the original plus its parts plus any new helper
       module", but the map defined in D4 lists only test files.

2. **D3's entry shape (`@import` lines followed by "the LAST block of rules") makes two whole-tree CSS guards skip
   rules. That blinds a guard, which D5 forbids.**
   - Both parsers take everything up to the first `{` as the first rule's prelude:
     - `focusRingTokenGuard.css.test.ts:473-477` (`/([^{}]+)\{([^{}]*)\}/` then `if (selectorText.startsWith("@")) continue`).
     - `test/cssHoverGating.ts:45-54` (prelude starting with `@` is recursed only for `@media|@supports|@container|@layer`, else dropped).
   - With `@import` lines in front, that prelude starts with `@import` and the rule is discarded. The scratch probe,
     which replicates both functions verbatim, printed:
     ```
     focusRing extractRules base : [".a:focus-visible",".b:hover"]
     focusRing extractRules entry: [".b:hover"]
     hover parseRules base       : [{"selectors":".a:focus-visible","ancestors":[]},{"selectors":".b:hover","ancestors":[]}]
     hover parseRules entry      : [{"selectors":".b:hover","ancestors":[]}]
     hover parseRules entry+@container: []
     ```
   - So the first tail rule after the imports is invisible to the focus-ring guard. If the tail starts with an
     `@container`/`@media` block (`PanelGrid.css`'s last block is `@container panel-card (min-width: 420px) and
     (min-height: 280px)`), the hover-gating guard drops that entire block.
   - Nothing fails, so D5's check ("confirms each such guard's glob picks the parts up") would not notice. The file is
     picked up; only its parse is wrong.
   - **Required.** Choose one of these and state it in D3:
     - (a) The entry contains only `@import` lines (plus at most a header comment), with every rule in a part. The
       entry then has no rule for either guard to drop. D3's concatenation proof and D6(f) adjust accordingly.
     - (b) Use the repo's own precedent, side-effect `import "./<Stem>.<topic>.css"` lines in the importing
       component(s), as `PanelDetailModal.tsx:4-8` does. This is simple for `PanelContent.css`, which has one
       importer. D6(f) still proves the order.
   - Either way, add a D6(f)/D5 check that would catch a parse-level blind spot. For both whole-tree parsers (the
     focus-ring `extractRules` and the hover `parseRules`), the rule count over the entry plus every part must equal
     the count over the base file. Show this check red once with the current "imports + tail" shape, which fails it as
     the probe shows.
   - The design should also name the `PanelDetailModal` precedent and say why it does not follow it, if it does not.

3. **D2's buildChartOption text pins the extracted function's parameters to "exactly those locals" (`built`,
   `effectiveCompact`, `overlayApplied`, `legendOpt`, `chartType`), and that list is wrong.**
   - The compact pass at `buildChartOption.ts:342-418` also reads:
     - `isPie` (:360, `if (effectiveCompact && !isPie)`);
     - `compactLegendShown` (:343, :367), which is computed inside the range;
     - `measuredPieLegendOverlap` (:336), if the move starts at the `hideLegendForMeasuredSize` block.
   - A literal executor must either break the "exactly" rule or recompute `isPie` as `chartType === "pie"` inside the
     new module. The second option is a non-verbatim rewrite, and an evaluator would flag either one.
   - **Required.** Give D2 the exact line range that moves (for example :334-418 or :342-418) and the complete
     parameter list derived from it. Alternatively, replace "exactly those locals" with "exactly the locals the moved
     range reads, enumerated in `allowed-diffs.txt`".

### Non-blocking notes

- A CSS side-effect `import` that moves from `PanelList.tsx` (or any facade) into an extracted module can reorder
  the bundle's CSS. D6(f) would catch it, but a sentence in D2 would save the executor a round: side-effect CSS
  imports stay in the facade.
- react-hooks v7 lint rules (for example the one about reading refs) can fire on a hook extracted from `PanelList`
  or `usePanelData` that receives a ref as a parameter. Gate (d) catches this. Expect it, and keep any fix inside
  the plumbing class with every change listed.
- `PanelCard.crossFilterServer.test.tsx` has about 175 lines of file-level setup before a 337-line describe. Moving
  shared file-level fixtures into `test/` (D4) is the natural route there. That case is fine as designed.
- This is still a large load for one sonnet run. The committed groups make resuming cheap.

### Gate defect check (CON-160)

No mtime-based evidence was relied on. The probe evidence is self-authenticating: a verbatim replica plus its output,
quoted above.
