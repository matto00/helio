## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Deliverable: HEL-1965 (sub-wave 3a, features/panels). Reviewed at HEAD 64a64faed9bda0b88a4309e060c816e04a363a05
(the base; no commits, change dir untracked). I formed my own view before reading skeptic-design-1.md and -2.md.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/split-panels-files-over-400/HEL-1965`.
- **Tickets:** HEL-1965 (Linear) states 26 files and 16,389 lines, the JSON fixture exclusion, HEL-1885, the PanelList
  folds and the outputsService comment fix. All of these match ticket.md, proposal.md and design.md. A `grep` of the
  change dir for the parent epic's number returns 0 hits.
- **The import-only CSS entry (D3), checked against every whole-tree CSS reader.** I listed every test and script that
  walks `*.css` (`git grep` for `endsWith(".css")` and similar): focusRingTokenGuard, featureHoverGating,
  sharedHoverGating, pipelineHoverGating (via `test/cssHoverGating.ts`), motionTokenGuard, elevationTokenGuard,
  accentTextClosureGuard, accentTextSourceSyncGuard, reducedMotionScopeGuard and `scripts/check-tokens.mjs`. For each
  one I read the parse it applies:
  - **Rule parsers.** focusRing `extractRules` (:471-481) and `parseRules` (`cssHoverGating.ts:32-61`) see no `{` in an
    import-only entry, so the entry yields no rules and blinds nothing. Both callers strip comments first
    (`collectAllDeclarations` :500-517, `featureHoverGating.css.test.ts:62`), so a part's new header comment does not
    change a selector prelude. D3's parser-parity proof is therefore not red by construction.
  - **reducedMotionScopeGuard.** It is per-file (a `prefers-reduced-motion` block needs its Off twin in the same file),
    and its `it.each` titles are file paths. That would change D6(a)'s title multiset, but neither stylesheet contains
    `prefers-reduced-motion` or `data-motion` (grep: 0 hits), so it does not apply.
  - **Exact counts.** No guard asserts an exact stylesheet count; all use floors (`> 100`, `>= 110`, ...).
  - **Allowlists.** elevationTokenGuard's per-file allowlist and featureHoverGating's REVEAL_ALLOWLIST name neither
    file.
  - **themeParityGuard and check-tokens.** themeParityGuard reads only `theme.css`. check-tokens builds a global
    definition set, which an entry with no `var()` and no declarations cannot change.
  - **Tools.** Prettier formats `@import` normally. ESLint does not lint CSS. jest maps `.css` to `styleMock`
    (`jest.config.cjs:11`). `vite.config.ts` has no custom CSS transformer, and D6(f)'s base/head built-CSS compare
    is the backstop.
  - Conclusion: the import-only entry neither trips nor blinds any guard, lint or build step I could find.
- **Name pins (D5).** `git grep` for `PanelContent.css`/`PanelGrid.css` across the repo (outside the archive) finds
  exactly the path readers D5 lists: three PanelContent readers, `PanelGrid.css.test.ts:8` and
  `motionTokenGuard.css.test.ts:168-171`. Everything else is a comment with no line number (left alone by D5's rule),
  `docs/contrast-audit.md:207` (historical, excluded), or `PanelContent.css:396` (kept verbatim by D3). A
  source-module grep finds only the pins D5 names: `sourceScan:38`, `check-tokens.mjs:93` (a documentation string)
  and the line citations. `motionTokenGuard.css.test.ts` is 214 lines, so repointing it cannot push it over the
  limit.
- **Path-titled tests vs D6(a).** I checked every tree-walking test whose `it.each` titles carry a path:
  patchSetTargetKinds, chartTypes and referenceMarks walk `schemas/` only, motionPrimitiveLiterals uses a fixed list,
  and reducedMotionScopeGuard is covered above. None of the 18 test files uses `__filename`, `__dirname` or
  `readFileSync`. So D6(a)'s title multiset is not red by construction.
- **buildChartOption (D2).** I read :55-76 and :325-427. Every constant and helper the compact range uses is imported
  from siblings (`compactChartMetrics`, `heatmapHistogramOptions`, `valueAxisLabels`), so the new module needs no
  value import from the facade.
- **Round-1 and round-2 change requests: really resolved, not just re-worded.**
  - Round 1, CR1: D6(b) now has a per-part check plus red arm (2).
  - Round 1, CR2: buildChartOption is in the plumbing class, and the slice is compared at leaf level.
  - Round 1, CR3: there is a split map, and a new part name may not equal an existing path.
  - Round 1, CR4: CSS comments stay verbatim.
  - Round 2, CR1: D4 now gives a cut rule for flat describes, says what a re-opened describe repeats, and has a
    per-scope check with red arm (3) and helper mapping.
  - Round 2, CR2: the entry is import-only, with parser parity shown red once.
  - Round 2, CR3: the parameters are derived from the moved range.
  - The revisions did introduce one new contradiction (CR1 below).

### Verdict: REFUTE

The plan is close. The CSS entry shape, the name pins, the facades, the export, runtime and build-CSS proofs, and
D6(a) all hold against ground truth. One defect remains, and the round-1 revision introduced it. D4 now holds two
rules about file-level declarations that contradict each other, and D6(b)'s per-part check enforces one of them. On
the file the design itself expects to use a `test/` helper, every correct split is either red by construction or
breaks the verbatim rule. Round 1 refuted this "red by construction, so explain it away" class of defect. The fix is
text only.

### Change Requests

1. **D4's "repeat file-level setup" rule contradicts D4's "shared helpers move once, never copied" rule, and D6(b)'s
   per-part check has no category for a declaration that moved into a `test/` helper.**
   - **The two rules.**
     - D4, bullet "Each part repeats, verbatim, ...": a part repeats "file-level `let`/`const` setup the part's tests
       use".
     - D4, the next bullet: "Helpers, fixtures and constants used by two or more parts move once, verbatim, into a NEW
       helper module under `features/panels/test/` ... never copied".
     - For a file-level `const` used by two parts, the first rule says repeat it in both parts. The second says move
       it once and never copy it.
     - Wave 2's design (`archive/2026-12-02-split-scripts-e2e-files/design.md:131-136`) had only the second rule. The
       first was added here in round 1 (C6), and the two were never reconciled.
   - **D6(b) enforces the first rule.** The per-part check requires each scope's set of `let`/`const`/function
     declarations to equal the original's. Its only permitted omission is one listed with the reason "no test in that
     part reaches it".
     - A helper moved to `test/` IS reached through an import, so that listed reason would be false.
     - The check therefore fails on every part that imports a moved helper. The executor must either explain it away
       or copy, and copying violates the second rule.
   - **Concrete case at base: `ui/PanelCard.crossFilterServer.test.tsx`.**
     - File-level `let allRows` (:47) is reassigned by the file-level `beforeEach` (:104-114) and by tests (3
       assignments).
     - The `beforeEach` reaches `smallOutputRows`, `serve`, `tableOutput` and `EQ_CAPABLE` (:50-102).
     - Every part repeats that `beforeEach` (D4 never omits a hook), so every part reaches all five declarations. That
       makes them "used by two or more parts", so the second rule says move them to `test/`.
     - `allRows` cannot move verbatim: an imported binding cannot be reassigned, so a move needs a setter, which is a
       non-verbatim rewrite. `serve` reads `allRows`, so it cannot move without it.
     - Round 2's note named this exact file as the natural `test/` candidate, so the executor is likely to hit this.
   - **Required.** State one precedence rule in D4, mirror it in D6(b), and add it to the C6/C7 standing constraint.
     For example:
     - (a) Every mutable binding, and every declaration reached by a repeated hook or `jest.mock` factory, is repeated
       verbatim in each part that needs it (byte-identical; D6(b) deduplicates it).
     - (b) Only declarations outside (a) that two or more parts use (pure helpers, fixtures, constants, types) may move
       once to a new `test/` helper module, and they are never copied.
     - (c) D6(b)'s per-part, per-scope check counts a declaration as present in a part when that part imports it from
       the helper module mapped to the same original in `split-map.txt`. Only a declaration that is neither
       repeated nor imported is an "omission" needing a `serial-check.txt` entry.
     - (d) The per-part check's red proof still fails a part that drops a needed declaration without importing it. An
       optional fourth red arm shows this.

### Non-blocking notes

- **D2, buildChartOption parameter list.** The "at least" list includes `legendOpt`, but `legendOpt` is declared at
  :342, inside the range if the move starts at :334 or :342. Under D2's own governing rule ("locals the moved range
  reads and does not itself declare") it is then not a parameter. The governing rule is clear, but "at least" could
  mislead. Either drop `legendOpt` from that list or say "if the range starts after :342".
- **D6(b) deduplication.** "A setup leaf that appears in several parts counts once" would also collapse two
  byte-identical setup leaves that already share one scope at base, which gives a false red (never a false green).
  Deduplicate per part copy, not across base duplicates, or expect the executor to report it.
- **D6(e) scratch jest config.** A preset and `setupFilesAfterEach` resolve relative to `rootDir`, so the plan works.
  Copy the repo config's `moduleNameMapper` (the `.css` mock) and setup files into it, or the probe's imports of
  `types/panel.ts` and the slice may differ from the real suite's environment.
- **Size.** This is still a large load for one sonnet run. The committed groups make resuming cheap.

### Gate defect check (CON-160)

No mtime-based evidence was used. Every claim above rests on cited file lines or grep output read at
64a64faed.
