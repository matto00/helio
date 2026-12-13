## Standing Constraints

- [C1] Each cap/join mutation test asserts the failure message contains both the glyph name and the attribute name.

## 1. Baseline

- [x] 1.1 `cd frontend && nice -n 19 npm ci` in the worktree; record the installed lucide-react version.
- [x] 1.2 Record the guard's runtime before any change (`npm --prefix frontend test -- --testPathPatterns=IconThumbnail.inkBands`), saved as evidence.
- [x] 1.3 Record what lucide-react renders for every drawn glyph: root and per-shape `stroke-linecap` / `stroke-linejoin` (design D3) in `evidence/lucide-stroke-attrs.txt`.

## 2. Red first

- [x] 2.1 Add the glyph-naming tests (grid, per-shape stroke-width) and the cap/join tests (root butt, root miter, per-shape square, per-shape bevel, absent everywhere) to `IconThumbnail.inkBands.test.tsx`; extend `syntheticIcon` per design D4.
- [x] 2.2 Add `frontend/src/test/lucideStrokeStyle.test.ts` unit tests for design D2's rules.
- [x] 2.3 Run both files against the unchanged implementation; commit the red output as `.txt` under `evidence/` before writing implementation code. (The pre-commit hook refused the red commit on typecheck; the .txt is kept and lands in the single commit.)

## 3. Implementation

- [x] 3.1 Create `frontend/src/test/lucideStrokeStyle.ts` with `assertRoundStrokes` (design D2).
- [x] 3.2 Wrap the per-glyph measurement in `inkBandProblems` to rethrow with the glyph name (design D1) and call `assertRoundStrokes`.
- [x] 3.3 Run the files green; run the mutations in design D5 (a)-(c), each recorded red then reverted.
- [x] 3.4 Confirm every touched/created file is under ~400 lines; `svgInkBox.ts` not grown.

## 4. Verification

- [x] 4.1 Lint, typecheck, prettier on touched files; full frontend jest suite.
- [x] 4.2 Record the guard's runtime after the change.
- [x] 4.3 Write `files-modified.md` and commit.
