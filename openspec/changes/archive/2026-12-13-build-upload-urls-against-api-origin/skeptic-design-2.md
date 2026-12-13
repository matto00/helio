## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 638c31ad53c91c175bb1dab7ee04d56fbe663c07. The branch is still at main, and the change dir is untracked. I made no prod requests and read no .env file.

### What I verified (with evidence)

- **Spawn guard**: `assert-cwd.sh` printed `READY ... branch=bug/upload-image-urls-api-origin/HEL-2104`.
- **Round-1 CR 1 (helio:// in an Image panel `imageUrl`)**: resolved by option (a).
  - Design Decision 1 has `resolveUploadImageUrl` map `helio://uploads/image/<SAFE_ID>` as well, and Decision 1a records why.
  - The Context bullet now matches `helio-mcp/src/tools/placements.ts:90-91`, which offers both forms: the served `url` and the `helio://` ref.
  - The spec delta adds the scenario "Image panel with a helio upload ref renders the image".
  - Task 1.2 adds helper cases for it. Task 1.3 adds an ImagePanel red test for it.
  - Ordering holds. With an empty base the helio ref becomes `/api/uploads/image/<id>`, which takes the existing same-origin literal branch (`ImagePanel.tsx:36`). With a mocked https base it takes the `parsed.href` branch.
  - Backend: `ImagePanel.scala:35` stores any string. A grep of `backend/src/main` for `helio://uploads` and `api/uploads/image` finds no reference-tracking or cleanup code that parses `imageUrl`. Rendering helio refs therefore exposes no upload-GC hazard.
- **Round-1 CR 2 (markdown assertion mechanism)**: resolved.
  - Decision 5 and task 1.3 now assert that the transformed URL appears in `[data-testid="markdown-content"]`, and forbid unmocking react-markdown.
  - This matches `src/test/reactMarkdownMock.tsx`. It applies `urlTransform` to link and image targets in the text, and its `defaultUrlTransform` passes absolute `https:` URLs through.
- **Round-1 CR 3 ("one builder")**: resolved.
  - Decision 1 and task 2.1 REMOVE the `uploadImageUrl` export from `theme/dashboardCanvasImage.ts`. They re-point both that file and `DashboardImageBackgroundEditor.tsx:6` at `services/uploadImageUrl.ts`.
  - Task 2.6 greps for exactly one `export function uploadImageUrl`.
  - Current consumers, from a grep for `uploadImageUrl|uploads/image` across non-test `frontend/src`: `dashboardCanvasImage.ts:31,65`, `DashboardImageBackgroundEditor.tsx:61`, `ImagePanel.tsx`, `markdownUrls.ts:36`, and the `panelService.ts:130` comment. All are covered by tasks 2.1-2.3 and 3.1.
- **Round-1 non-blocking notes were adopted**:
  - Placement moved to `frontend/src/services/` with a README line. `services/README.md` describes non-UI cross-feature infrastructure, and the module sits beside `httpClient.ts`, so this fits.
  - Mutable env mock or two files, and `jest.requireActual` spreading to keep `IS_DEV`/`MCP_ORIGIN`. Confirmed: `src/test/envMock.ts` exports exactly those three names.
- **Spec deltas are well formed**: each MODIFIED requirement header matches the live spec verbatim:
  - `openspec/specs/image-panel-type/spec.md:8`
  - `openspec/specs/markdown-panel-content-source/spec.md:8`

  Every original scenario is retained. The only edits are the API-origin wording and added scenarios, so archiving will not silently drop a scenario.
- **The share-viewer test is grounded in the tree**:
  - `PublicDashboardViewerPage.layout.contentPanels.test.tsx:113` already asserts the image src `/api/uploads/image/abc` under the default empty env. The design keeps such tests, which also serves as the `""` regression.
  - The fixtures live at `frontend/src/features/dashboards/test/PublicDashboardViewerPageLayoutFixtures.tsx`. The design names only the file, not its directory, but it is findable.
- **AC coverage**:
  - AC1 (the prod check): done and recorded in ticket.md.
  - AC2 (every upload URL built against the API origin, with a test that fails on a root-relative URL): tasks 1.2-1.4 (red first), 2.1-2.3 and 2.4 (mutation), across ImagePanel, markdown, the background, and the share viewer.
  - AC3 (close with evidence if everything works): not applicable, since the probe found breakage.
  - No scope drift: frontend only, no API or schema change, so no contract delta is needed.
- **Placeholders**: none. The `TBD` in the live image-panel-type spec's Purpose line is pre-existing and is not touched by this delta.

### Verdict: CONFIRM

### Non-blocking notes

- proposal.md "What Changes" and its `image-panel-type` capability bullet mention only the root-relative path. The design and spec now also resolve `helio://` refs in an Image panel. Worth a one-line sync in the proposal.
- `API_BASE_URL` is not trailing-slash-normalised (`config/env.ts:1`, unlike `MCP_ORIGIN`). The existing background builder and `httpClient` share that assumption, and the prod value has no trailing slash. Normalising it in the helper would be a cheap hardening, but it is optional.
- Design Decision 5 cites `PublicDashboardViewerPageLayoutFixtures.tsx` by filename only. Its path is `frontend/src/features/dashboards/test/`.
- The markdown spec scenarios speak of "the rendered `<img>` src". The unit proof is the transform output under the react-markdown mock, which is the accepted precedent. No e2e can exercise cross-origin behaviour (same-origin e2e). The post-release prod check stays owner-side, as the design states.
