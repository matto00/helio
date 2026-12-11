## Evaluation Report — Cycle 3 (evaluation-3.md)

Reviewed HEAD 7c7e3cfa11d8c7bbd77a239c5bebeb057f4912cf (PR #1420). This commit changes e2e code only, on top of the
reviewed chain d955de1c3 and 07ce0f51e:
- `e2e/hel2034-add-source-spacing.spec.ts` was deleted.
- `e2e/hel2034-add-source-spacing.desktop.spec.ts` and `.phone.spec.ts` are new, 4 lines each.
- `e2e/support/hel2034-add-source-suite.ts` is new, 219 lines.
- `e2e/support/hel2034-spacing.ts` changed by 8 lines.

### Phase 1: Spec Review — PASS

- No product code, spec or planning artifact changed in this commit. The archived change dir is intact.
- The archived `red-run-1.txt` and `green-run-1.txt` still name the old single file. That is correct: they are
  historical run records.

### Phase 2: Code Review — PASS

**(a) `shot()` is opt-in: verified.**
- `shot()` now returns early when `HEL2034_SHOT` is unset.
- I ran both split specs with `HEL2034_SHOT` explicitly unset. Before the run `e2e-evidence/HEL-2034` held 344 files.
  After the run it still held 344, and `find -newermt <pre-run epoch>` returned nothing.

**(b) Split by viewport: verified.**
- Both wrapper files call `defineAddSourceSpacingSuite(VIEWPORTS.desktop|phone)`.
- Comparing the old spec with the suite file, the test bodies were moved into `measureRhythm`, `measureDatasetForm` and
  `measureSqlTab` with identical measurement code.

**No assertion dropped.** Every `near`, `expect.soft` and `expect` from the old spec is present:
- Rhythm: name to type, type to next, label to input, and Ingestion method for Text/Markdown, PDF and Image.
- Dataset: chips to hint, action cell not null, `table-cell`, cell centre, actions visible, action-row right edge.
- SQL: 4 field pairs, toggle to role note and role note to Query (verify on), toggle to warning, warning to role note,
  role note to Query (verify off), and `aria-describedby`.

The only removal is the unused `fieldLeft` property in the action-row probe; nothing asserted on it. The rhythm
timeout dropped from 420 s to 180 s, which is consistent with the new runtime.

**(c) One modal per theme plus chip switching: verified, not weaker.** I probed the live app on 7466 with the suite's
own measurement definitions (`measureRhythm`). The evidence is
`/home/matt/Development/helio/.concertino/runs/HEL-2034/evidence/eval3-chip-switch-equivalence.json`.
- **Same layout.** Opening the modal fresh for each type and switching chips inside one open modal give identical
  results for all 7 types: name to type 16, type to next 16, label to input 8, Ingestion method 16.
- **The next sibling changes per type**, so each type's own form is the one measured:
  - REST: `connector-select-field`
  - CSV: `add-source-modal__field`
  - Manual, Text/Markdown, PDF and Image: `FORM.add-source-modal__form`
  - SQL: `.sql-tab`
- **No carried-over state.** The Source name input is empty in every measurement. The gaps are differences of
  `getBoundingClientRect` values within one frame, so a scrolled modal body cannot change them.
- **`selectType` does not measure a stale form.** Its `toBeVisible` wait is weak, because the Source type field is
  already visible. But a chip click is a discrete React event that commits before the click resolves, and the
  per-type sibling classes above show the measured form is the one just selected.

**The red still bites.** I may not edit code in the worktree, so I mutated the rules by injecting a style into the
running page, not by editing files. I then measured under chip switching in one open modal:
- `.add-source-modal__stack{gap:0}`: Manual, Text/Markdown, PDF and Image read 0 for name to type and type to next,
  and Image reads 0 for Ingestion method. REST, CSV and SQL stay at 16.
- `.add-source-modal__form{gap:0}`: REST, CSV and SQL read 0, while Manual, Text/Markdown, PDF and Image stay at 16.

Each mutation zeroes exactly the types its rule governs, even when the switch comes from a type the rule does not
govern. So `near(x, 16)` would go red for exactly the affected types, with no masking by an earlier type. The
assertion code that consumes these numbers is unchanged from the cycle-1 red run, which went red on these same
measurements at 0 px.

**Shard discovery: verified.** `node scripts/e2e-shard.mjs plan` exits 0 and places
`hel2034-add-source-spacing.phone.spec.ts` on leg 3 and `.desktop.spec.ts` on leg 6. Both have the 48 s default weight.
The output is saved in `.concertino/scratch/HEL-2034/eval3-shard-plan.txt`.

**File sizes: all under 400 lines.**

| File | Lines |
| --- | --- |
| `e2e/support/hel2034-spacing.ts` | 255 |
| `e2e/support/hel2034-add-source-suite.ts` | 219 |
| `e2e/hel2034-button-groups.spec.ts` | 124 |
| `e2e/hel2034-panel-header-box.spec.ts` | 94 |
| `e2e/hel2034-steps-lane-clearance.spec.ts` | 79 |
| each wrapper spec | 4 |

**Gates.** `npm run lint` and `npm run format:check` are clean. No frontend or backend file changed, so jest, typecheck
and build stand from cycle 2. The split specs ran on lane ports 7466/10373 against the lane DB with 2 workers:
**6/6 passed in 29.0 s.** All 28 rhythm measurements (7 types x 2 themes x 2 viewports) logged `[16,16,8]`.

### Phase 3: UI Review — N/A for this commit (e2e-only); the cycle-2 UI verdict stands.

### Overall: PASS

### Non-blocking Suggestions
- `selectType` could wait for a type-specific element, such as the per-type next sibling, rather than the Source type
  field, which is always visible. This would guard against a future asynchronous form swap. Today the swap is
  synchronous, as shown above.

### Process notes
- One throwaway user, `hel2034-eval3-*@example.test`, remains in the lane DB `helio_hel2034`. `DELETE /api/users/me`
  does not exist (404).
- Servers were stopped with `stop-servers.sh` (STOPPED 7466,10373). The shared browser was left on about:blank. I
  started no other processes.
