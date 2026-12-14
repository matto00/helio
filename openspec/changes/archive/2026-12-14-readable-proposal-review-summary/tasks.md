## 1. Red first

- [x] 1.1 Run `cd frontend && nice -n 19 npm ci` in the worktree; record each touched file's line count (before) in the executor report
- [x] 1.2 Write the failing jest tests of design.md Testing (resourceNames additions, `ReviewDetails` + `ReviewDetails.css.test.ts`, the four review surfaces) and update the existing assertions that pin the Mapping row or raw JSON; run them and commit the verbatim runner output as `red-run-jest.txt` in this change dir before any implementation code
- [x] 1.3 Write `e2e/hel2042-proposal-review-summary.spec.ts` (390 and 1280 px, light and dark, one test per proposal kind, no model call, patch-set preview against the real backend with real seeded ids) against the lane DB; run it red and commit the verbatim output as `red-run-e2e.txt`

## 2. Shared formatter (frontend/src/shared/resourceNames)

- [x] 2.1 Add `isBookkeepingField`, `referenceKind`, `formatFieldValue` (same rules at every depth, no raw id anywhere) and `fieldPathLabel` to `fields.ts` (formatScalar/isNoiseField unchanged) and verify their jest cases pass
- [x] 2.2 Add `summaryFields.ts` (`summaryFields`, `changedFieldPaths`), export all six new functions from `index.ts`, keep the folder free of React/Redux imports, and verify the jest cases (incl. the existing import-line test) pass
- [x] 2.3 Update the module header and `frontend/src/shared/README.md` to list all six new exports

## 3. Show details

- [x] 3.1 Add `features/proposals/ui/ReviewDetails.tsx` + `ReviewDetails.css` (D6: aria-expanded/aria-controls, unmounted while collapsed, redacted pretty JSON, 44px expander, horizontal scroll inside the modal) and verify `ReviewDetails.test.tsx` and `ReviewDetails.css.test.ts` pass

## 4. Review surfaces

- [x] 4.0 Extend the frontend `ProposalPanel` type to mirror the schema fields the reviews read (D3; list the fields added) and add `INERT_PROPOSAL_PANEL_FIELDS` (nine fields, D3, re-verified against the schema) next to the frontend proposal type and verify its test
- [x] 4.1 Dashboard: `ProposalReview.tsx` drops the Mapping row and every inert field, names the Output (never the id), plain panel type and applied extras (config passthrough filtered), layout as words, background note kept, `outputsStatus` prop with no "not found" before load (D2b), `ReviewDetails` at the end; `ProposalReviewPage.tsx` dispatches `fetchAllOutputs` once when idle on the real path, builds `outputsById` from the store and the `nameIndex` (D2/D2a); verify `ProposalReview.test.tsx` and `ProposalReviewPage*.test.tsx` pass
- [x] 4.2 Combined: `CombinedProposalReview.tsx` drops the Mapping row and every inert field, names Outputs (sentinel text kept) with the D2b loading rule, `ReviewDetails`; page dispatches the Outputs and sources list fetches once when idle and passes `nameIndex`; verify `CombinedProposalReview*.test.tsx` passes
- [x] 4.2a `describeCreate` takes the `NameIndex`: names the step or drops an id-shaped step clause (D5); verify `PatchSetReviewCreateSummary.test.tsx` incl. the new UUID case
- [x] 4.3 Pipeline: `PipelineProposalSummary.tsx` replaces JSON step/source config with `summaryFields` rows, names existing sources, takes `nameIndex`; `PipelineProposalReview.tsx` adds `ReviewDetails`; page passes `nameIndex` with no new request; verify the pipeline review tests pass
- [x] 4.4 Patch set: `PatchSetReview.tsx` header with op word, kind noun and name; update rows from `changedFieldPaths`; create rows from `summaryFields` (+ `describeCreate`); delete names the item; conflict banner names targets without ids; per-edit `ReviewDetails` with Before/After; page passes `nameIndex` from `entriesFromPatchSet(patchSet, preview)` + store; verify `PatchSetReview.test.tsx` and the existing PatchSetReviewPage tests pass
- [x] 4.5 CSS per DESIGN.md tokens only; check each touched/created file's line count and split any created or grown past ~400 lines in this change (behaviour-preserving); record after-counts

## 5. helio-mcp

- [x] 5.1 Add `@deprecated` JSDoc to `ProposalPanel`'s `fieldMapping`, `aggregation`, `label`, `unit` in `helio-mcp/src/apiTypes/panels.ts` (re-verify the set against `schemas/dashboards/dashboard-proposal.schema.json`) and verify helio-mcp typecheck/lint/tests still pass

## 6. Verification

- [x] 6.1 Mutations (a)-(j) of design.md Testing each turn a test red, then are reverted; record in `mutations.txt`
- [x] 6.2 Green: full frontend jest suite, `npm run lint`, `npm run typecheck`, format check, the new e2e spec at both widths and themes, plus the existing e2e specs that visit these review routes (hel1585 route tour, hel2032 refine, hel666 single assistant entry) — commit raw green output as `.txt`
- [x] 6.3 Persist screenshots via `evidencePath("HEL-2042", ...)` and stop every server/process this run started by exact PID
