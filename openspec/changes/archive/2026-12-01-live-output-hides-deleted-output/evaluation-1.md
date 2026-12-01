## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD 39ff1a776e198c9cf370f30682a29bc9dfd70954 against base 790fe00d66e92e196b963a2f8d52114c40564de3 (resolve-review-base.sh, live).

### Phase 1: Spec Review — FAIL

- AC 1 (a deleted Output is not shown after a refused save): met. `LiveOutputColumn.tsx` bypasses the idle coalescing whenever the coalesced `draftOutputs` holds an id that the fresh list lacks. This is design D2, matching the probe-confirmed cause A. Before writing this I re-checked probe.txt: 3 runs per variant, ms from delete to alert recorded, delete-only control included (C18).
- AC 2 (red-first, failable by mutation): met, and I re-verified it myself (see Phase 2).
- AC 3 (visual check in both themes, phone width too): met on desktop. **On phone, the executor's evidence does not cover the deletion.** `phone-*-preview.png` shows the saved pipeline with no draft and no delete, and tasks.md 3.3 is ticked anyway. I drove the phone deletion myself (see Phase 3): the phone is correct and was never affected. But tasks.md still records the phone check as "a phone-side delete flow was not driven". So the planning artifact does not show that the AC was verified. See CR 2.
- Design D4a (binding from design gate notes, skeptic-design-1 note 5): "share the column test harness via a small helper instead of a verbatim copy". **Not honored in effect.** The new `liveOutputTestHarness.tsx` is a near-verbatim copy of fixtures that are still defined locally in `LiveOutputColumn.test.tsx`, so the repo now carries two copies. See CR 1.
- Scope: frontend-only, no API/schema change, burst-coalescing contract untouched. The spec delta (ADDED requirement) matches the implemented behavior.
- CONSTRAINTS C1–C18: no violation seen in the diff. C17: the jest assertions use fake timers, no advance, and only synchronous getBy/queryBy. The e2e reads are one-shot (evaluate textContent, allTextContents).

### Phase 2: Code Review — FAIL

Gates (my own fresh run in WORKTREE_PATH, at HEAD):
- `npm run lint` exit 0; `npm run format:check` exit 0; `npm run typecheck` exit 0; `npm --prefix frontend run build` exit 0.
- `npm test`: root 87 suites / 908 tests passed; frontend 953 suites / 11094 tests passed.
- No backend files changed, so no sbt run.

Red and mutation re-verification (production file swapped temporarily with `git show`, then restored with `git checkout HEAD --`; `git status` clean after each run):
- New jest file against main's `LiveOutputColumn.tsx`: 3 failed / 3. At HEAD: green (part of the full run).
- Mutation, inverted comparison `holdsDeletedOutput(fresh, coalesced)`: 3 failed / 3.
- Mutation, bypass disabled (`holdsDeletedOutput` always false): 3 failed / 3.
- e2e `e2e/hel1905-deleted-output-preview.spec.ts`, both themes, lane servers 7337/10244, lane DB helio_hel1905: 2 passed at HEAD. Against main's column (Vite HMR swap): 2 failed at `expect(afterDelete.picker).not.toBe("Revenue")` (line 103).
- Conclusion: red-first is genuine, and the executor's claims in mutation.txt reproduce.

Code findings:
- Fix (`LiveOutputColumn.tsx:66-71, 83-88`): correct and minimal. It compares the lists' own ids, never through the pick remap, and has an identity short-circuit. Ordinary edits keep the same id set and still coalesce. Undo of a delete re-adds an id, which does not trigger the bypass. I found no behavior regression.
- **DRY (CR 1):** `liveOutputTestHarness.tsx` and `LiveOutputColumn.test.tsx` define the same fixtures twice:
  - `liveOutputTestHarness.tsx:14-17` `SCHEMA` and `LiveOutputColumn.test.tsx:48-51` `SCHEMA` are identical.
  - `liveOutputTestHarness.tsx:19-31` `makeOutput` is identical to `LiveOutputColumn.test.tsx:52-64` `output`.
  - `liveOutputTestHarness.tsx:64-69` `PickHolder` is identical to `LiveOutputColumn.test.tsx:116-120` `PickHolder`, comment included.
  - `columnParts` is a reduced copy of `parts` at `LiveOutputColumn.test.tsx:91-112`.
  - Extracting a helper without migrating the original file adds duplication rather than removing it.
- Type safety: the `as unknown as` casts in the harness mirror the existing test's. That is acceptable for test fixtures.
- Tests are meaningful: they pin the exact render after the deletion, both for the displayed Output and for a non-displayed one, plus the empty case.

### Phase 3: UI Review — PASS

- Servers: started with start-servers.sh on 7337/10244, with the lane DB and `ANTHROPIC_API_KEY` empty. I stopped them with stop-servers.sh afterwards (`STOPPED ports=7337,10244`).
- Desktop, light and dark: the committed e2e passes. The executor's `desktop-{light,dark}-after-refusal.png` show the picker on "Costs" with "live" while the refusal alert is up. Both themes match the existing column styling. The diff changes no CSS or markup, so the "Displayed Output" picker is the existing component and its design is unchanged. No DESIGN.md [mechanical] rule is touched.
- **Phone, 390x844, both themes: I drove the deletion myself.** I used a scratch spec in .concertino/scratch/HEL-1905/evalphone, nothing in the worktree. The flow:
  1. Open a draft.
  2. Make the insight read Revenue.
  3. On the Preview tab, pick Revenue.
  4. On the Steps tab, delete Revenue.
  5. Go back to Preview and take one-shot readings.
  6. Save & run (refused) and take another one-shot reading, then a third at +3 s.
- Readings: every reading shows picker "Costs" with options ["Costs", "Weekly summary"], in both themes.
- I also ran the same flow against main's column, and it passes there too. The phone Preview tab mounts the column only while that tab is active, and deletion happens on the Steps tab, so the phone was never affected. The fix in the shared component covers it regardless.
- Evidence (durable, outside the worktree): `/home/matt/Development/helio/.concertino/runs/HEL-1905/evidence/eval-phone-{light,dark}-{before-delete,after-delete,after-refusal}.png`.
- Console errors during the phone flow: 401 (before login), 404, 403 x2, and 400 (the refused save, expected). Each is a network resource status, and the diff adds no network call.
- Accessibility: unchanged (the existing labelled combobox).

### Overall: FAIL

### Change Requests

1. **Use the new harness in `LiveOutputColumn.test.tsx` too, so the fixtures exist once** (design.md D4a; skeptic-design-1 note 5). In `frontend/src/features/pipelines/ui/liveOutput/LiveOutputColumn.test.tsx`:
   - Delete the local `SCHEMA` (lines 48-51), `output` (52-64) and `PickHolder` (116-120).
   - Import `makeOutput` and `PickHolder` from `./liveOutputTestHarness` instead, and rename the `output(...)` call sites to `makeOutput(...)` or alias the import.
   - If `parts`'s `BASE` (3 rows) and `columnParts`'s `BASE` (2 rows) must differ, keep `parts` local, but take its `Output` factory from the harness.
   - Remove imports that become unused (`useState`, `OutputPick`).
   - This is behavior-preserving, so the existing file's tests must stay green unchanged.
2. **Correct the phone record in `openspec/changes/live-output-hides-deleted-output/tasks.md`.** Replace the "Phone (390x844)" note, which says the phone delete flow was not driven. The replacement should state what the phone deletion check actually found and cite the durable screenshots listed above:
   - The phone deletion was driven at 390x844 in both themes.
   - The Preview tab never shows the deleted Output, before or after the refused save.
   - The Preview tab mounts the column only while that tab is active, so the phone was not affected on main either.

### Non-blocking Suggestions

- `red-e2e.txt` cites line 99 for the failing assertion, but the committed spec has it at line 103, so the red run predates a reformat. The assertion is the same; you could add a one-line note.
- CONTRIBUTING ("no step narration in tests"): `e2e/hel1905-deleted-output-preview.spec.ts:84` ("The insight Output reads Revenue ..., then the draft deletes Revenue.") narrates the steps; consider trimming it. Keep the comments that explain *why* a read is one-shot.
