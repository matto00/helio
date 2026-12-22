## Standing Constraints

## 0. Design-gate notes (skeptic-design-1.md, non-blocking, adopted)

- [x] 0.1 Also drop/reword `notes` at `constants.mjs:130` and `:138` ("three surfaces" becomes two), the entry comment's notes block (84-86), `paths.mjs:66`, `harness.mjs:50`, `hel846-cases.mjs:22-23`; rewrite the hel846 case log strings (208, 225, 243) to name `docs`
- [x] 0.2 Task 2.7 evidence shows each FAIL line under its hel846 `case:` header (hel956 cases share check names)
- [x] 0.3 Task 4.1 also runs `git grep -n -w -e notes -e three` over the gate and selftest files, and excludes `openspec/changes/remove-notes-folder/` from the citation grep

## 1. Red first

- [x] 1.1 `git mv notes/mobile-pwa-handoff.md docs/mobile-pwa-handoff.md`; `git rm` the other 7 files in `notes/`
- [x] 1.2 Run `npm run check:no-credential-leak` with the gate unchanged; save its output whole as `openspec/changes/remove-notes-folder/evidence/red-gate-notes-missing.txt` (expect exit 1, `VACUOUS SURFACE` naming `notes`); commit (D5)

## 2. Gate and selftest

- [x] 2.1 `constants.mjs`: remove `notesRoot` and the `notes` `SURFACES` entry
- [x] 2.2 Entry header comment (52/84/94/107), `checks.mjs:81` comment, `run.mjs:102` hint: drop `notes` (D3)
- [x] 2.3 Selftest: drop `hel846NotesPlant` from `paths.mjs`, `harness.mjs`, `hel846-cases.mjs`; drop case 1's notes row; update comments
- [x] 2.4 Repoint cases 6, 7a, 7b at the `docs` entry (D4)
- [x] 2.5 `.gitignore`: drop `/notes/.hel846-plant.md`
- [x] 2.6 Green: `npm run check:no-credential-leak` and `npm run check:no-credential-leak:selftest`, each saved whole as evidence
- [x] 2.7 Mutation proof for each repointed case on a detached scratch worktree: break the guarded behaviour, show the selftest goes red on that case; saved whole (D4)
- [x] 2.8 Mutation proof for the moved doc: planted key red, removed green, saved whole, value absent from evidence (D8)

## 3. Citations and docs

- [x] 3.1 Repoint every `notes/mobile-pwa-handoff.md` citation (frontend/src x13 files, `frontend/app.html`, `frontend/pwa-assets.config.ts`, `e2e/README.md`, the HEL-450 devplan) and `App.mobile.css:156`'s bare citation to `docs/mobile-pwa-handoff.md`
- [x] 3.2 `docs/README.md`: name `mobile-pwa-handoff.md` in the doc list
- [x] 3.3 `CLAUDE.md`: drop the two-line iron-laws pointer (D6)
- [x] 3.4 `CONTRIBUTING.md`: drop `notes/` at 186 and 205-206 only (D7); file must not grow
- [x] 3.5 `.dockerignore`: drop `notes/`

## 4. Verify

- [x] 4.1 `git grep -n "notes/"` and `git grep -n "mobile-pwa-handoff"` outside `openspec/changes/archive` and `docs/superpowers` show only the unrelated hits in design.md and `docs/mobile-pwa-handoff.md` citations; save output
- [x] 4.2 `ls notes` fails; `git ls-files notes/` is empty
- [x] 4.3 Hook gates on changed files (eslint, prettier, typecheck, openspec hygiene); frontend jest for `App.navigation.test.tsx`
- [x] 4.4 Write `files-modified.md`
