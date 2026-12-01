## Standing Constraints

## 1. Tests (red first)

- [x] 1.1 `npm ci` in `frontend/`; add jest cases to `PipelineDraftNotices.test.tsx` for: no terminator, `.`, another terminator (`?`/`!`), quoted `"Why?"` ending; step colon form, step sentence form, subject-not-first (`outputs[0]: nodeStepId '<id>' …`) and Output colon form, each naming the subject once
- [x] 1.2 Update the HEL-1542/HEL-1895 cases (`PipelineDraftNotices.test.tsx:45,76`) and `PipelineDetailPage.draftMode.test.tsx:641` (sentence form, now bare `Couldn't save: Step "Filter rows" has …`) to the new expected text
- [x] 1.3 Run the full spec file against unchanged code, save the red output as .txt evidence and commit it before implementing

## 2. Frontend

- [x] 2.1 Add the pure `saveRefusalText(notice)` helper (design Decisions 1-3): exact-phrase subject dedupe and single-terminator rule
- [x] 2.2 Render the `error` notice text from the helper in `PipelineDraftNotices.tsx`; no change to `DraftNotice` or `noticeForSaveError`
- [x] 2.3 Mutation check: revert each rule (terminator, colon dedupe, sentence-form prefix) in turn and confirm a test goes red; record in evidence

## 3. Verification

- [x] 3.1 Run `PipelineDraftNotices.test.tsx`, `PipelineDetailPage.draftMode.test.tsx` and the rest of `features/pipelines` jest; lint, typecheck, format
- [x] 3.2 Visual check against the running app (lane DB, lane ports): one step refusal and one Output refusal, light and dark, screenshots in `.concertino/runs/HEL-1894/evidence/`
