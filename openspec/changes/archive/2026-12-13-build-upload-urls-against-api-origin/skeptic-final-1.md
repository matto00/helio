## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: `ea0aefdafc194d7c75db704d5cd707af6ba5c901` (implementation a18c739ba plus a clean merge of origin/main 46ddf154f).
Diff base, resolved live via `resolve-review-base.sh` (main/origin): `46ddf154f4ecba1d2628dc8e3ee5536164bf8e95`. Exit 0.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` returned `READY ambient=/home/matt/Development/helio/.concertino/scratch/driver branch=bug/upload-image-urls-api-origin/HEL-2104`.
- **The diff:** `git diff 46ddf154f...HEAD` has 23 files. The code files are `services/uploadImageUrl.ts` (new, 35 lines), `ImagePanel.tsx`, `markdownUrls.ts`, `theme/dashboardCanvasImage.ts`, `DashboardImageBackgroundEditor.tsx` (import only), 3 new test files, and docs and comments. There is no backend, schema or API change.
- **AC1 (prod check):** The evidence is in `/home/matt/Development/helio/.concertino/runs/HEL-2104/evidence/.concertino/scratch/HEL-2104/prod-requests.md`. It records 5 unauthenticated GETs:
  - `helioapp.dev/api/uploads/image/<uuid>` returns 200 `text/html`, the SPA catch-all.
  - `api.helioapp.dev/...` returns 404 JSON, the backend route.
  - The deployed bundle bakes in `https://api.helioapp.dev` and contains the root-relative markdown builder.

  So the Image panel and markdown are broken in prod. The image background is built against the API base, so it is correct by construction. Each surface's request and response is recorded, and AC2 applies.
- **AC2 (every upload URL built against the API origin):**
  - `grep -rn "uploads/image|uploadImageUrl|resolveUploadImageUrl|helio://"` over non-test `frontend/src` finds every builder, and each one goes through `services/uploadImageUrl.ts`:
    - `ImagePanel.tsx:26` resolves before the protocol allow-list.
    - `markdownUrls.ts:29` is the urlTransform. `MarkdownPanel.tsx:23` wires it to ReactMarkdown.
    - `dashboardCanvasImage.ts:59` builds the background.
    - `DashboardImageBackgroundEditor.tsx:61` builds the editor preview.
  - The remaining hits are comments and the `POST /api/uploads/image` upload call, which already goes through the axios `baseURL`.
  - Image panels in the story layout and the share viewer render through the same `ImagePanel`/`ImageRenderer`.
  - No canvas or export path fetches images (grep for html2canvas, toDataURL and toPng finds nothing).
  - The builder uses `API_BASE_URL`, the same constant `httpClient.ts:13` uses as `baseURL`. That is "the same way the rest of the client calls the API".
- **Cross-origin viability, checked beyond the claims:**
  - The backend `PublicUploadRoutes.scala` is unauthenticated (the id is the capability). It sets only `Cache-Control`, with no `Cross-Origin-Resource-Policy` or COEP anywhere in `backend/src/main`.
  - `frontend/firebase.json` and `index.html` have no CSP or `img-src`.
  - So a cross-origin `<img>` to the API host is not blocked.
- **Tests fail on a root-relative URL (independent red, a different mutation from the evaluator's):**
  - Setup: a scratch worktree, detached at HEAD and removed afterwards. In it I mutated `uploadImageUrl` to `return \`${UPLOADS_PATH_PREFIX}${uploadId}\`` (root-relative even with an API base), then ran a fresh `npm ci`.
  - Run: `jest --maxWorkers=3` on the 3 new suites plus `dashboardCanvasImage`.
  - Result: 4/4 suites failed and 10/31 tests failed. Each failed with `Expected "https://api.example.test/api/uploads/image/3f2b…" / Received "/api/uploads/image/3f2b…"`, or with a missing `src` attribute on the ImagePanel. The share-viewer markdown failed the same way, `![logo](/api/uploads/image/…)`.
  - The evaluator's base-commit reproduction (`evaluator-1-red-reproduction.txt`) and the committed `evidence/red-run.txt` agree. The tests are genuinely load-bearing.
  - The markdown assertions run through `test/reactMarkdownMock.tsx`, which applies the supplied `urlTransform` to link and image targets. They therefore exercise the real `resolveMarkdownUrl` that `MarkdownPanel` passes in.
- **Gates, run fresh on HEAD after `nice -n 19 npm ci`:**
  - `jest --maxWorkers=3` over the related suites (uploadImageUrl, uploadApiOrigin, uploadOrigin, ImagePanel, markdownUrls, MarkdownPanel, dashboardCanvasImage, DashboardImageBackground, PublicDashboardViewerPage) passed: 22/22 suites, 114/114 tests.
  - `npm run lint` exited 0, `npm run typecheck` exited 0, and `npm run format:check` (frontend) exited 0.
  - I relied on the evaluator's full-suite result (frontend 1198/1198 suites), because the change is confined to these modules.
- **Security of the resolver:**
  - It matches only an exact `/api/uploads/image/<SAFE_ID>` or `helio://uploads/image/<SAFE_ID>`.
  - `..`, `.`, a slash, a query, a hash, an empty id and `//evil.com/x` all pass through unchanged, and each case is unit-tested.
  - Unresolved markdown URLs still go through `defaultUrlTransform`, and ImagePanel still applies its http(s) allow-list.
- **Specs:** The `image-panel-type` and `markdown-panel-content-source` deltas match the behaviour, including the same-origin (empty base) scenario. Every scenario is covered by a test. Rendering a `helio://` ref in an Image panel goes beyond the ticket, but it is recorded in the design and the specs and was accepted at design round 2.
- **File size:** every created or touched file is at most 103 lines.
- **UI / design judgment:** There is no visual, styling or token change. The only rendered difference is the `src` origin, and it is identical in dev, where the base is empty. The evaluator's same-origin browser run (`eval1-ui-check.json`, 4 upload images loading at 4 widths) covers regressions. A cross-origin live render cannot be produced locally without changing the dev env, so I did not start servers. There is no design-standard surface to judge, and no light/dark parity concern.

### Verdict: CONFIRM

### Non-blocking notes
- The PR body should say that the pre-commit `tsc` hook refused a red-only commit. That is why the red run is the hand-summarised `evidence/red-run.txt` inside the implementation commit. The body should also say that the red was reproduced independently, by the evaluator at the base commit and by this skeptic with a root-relative mutation.
- `uploadImageUrl` concatenates `${API_BASE_URL}/api/...`. A trailing slash in the `VITE_API_BASE_URL` secret would give `//api`. The prod bundle shows `https://api.helioapp.dev` and the HEL-2083 background already relied on the same concatenation, so this is not a regression. Trimming it like `MCP_ORIGIN` does would be cheap hardening.
- After the next release, the owner-side live check in prod remains the final proof of the cross-origin render.
