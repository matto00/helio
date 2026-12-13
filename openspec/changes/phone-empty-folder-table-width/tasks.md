## Standing Constraints

## 1. Tests (guards, red by mutation first)

- [x] 1.1 Jest: in `SourceListTable.folders.test.tsx`, add a case: folders that are all empty still mark the table `source-list-table--foldered`
- [x] 1.2 E2e: add `e2e/hel2106-empty-folder-width.spec.ts` (375 and 390 px, per-test isolated users): one empty source folder, two unfiled sources; table offsetWidth >= 840; folder name and "Empty one folder actions" inside the scroller at the same x at scroll start and end; assert the header positions BEFORE the width (or expect.soft both) so the mutation red shows the header drifting
- [x] 1.3 Apply the D3 mutation temporarily (`--foldered` only when a row is filed); run 1.1 and 1.2 full files; both red; save output as `.txt` evidence (`red-jest.txt`, `red-e2e.txt`) and commit it with the guards; revert the mutation
- [x] 1.4 With the mutation reverted, 1.1 and 1.2 are green

## 2. Frontend

- [x] 2.1 `SourceListTable.css`: extend the rule's comment: an empty folder counts (its header is pinned like any other), see HEL-2106 design
- [x] 2.2 `SourceListTable.tsx`: one-line comment at the `--foldered` decision saying it keys off "has any folder", not "a folder holds an item", and why

## 3. Verification

- [x] 3.1 `e2e/hel2078-overview-widths.spec.ts` full file green unchanged (folders with items, and no folders keep their geometry)
- [x] 3.2 Frontend lint, typecheck, format check and the `SourceListTable` jest files green
