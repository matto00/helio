## Context

See proposal.md (Why) and ticket.md (prod probe). Current builders:

- `frontend/src/features/panels/ui/ImagePanel.tsx` `sanitizeImageUrl` returns a root-relative `/api/uploads/image/<id>` literally. Stored `imageUrl`s are root-relative because `POST /api/uploads/image` returns `url: "/api/uploads/image/<id>"` (`UploadRoutes.scala`). helio-mcp's `create_content_panel` (`helio-mcp/src/tools/placements.ts`) documents TWO forms for an image panel's `imageUrl`: the served `url` OR the `helio://uploads/image/<id>` ref. The backend stores either string, but today `sanitizeImageUrl` treats `helio:` as a non-http protocol and renders the placeholder, so the documented `helio://` form is broken in every environment.
- `uploadImageUrl` is currently exported from `theme/dashboardCanvasImage.ts` and imported by `features/dashboards/ui/DashboardImageBackgroundEditor.tsx`.
- `frontend/src/features/panels/ui/markdownUrls.ts` `resolveMarkdownUrl` rewrites `helio://uploads/image/<id>` to root-relative; a literal `/api/uploads/image/<id>` passes through `defaultUrlTransform` root-relative.
- `frontend/src/theme/dashboardCanvasImage.ts` already builds `${API_BASE_URL}/api/uploads/image/<id>`.
- `frontend/src/config/env.ts` `API_BASE_URL = VITE_API_BASE_URL ?? ""`; jest maps `config/env` to `src/test/envMock.ts` and tests override with `jest.mock(".../config/env", ...)` (precedent: `dashboardCanvasImage.test.ts`).

Every surface (grid, story/mobile layouts, detail/editor previews, `PublicPanelBody`/`PublicStoryCard` on the share viewer) renders through `ImagePanel` and the markdown components, so fixing the two builders fixes every surface.

## Goals / Non-Goals

**Goals:** every client-built upload image URL targets the API origin; one builder; red-first tests that fail on a root-relative URL when an API base is configured; a test on the share-viewer path.

**Non-Goals:** changing the backend response (it does not know its public origin); migrating stored `imageUrl`s; changing non-upload root-relative URLs; other root-relative API calls elsewhere in the client (out of scope, reported as follow-up candidates if found).

## Decisions

1. **One shared helper module, `frontend/src/services/uploadImageUrl.ts`** (beside `httpClient.ts`, the existing non-UI home of the API origin; it imports `API_BASE_URL` from `"../config/env"` so jest's `^.*/config/env$` moduleNameMapper applies; add a line to `services/README.md`). It exports:
   - `uploadImageUrl(id)` -> `${API_BASE_URL}/api/uploads/image/${id}`.
   - `resolveUploadImageUrl(url)` -> if `url` is exactly a root-relative uploads path (`/api/uploads/image/<SAFE_ID>`, single leading slash, no query/hash) OR a `helio://uploads/image/<SAFE_ID>` ref, return `uploadImageUrl(id)`; otherwise return `url` unchanged. SAFE_ID is the existing `markdownUrls.ts` rule (`^[A-Za-z0-9._-]+$`, not `.`/`..`), moved into the helper so both callers share it.
   The old `uploadImageUrl` export is REMOVED from `theme/dashboardCanvasImage.ts`; it and `DashboardImageBackgroundEditor.tsx` import from the new module, so there is exactly one `export function uploadImageUrl` in `frontend/src`. `ImagePanel` and `markdownUrls` call `resolveUploadImageUrl`. Alternative (each site prefixes `API_BASE_URL` itself) rejected: three builders is how this bug happened.
1a. **`helio://` refs in an Image panel `imageUrl`** (the helio-mcp-documented form) resolve through the same helper, so they now render (from the API origin) instead of the placeholder. This keeps helio-mcp's docs true rather than editing them.
2. **Resolve at render, not at storage.** Stored root-relative values keep working, are portable across environments, and need no migration.
3. **ImagePanel ordering.** Resolve the upload path first, then run the existing protocol allow-list on the result. A resolved absolute `https://api...` URL takes the existing absolute-URL branch; with an empty `API_BASE_URL` the path stays root-relative and takes the existing same-origin branch, so dev/e2e behaviour is byte-identical. The `//evil.com` guard is unchanged (the helper only matches a single-slash `/api/uploads/image/<id>`).
4. **Markdown literal paths too.** A literal `/api/uploads/image/<id>` in markdown is resolved to the API origin before `defaultUrlTransform` (the spec's "raw URLs also render" promise is otherwise broken in prod).
5. **Tests.** Unit tests with `config/env` mocked to `https://api.example.test`: helper, `ImagePanel` (`<img>` src, for both `/api/uploads/image/<id>` and `helio://uploads/image/<id>`), `resolveMarkdownUrl` (returned string), a rendered `MarkdownPanel`, and the share viewer (`PublicPanelBody` or the public viewer page, reusing the image panel in `PublicDashboardViewerPageLayoutFixtures.tsx`) rendering an image panel and a markdown upload ref. Markdown mechanism: jest maps `react-markdown` to `src/test/reactMarkdownMock.tsx`, which renders the transformed markdown as text in `[data-testid="markdown-content"]` and never an `<img>`; markdown assertions are therefore "`https://api.example.test/api/uploads/image/<id>` appears in `markdown-content`" (precedent `MarkdownPanel.test.tsx`), not an img src, and nothing unmocks react-markdown. Env mocking: a hoisted `jest.mock` factory is fixed per file, so to cover both the mocked base and `""` in one file use a mutable mock object read at call time (ts-jest compiles to CommonJS), or use two files; a factory in a test that imports wider app code must keep the other env exports (`IS_DEV`, `MCP_ORIGIN`) by spreading `jest.requireActual` of the mapped mock. Each new test is run and committed red against the unfixed code first. Existing tests that assert root-relative behaviour under the default empty env stay as they are.

## Risks / Trade-offs

- [The PWA service worker intercepts the cross-origin image] -> `pwaConfig.ts` matches same-origin routes; a cross-origin GET is not routed by it. Executor confirms by reading `pwaConfig.ts`.
- [CSP blocks cross-origin images] -> prod frontend response carries no CSP header (prod probe), and `app.html` has no CSP meta (executor confirms).
- [Cookies] -> the serve route is unauthenticated; an `<img>` needs no credentials or CORS.
- [Cannot reproduce cross-origin in e2e] -> e2e runs same-origin (`API_BASE_URL` empty); unit tests with a mocked base are the proof, plus the recorded prod probe. Live prod confirmation happens only after the next release (owner).
- [File length] -> all touched files are under 100 lines today; keep each under ~400.

## Migration Plan

None. Ships with the next frontend release; rollback is a revert.
