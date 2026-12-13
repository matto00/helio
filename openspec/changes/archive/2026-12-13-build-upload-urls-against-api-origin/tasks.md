## Standing Constraints

- [C1] Never read, print, source or copy any .env file (including scripts/concertino/.concertino.env); no env-dumping commands.
- [C2] Red first: write the new tests, run them against the unfixed code, and commit the red output as a .txt under the change dir's evidence before writing implementation code.
- [C3] No prod requests: the prod check is done (ticket.md); no release, no concertino sync, no MCP deploy.
- [C4] Scratch and tool output only in the main checkout's .concertino/scratch/HEL-2104/; jest at most 3 workers, nice -n 19; Bash timeout 600000.

## 1. Red tests

- [x] 1.1 Run `cd frontend && nice -n 19 npm ci` in the worktree; verify it exits 0.
- [x] 1.2 Add `frontend/src/services/uploadImageUrl.test.ts` for `uploadImageUrl`/`resolveUploadImageUrl` with `config/env` mocked to `https://api.example.test`: absolute result for `/api/uploads/image/<id>` and for `helio://uploads/image/<id>`; unchanged for an absolute URL, a non-upload path, `//evil.com/x`, an unsafe id (`..`, a slash), a query/hash; plus cases with `API_BASE_URL: ""` returning root-relative (use a mutable mock object read at call time, or a second file — design Decision 5).
- [x] 1.3 Add tests (env mocked to `https://api.example.test`; a factory in a test importing wider app code spreads `jest.requireActual` of the mapped mock to keep `IS_DEV`/`MCP_ORIGIN`): `ImagePanel` renders `<img src="https://api.example.test/api/uploads/image/<id>">` for `imageUrl="/api/uploads/image/<id>"` AND for `imageUrl="helio://uploads/image/<id>"`; `resolveMarkdownUrl` returns the API-origin URL for both forms; a rendered `MarkdownPanel` shows `https://api.example.test/api/uploads/image/<id>` in `[data-testid="markdown-content"]` (the jest react-markdown mock renders text, never an `<img>`; do not unmock it); and the share viewer (`PublicPanelBody` or the public viewer page, reusing the image panel in `PublicDashboardViewerPageLayoutFixtures.tsx`) renders the image panel's `<img>` with the API-origin src and a markdown upload ref with the API-origin URL in `markdown-content`.
- [x] 1.4 Run those test files against the unfixed code; verify they fail for the stated reason (root-relative src / missing module); save the output as `openspec/changes/build-upload-urls-against-api-origin/evidence/red-run.txt` with the Write tool and commit it.

## 2. Implementation

- [x] 2.1 Create `frontend/src/services/uploadImageUrl.ts` (design Decision 1) and add a line for it to `frontend/src/services/README.md`. REMOVE the `uploadImageUrl` export from `theme/dashboardCanvasImage.ts`; make `dashboardCanvasImage.ts` and `features/dashboards/ui/DashboardImageBackgroundEditor.tsx` import it from the new module (update any test that imported it from the theme module). Verify `dashboardCanvasImage.test.ts` and the background editor tests still pass.
- [x] 2.2 Resolve upload paths and `helio://` upload refs in `ImagePanel.tsx` before the protocol allow-list (Decisions 1a, 3); verify the 1.3 ImagePanel tests and the existing ImagePanel tests (including the `//evil.example.com` case) pass.
- [x] 2.3 Make `markdownUrls.ts` use the helper for `helio://` refs and literal uploads paths (Decision 4); verify the markdown tests and existing `markdownUrls` tests pass.
- [x] 2.4 Mutation check: temporarily make the helper return the root-relative path and confirm the 1.2/1.3 tests go red, then restore; record the result in `evidence/mutation.txt`.
- [x] 2.5 Confirm by reading `frontend/src/pwaConfig.ts` and `frontend/app.html` that no service-worker route or CSP blocks a cross-origin upload image; note the finding in `evidence/mutation.txt` or a short evidence note.
- [x] 2.6 Grep `frontend/src` (non-test) for any remaining root-relative `/api/uploads/image/` builder and for `export function uploadImageUrl`; verify no builder remains outside the helper and exactly one `export function uploadImageUrl` exists; record the grep output in evidence.

## 3. Docs and gates

- [x] 3.1 Update `docs/uploads.md` to state that the client resolves upload URLs against the API origin (`VITE_API_BASE_URL`), while the API keeps returning a root-relative `url`; update code comments in `ImagePanel.tsx`/`markdownUrls.ts`/`panelService.ts` that describe root-relative rendering.
- [x] 3.2 Run `npm --prefix frontend run lint`, `typecheck`, `format:check`, and the full frontend jest suite (3 workers); verify all pass and save the summary as evidence.
- [x] 3.3 Check every file this change creates or grows is under ~400 lines.
