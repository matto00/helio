## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed commit: `a18c739ba96c453827e0a8b46e32d81433b5cbf7` on `bug/upload-image-urls-api-origin/HEL-2104`.
Diff base (resolved live by `resolve-review-base.sh`): `638c31ad53c91c175bb1dab7ee04d56fbe663c07`.

### Phase 1: Spec Review — PASS
Issues: none blocking.

- AC1 (prod check) was done at Setup and is recorded in `ticket.md`. Image panel and markdown were found broken, and the image background correct, so AC2 applies.
- AC2: every client-built upload URL now goes through one helper, `frontend/src/services/uploadImageUrl.ts`. It has one `export function uploadImageUrl`, and `resolveUploadImageUrl` maps `/api/uploads/image/<id>` and `helio://uploads/image/<id>` to `${API_BASE_URL}/api/uploads/image/<id>`.
  - Callers: `ImagePanel.tsx` (resolves before the protocol allow-list), `markdownUrls.ts`, `theme/dashboardCanvasImage.ts`, and `DashboardImageBackgroundEditor.tsx`.
  - A grep of non-test `frontend/src` finds no other builder of `/api/uploads/image/`. The remaining hits are comments, the `POST /api/uploads/image` upload call, and a test fixture.
- The tests fail on a root-relative URL when an API base is set (verified red, see below). The share-viewer path is covered by `PublicDashboardViewerPage.uploadOrigin.test.tsx`.
- No AC was reinterpreted. Rendering `helio://` refs in an Image panel goes beyond the literal ticket, but design Decision 1a and the skeptic's design round 2 record and justify it: it is the form helio-mcp documents for `imageUrl`, and it rendered a placeholder everywhere before.
- tasks.md: all items are checked and match the diff. The spec deltas (`image-panel-type`, `markdown-panel-content-source`) keep every original scenario and add the API-origin scenarios. `docs/uploads.md` and the code comments are updated.
- No backend, schema or API change, as stated in the plan.
- CONSTRAINTS C1–C4: honored in the diff. On C2, see "Red-first deviation" below.

#### Red-first deviation (C2: "red run committed as .txt before implementation")
The pre-commit hook's `tsc` step refuses a red-only commit, because `uploadImageUrl.test.ts` imports a module that does not exist yet. So the red tests, `evidence/red-run.txt` and the fix all land in one commit. The stated rule allows exactly this: if the hook refuses a red commit, keep the red run as `.txt` evidence and say so in the PR.

I verified that the red is genuine rather than taking the file on trust. `red-run.txt` is a hand-written summary with `<id>` placeholders, not raw output, so I re-ran it.
- Method: a throwaway worktree detached at the base commit, only the three new test files copied in, and a fresh `npm ci`.
- Result: 3 of 3 suites and 6 of 6 tests fail, each for the stated reason:
  - TS2307 missing module (the helper test).
  - `src="/api/uploads/image/…"` where the API-origin URL is expected (ImagePanel, path form).
  - `null` img, meaning the placeholder rendered (ImagePanel, `helio://` form).
  - Root-relative strings from `resolveMarkdownUrl` and the MarkdownPanel.
  - Root-relative markdown in the share viewer.

  This matches `red-run.txt` test for test.
- Extra check: the share-viewer test asserts markdown before the image, so at base its image assertion is hidden. I applied the HEAD helper and `markdownUrls.ts` but left `ImagePanel.tsx` unfixed. The test then fails at line 77 (`Received "/api/uploads/image/…"`), so the image half is load-bearing on its own.
- The throwaway worktree was removed afterwards.
- Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-2104/evidence/.concertino/scratch/HEL-2104/evaluator-1-red-reproduction.txt`

Judgment: the deviation is acceptable under the stated rule, provided the PR body says the red is in `evidence/red-run.txt` because the hook refused a red-only commit. That is a condition on the delivery step, not a code change.

### Phase 2: Code Review — PASS
Gates, run fresh in `WORKTREE_PATH` after `nice -n 19 npm ci`:
- `npm run lint`: clean (zero warnings).
- `npm run format:check`: all files pass.
- `npm run typecheck`: clean.
- `npm --prefix frontend run build`: succeeds. A `uploadImageUrl-*.js` chunk is emitted. The >500 kB chunk warning predates this change.
- `npm test` (3 workers): root 133/133 suites and 1373/1373 tests; frontend 1198/1198 suites and 12200/12200 tests. Exit 0.
- `sbt testFull`: not applicable (no `backend/**` change).

Review:
- CONTRIBUTING / DESIGN [mechanical]: no violations found. Imports are relative module imports with no inline FQNs. No new styles or tokens. Every touched or created file is well under 400 lines: helper 35, its test 59, panel test 51, viewer test 79, `ImagePanel.tsx` 103.
- DRY: `SAFE_ID` and the `helio://` prefix moved out of `markdownUrls.ts` into the helper. There is now one builder instead of three, and the duplicate export in `dashboardCanvasImage.ts` is removed, not re-exported.
- Security:
  - The helper only matches an exact single-slash `/api/uploads/image/<SAFE_ID>` or `helio://uploads/image/<SAFE_ID>`. A `.`/`..` id, a slash, a query, a hash, an empty id and `//evil.com/x` all pass through unchanged, and each case is unit-tested.
  - In `ImagePanel`, the resolved URL still goes through the existing protocol allow-list.
  - In markdown, an unresolved URL still goes through `defaultUrlTransform`. A resolved URL skips it, but it is built from config plus a validated id.
- Behavior when `API_BASE_URL` is empty (dev/e2e) is unchanged. Under the empty env mock the existing ImagePanel, markdown, MarkdownPanel, background-editor and share-viewer tests still pass. The helper test covers the empty base with a mutable getter mock.
- Tests are meaningful. A mutation of the helper turns 9 tests red (executor's `mutation.txt`), and I independently showed red at base plus the partial-fix mutation above.
- No dead code, no TODOs, no over-engineering.

### Phase 3: UI Review — PASS
Setup:
- Servers: `start-servers.sh` and `assert-phase.sh servers` (PASS) on ports 7536 and 10443, against the lane-private DB `helio_hel2104`, newly created. The backend migrated it: `flyway_schema_history` has 154 rows.
- The shared Playwright MCP browser tab was on another lane's port (7538), so I did not navigate it. I used a separate headless Chromium from a script in scratch, against port 7536 only.
- Seed data: a local test user, a dashboard, a 64x64 PNG upload, and three panels:
  - an Image panel with `/api/uploads/image/<id>`;
  - an Image panel with `helio://uploads/image/<id>`;
  - a markdown panel with both forms.

Results:
- Same-origin, no regression. At 1440, 1100, 768 and 390 wide, the dashboard renders 4 upload `<img>` elements: both Image panels and both markdown images, rendered by the real react-markdown rather than the jest mock. Each has `src="/api/uploads/image/<id>"`, `complete: true`, `naturalWidth: 64`, and is visible.
  - Every image response is `200 image/png`.
  - No placeholders and no horizontal overflow at any width.
  - The `helio://` Image panel now renders the image. It was the placeholder before this change.
- Console: one error, a `401 /api/auth/me` on the login page before sign-in (the session probe). None occurred during the dashboard flow.
- Cross-origin rendering cannot be shown here because dev and e2e are same-origin. The unit tests with a mocked base are the proof, as the design states. The live prod check is owner-side after the next release.
- Evidence:
  - `/home/matt/Development/helio/.concertino/runs/HEL-2104/evidence/.concertino/scratch/HEL-2104/eval1-ui-check.json`
  - `/home/matt/Development/helio/.concertino/runs/HEL-2104/evidence/.concertino/scratch/HEL-2104/eval1-dashboard-1440.png`
- The servers were stopped with `stop-servers.sh`, and both ports are free.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- PR body (delivery step): state that the hook's `tsc` refused a red-only commit, so the red run is kept as `openspec/changes/build-upload-urls-against-api-origin/evidence/red-run.txt`. Also say that it is a summary, and that the evaluator independently reproduced it at the base commit.
- `evidence/red-run.txt` is hand-summarised with `<id>` placeholders. Raw jest output would make it self-authenticating. My reproduction covers the gap for this run.
- The lane DB `helio_hel2104` holds evaluator seed data (user `eval2104@example.test`, one dashboard, three panels, one upload). It can be dropped at cleanup.
