## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed tree: HEAD bc6eafd4b13225a70dfd20440a708b441165914f (= origin/main; the change dir is untracked planning output).
Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=bug/contain-list-table-overflow/hel-1026`.
Read in full: ticket.md, proposal.md, design.md, tasks.md, specs/table-scroller-containment/spec.md, workflow-state.md,
skeptic-design-1.md, skeptic-design-2.md, the premise validation, and the driver brief p1026.txt.

### What I verified (with evidence)

- **Round-2 change requests are addressed.**
  - CR1: D3 discovery now covers `overflow-y` / `overflow-block` (and `-x`/`-inline`, the two-value shorthand), cites the
    single-axis rule, and lists a parser self-test for an `overflow-y`-only rule; tasks 3.1 restates it.
  - CR2: `.panel-content--table` is the eighth uncontained scroller in Context, proposal What Changes/Impact
    (`panels/ui/PanelContent.layout.css`), D1 (host: dashboard panel grid), D2 (sticky/pinned-cell + HEL-2029
    backdrop-filter audit, screenshot on a backgrounded dashboard), tasks 1.5/2.1/2.2/2.4.
  - CR3: D3 "Mixed content" rule states how a scroller that can render a table is classified, applied explicitly to
    `.markdown-panel`; the `.pipeline-detail-page__river` note from round 2 is folded in (classify by content, record parent).
- **Discovery space re-derived.** `git grep -nE '^\s*overflow(-x|-y|-inline|-block)?\s*:\s*[^;]*(auto|scroll|overlay)' -- 'frontend/src/**/*.css'`
  = 53 hits; `overflow-(y|block)` alone = 31 (one is a comment, App.shell.css:57). Tractable for a two-list classification.
- **Candidates outside the hand inventory exist, and the design's rule already handles them.** Reading the overflow-y hits
  against `git grep -nE '<table\b' -- 'frontend/src/**/*.tsx'`:
  - `.ui-modal__body` (Modal.css:187-199) wraps tables that have no scroller of their own (`FieldDeclarationTable.tsx:123-124`,
    `InferredFieldsTable.tsx:37` render `add-source-modal__fields-table` without `__table-wrap`), so under D3's
    mixed-content rule it is a TABLE_SCROLLER — and it already declares `position: relative` (HEL-1774). It is a sixth
    already-contained scroller the Context list does not name.
  - `.output-schema-disclosure__panel` (OutputSchemaDisclosure.css:42-52, `overflow-y: auto`, no position in that rule)
    hosts a `SchemaFieldViewer` whose `fieldsContainer` may be a table (SchemaFieldViewer.tsx:17-21;
    OutputSchemaDisclosure.tsx:95); needs classification by what it actually renders.
  These do not make the plan wrong: standing constraint C1 and Context ("the guard's discovery output is the
  authoritative inventory, and any table scroller it finds that is not listed here gets the same measurement, audit,
  containment and screenshots") bind the executor to treat them exactly like the listed eight. Rounds 1 and 2 refuted
  because the discovery itself was incomplete; it no longer is.
- **Guard mechanics are sound.** Same-selector-in-same-file matching works for `.panel-content--table`, which today sits in
  a comma list (PanelContent.layout.css:86-88) and has its own later rule (:109), so a `position: relative` there satisfies
  the check; comma-list parsing has a self-test. `position: sticky` counts as containment (it establishes a containing
  block for absolute descendants), correct. Mutation proofs (three list scrollers + a fake unclassified scroller) and the
  hel2078 e2e mutation with a defined "green under mutation = finding" fallback are planned; red-first is explicit (3.1
  "before 2.2").
- **Driver brief compliance.** Premise validated first with raw measurements at 375/390/430 on `main.app-content`, not
  `document.documentElement` (D1, 1.3); existing guard proved by mutation rather than duplicated (D3, 3.3); connectors
  change limited to the comment (D4, Impact; HEL-1025 concurrent); no migration; both themes, StrictMode, running app
  (D1, 2.4); hel2010 source detail surface flagged as finding-not-flake (D1, 1.5); guard file size bound (~200 lines).
- **AC trace.** AC1 → D1/1.2-1.5; AC2 → D2/2.1-2.2 (all table scrollers, by discovery); AC3 → D3/3.1-3.3 (covers the four
  SortableTable call sites and every other table scroller); AC4 → D4/2.3. No placeholders or TBDs; no contradictions found
  between proposal, design, tasks and spec.

### Verdict: CONFIRM

### Non-blocking notes

1. Context says "five existing contained scrollers"; `.ui-modal__body` (Modal.css:194, HEL-1774) is a sixth contained
   table host. Classify it in TABLE_SCROLLERS (its tables at FieldDeclarationTable/InferredFieldsTable have no inner
   scroller); D2's "match the five existing fixes" wording is otherwise unaffected.
2. `.output-schema-disclosure__panel` is a likely additional uncontained table host (SchemaFieldViewer table mode); per C1
   it gets the full measure/audit/contain/screenshot treatment if it renders a table.
3. Task 3.4 runs only jest/lint/typecheck/format. Since the change puts `position: relative` on eight-plus surfaces, run the
   e2e specs that already cover them before handing to the evaluator: `hel2010-source-warning-spacing`,
   `hel2078-folder-header-pinned`, `hel2078-overview-widths`, the hel2029 background/pinned-table family, and the
   HEL-1774 modal scroll-extent spec (2 workers, lane DB).
4. Spec scenario "Other table scrollers" names only three surfaces; the requirement text is general ("Every element ...")
   so it binds all of them, but listing the full set would make the spec match the design.
5. `workflow-state.md` has `TICKET_TYPE: feature`; this is a bug ticket. D1's probe satisfies the systematic-debugging
   law regardless, but record the probe-confirmed root cause where the final gate can find it (measurements/probe files).
6. `position: relative` without `z-index` creates no stacking context but does move the box into the positioned paint
   layer; the D2 before/after screenshots should include any non-positioned overlay that sits on top of a scroller
   (e.g. scroll-edge shadows) to confirm paint order is unchanged.
