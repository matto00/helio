## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD d7af7f65fd09c117c078fe79283a1c193d1d2846 against base cc0759b531f02583d24e99cdf39cf447517a3791
(resolved live by `resolve-review-base.sh`, main/origin). Commits: 68c7c56d1, d7af7f65f.

### Phase 1: Spec Review — PASS
- AC 1: the ticket allows the outcome "an empty folder header still needs the wide layout" if design.md says why.
  design.md D1 says why, and its reasons check out against the code (`FolderedTableBodies.tsx` renders a header for
  every folder; `canMove` keys off `folders.length > 0`) and against my own live measurement (below).
- AC 2: red-first is met as a mutation red (D3). The red evidence is consistent with my independent mutation check.
  hel2078-overview-widths (tables with folders and items, and tables without folders) is green and unchanged.
- Tasks 1.1-3.2 are all checked and match the diff. Scope: sources only. The production change is comments only.
  No scope creep.
- Spec delta (`specs/resource-folders/spec.md`) matches the implemented behaviour. Scenario 3 is guarded by the
  existing `hel2078-overview-widths.spec.ts` "each table keeps its base geometry".
- `workflow-state.md` CONSTRAINTS: `[]`, nothing to honour.

### Phase 2: Code Review — FAIL
Gates, run fresh in WORKTREE_PATH:
- `npm run lint`: clean (no output past the header). `npm run format:check`: "All matched files use Prettier code style!".
  `npm run typecheck`: clean. `npm --prefix frontend run build`: succeeded.
- `npm test` (HELIO_JEST_MAX_WORKERS=3, nice 19): exit 0. Root 133 suites / 1373 tests passed, frontend
  1195 suites / 12180 tests passed.
- e2e `hel2106-empty-folder-width.spec.ts` + `hel2078-overview-widths.spec.ts` (lane DB, 2 workers): 14 passed, exit 0.
  The candidate flake hel2078:162 passed. New spec measurements: `M|375|scroll-start|table=840|name x=62.0|trigger
  x=315.0` / `scroll-end` identical; `M|390|...|table=840|name x=62.0|trigger x=330.0` at both ends.

Issues:
1. **The new comment in the only production change is wrong.** `frontend/src/features/sources/ui/SourceListTable.css:27`
   says that without the rule the header "drifts 17-20px off the scroller's left edge at scroll end". The measurements
   show something else. In the planning probe and in red-e2e.txt, the folder name's viewport x goes 62 -> -17 (390)
   and 62 -> -20 (375), and the scroller's left edge is at x=24. So the header moves by the full scroll offset, 79/82 px,
   and the name ends up 41/44 px left of the scroller's left edge. design.md D1 states it correctly ("41-44 px past
   the scroller's left edge"). "17-20" is the name's viewport x with the sign dropped. It is neither the drift nor the
   distance past the edge. I confirmed this live at 390 px: with `--foldered` removed in the DOM, the actions trigger
   goes 330 -> 251 between scroll start and end (scrollLeft 79), and the table is 342. With the class present it is
   330 -> 330 and the table is 840.
2. **The new jest case duplicates an existing one.**
   `frontend/src/features/sources/ui/SourceListTable.folders.test.tsx:101-107` (new) and `:94-98` (existing, "marks the
   table foldered only while the user has folders") both call `renderHarness([])` with the default folders
   `[finance, ops]`, with no assignments. Both make the same `toHaveClass("source-list-table--foldered")` assertion.
   The executor's own red-jest.txt notes this: "this pre-existing case also files no source, so it already was an
   all-empty-folders case". Both go red under the mutation. The new case adds only the "Folder Ops" presence check.
   This is DRY duplication.

Other checks: the e2e spec uses per-test isolated users and soft assertions, and orders the header assertions before
the width as the skeptic asked. Its guards are failable, which I confirmed by the live mutation above. No dead code,
no type escapes, no security surface. The tsx comment (`SourceListTable.tsx:140`) is accurate.

### Phase 3: UI Review — PASS
- The production change is comments only. The behaviour is unchanged and was exercised on the running lane app
  (start-servers.sh on 7538/10445, lane DB):
  - Playwright MCP at 390x900, fresh user, two unfiled sources, one empty folder "Empty one": the table has class
    `source-list-table source-list-table--foldered`. Table width is 840. The "Empty one folder actions" trigger is at
    x=330 at scroll start and at scroll end (scrollLeft 498). The scroller spans 24..366. No dialog was open. The
    page was on port 7538.
  - Console: 0 errors, 0 warnings.
- Breakpoints: the hel2078 run covered 390/700/768/1100 for sources, pipelines and connectors (no page overflow, and
  folder menus stay inside their scrollers). The new spec covered 375/390.
- I deleted the eval user by exact id in the lane DB, stopped the servers with stop-servers.sh, and left the browser
  on about:blank.

### Overall: FAIL

### Change Requests
1. `frontend/src/features/sources/ui/SourceListTable.css:27`: replace "the header drifts 17-20px off the scroller's
   left edge at scroll end" with the measured fact, e.g. "the header moves with the scroll (79-82px at 390/375px)
   and its name ends 41-44px past the scroller's left edge at scroll end". Keep it consistent with design.md D1.
2. `frontend/src/features/sources/ui/SourceListTable.folders.test.tsx`: remove the duplication between the new case
   (lines 101-107) and the existing case (lines 94-98). Keep one case. For example, give the existing case the
   HEL-2106 name, the "Folder Ops" assertion and the guard comment, and delete the other. Or delete the existing case
   and keep the new one. Then re-run the file. Under the D3 mutation it is still red, because the remaining case
   files no source.

### Non-blocking Suggestions
- In the e2e spec, `expect(scroller.right).toBeGreaterThan(scroller.left)` is a sanity assertion that proves nothing
  about the feature. It is harmless.

### Follow-up candidates (not filed)
- None from this change.
