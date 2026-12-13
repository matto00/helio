## Standing Constraints

## 1. Spec

- [x] 1.1 Write `e2e/hel2108-folder-move-error.spec.ts` per design.md D1-D5 (three kinds x 1280/390, per-test users, page.route PUT 500 on the exact item's folder URL).
- [x] 1.2 Run the full spec green against the lane servers (lane DB, Playwright 2 workers); save output as evidence `.txt` (`evidence/green.txt`).

## 2. Red evidence

- [x] 2.1 Mutation M1 (hide the item error row) in `FolderedTableBodies.tsx`: run the full spec, record the red run as `openspec/changes/folder-move-error-e2e/evidence/red-m1-hidden.txt`, revert.
- [x] 2.2 Mutation M2 (error row attached to the wrong item): run, record `evidence/red-m2-wrong-item.txt`, revert.
- [x] 2.3 (Optional) Mutation M3 (no rollback): run, record `evidence/red-m3-no-rollback.txt`, revert.
- [x] 2.4 Confirm `git diff` on product code is empty after the reverts (unless D8 applied). Confirmed empty; no real defect found, D8 not applied.

## 3. Gates

- [x] 3.1 `npm run lint`, `npm run typecheck`, Prettier check on the new file; the e2e file stays under ~400 lines (265).
- [x] 3.2 Commit with `HEL-2108 ...` and list in `files-modified.md`.
