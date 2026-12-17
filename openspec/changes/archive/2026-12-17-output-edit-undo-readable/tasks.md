## Standing Constraints

- [C1] The new Output-update conflict reason names the Output by id ("output <id> was changed ..."), so the UI falls back to the plain sentence for it; cover it with a jest case in 3.5.
- [C2] The no-Undo "Applied." toast reuses the existing 12000 ms constant from `undoToast.ts` (export it), never a second hard-coded duration.
- [C3] `PatchSetUndoService` has 17 construction sites: add `outputService: OutputService = null` AFTER `draftRestore` so all stay valid.
- [C4] Driver brief constraints (/home/matt/Development/helio/.concertino/scratch/driver/prompts/p2176.txt) bind every role: red committed before implementation; lane DB helio_hel2176 only; no env-file reads; quoted heredocs; exact PIDs; scratch in the main checkout's .concertino/scratch/HEL-2176/.

## 0. Red first

- [x] 0.1 Write the red tests (3.x) against unchanged main code; run them; save the verbatim runner output as `red-jest.txt` / `red-sbt.txt` in this change dir and commit before any implementation (shows the raw "no undo path for target.kind 'output'" text and the rollback's left-over key)

### Backend

## 1. Backend

- [x] 1.1 Add `OutputService.restorePrior` (whole-config replace, `normaliseRestored` once, owner/editor check, audit, backfill) with its body in new `OutputRestore.scala`; `OutputService.scala` stays <= 400; verify with 3.1/3.2
- [x] 1.2 Add the Output update undo restorer calling `restorePrior`; `PatchSetUndoService` gets `outputService: OutputService = null`, wired in `ApiRoutesPipelineWiring`; verify with 3.1
- [x] 1.3 Add the Output update Phase-1 conflict check (name + stored config vs `resultingState`; Output gone); verify with 3.1
- [x] 1.4 Switch the `PatchSetApplyRollback` Output update arm to `restorePrior`; verify with 3.2
- [x] 1.5 Add `output` to `UnrecoverableDeleteKinds`; verify with 3.3
- [x] 1.6 Replace both catch-all "no undo path for target.kind" strings with plain text and a `warn` log naming kind/op; verify `git grep "no undo path"` finds no product code

### Frontend

## 2. Frontend

- [x] 2.1 Add `features/patchSets/undoSupport.ts` (`canUndoPatchSet`, `undoUnavailableReason`, cross-referenced with `restoreOne`); verify with 3.4
- [x] 2.2 Add `features/patchSets/undoRefusalText.ts` (prefix strip, token fallback, status sentences) and use it in `undoPatchSet`'s rejection; verify with 3.5
- [x] 2.3 Add `features/patchSets/ui/appliedToast.ts` and use it from `PatchSetReviewPage.tsx` and `useOnApplied.ts`; verify with 3.6

### Tests

## 3. Tests

- [x] 3.1 ScalaTest undo: Output rename + config change restores exactly (stored config EQUALS prior, incl. a key the apply added); edited-since refuses 409; removed-since refuses 409; `restorePrior` for a caller no longer owner/editor gives NotFound and writes nothing
- [x] 3.2 ScalaTest rollback: Output update that adds a key, then a failing later edit, leaves name + stored config EQUAL to prior
- [x] 3.3 ScalaTest: Output delete set refuses 409, nothing restored, body has no `target.kind`
- [x] 3.4 Jest: `undoSupport` classifies every schema kind x op; unsupported reasons use plain nouns
- [x] 3.5 Jest: `undoRefusalText` per builder shape: named-panel blocker keeps "Sales"/"Q3" and drops `edit 0`, `(output create)`, `target.kind`; id-bearing reasons fall back; 404/other sentences
- [x] 3.6 Jest: both Undo surfaces — no Undo for an Output delete set; a refused undo toast has no `target.kind`/`edit 0`/kind ids; update `PatchSetReviewPage.undoCache.test.tsx:105-134` to a 409 "Nothing was undone: ..." case and a no-status "Couldn't undo this change. Try again." case
- [x] 3.7 e2e: `hel2043-matrix-rows.ts` output-update row expects the undo; `hel2043-refresh-matrix.spec.ts` undo tests assert no Undo button for non-undoable rows (no click); add the output-update and output-delete undo cells to `DEFAULT_CELLS`; `hel2043-output-board.spec.ts:104-118` expects "Old note" after Undo and reload
- [x] 3.7a Run in full: `hel2043-refresh-matrix.spec.ts` with `HELIO_REFRESH_MATRIX=1`, `hel2043-output-board.spec.ts` (also gated on `HELIO_REFRESH_MATRIX=1`), `hel2043-open-page.spec.ts`
- [x] 3.8 Running app (StrictMode): Output update applied in the conversation and Undo restores; Output delete set shows no Undo; screenshots in the change dir
- [x] 3.9 Full gates: lint, typecheck, frontend jest, affected sbt shards (patchsets, outputs, api routes), the e2e spec files touched
