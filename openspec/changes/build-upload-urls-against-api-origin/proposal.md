## Why

In production the frontend (`https://helioapp.dev`, Firebase Hosting) and the API (`https://api.helioapp.dev`, Cloud Run) are different origins with no `/api` rewrite. Image panels and markdown images render the upload URL root-relative (`/api/uploads/image/<id>`), so the browser asks Firebase Hosting, which answers `200 text/html` with the SPA shell: every uploaded image in an Image panel or a markdown panel is a broken image in prod. A read-only prod probe on 2026-12-13 confirmed it (see `ticket.md`).

## What Changes

- One client helper resolves an upload image URL against the API origin (`API_BASE_URL`), the same base every other client API call uses. In dev and e2e `API_BASE_URL` is empty, so URLs stay root-relative there and nothing changes.
- The Image panel renders a stored root-relative upload path (`/api/uploads/image/<id>`) or a `helio://uploads/image/<id>` ref (a form helio-mcp documents for `imageUrl`, which today renders the placeholder everywhere) as `<API origin>/api/uploads/image/<id>`. Stored panel config is not rewritten; resolution happens at render.
- Markdown resolves `helio://uploads/image/<id>` and a literal root-relative `/api/uploads/image/<id>` to the API origin.
- The dashboard image background (HEL-2083) keeps its already-correct URL but builds it through the same helper, so there is one builder.
- The public share viewer renders Image and markdown panels through the same components, so it is fixed by the same change and covered by a test.
- `docs/uploads.md` states that the client resolves upload URLs against the API origin.
- No backend, schema or API change: `POST /api/uploads/image` still returns a root-relative `url` (the backend does not know its public origin).

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `image-panel-type`: an internal upload path renders from the API origin rather than the page origin.
- `markdown-panel-content-source`: `helio://uploads/image/<id>` and literal `/api/uploads/image/<id>` URLs resolve to the API origin.

## Impact

- Frontend only: `frontend/src/features/panels/ui/ImagePanel.tsx`, `frontend/src/features/panels/ui/markdownUrls.ts`, `frontend/src/theme/dashboardCanvasImage.ts`, a new shared helper, their tests, and `docs/uploads.md`.
- Affects every surface that renders these components: dashboard grid, story/mobile layouts, panel detail/editor previews, the public share viewer.
- Takes effect in prod at the next frontend release; no data migration.
