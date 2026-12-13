# HEL-2104: Verify upload image URLs work on prod hosting (Image panel, markdown, backgrounds)

## Description

Found while delivering HEL-2083. Not yet verified.

The Image panel and markdown panels build upload URLs that are relative to the site root (`/api/uploads/image/:id`). In production the frontend is served by Firebase Hosting and the backend by Cloud Run, on different origins with no reverse proxy (CLAUDE.md, `COOKIE_SECURE`). A root-relative URL would then point at the frontend's origin, where no upload route exists. HEL-2083's image backgrounds may use the same URL shape.

## Acceptance criteria

* First, check in production, read-only, whether an Image panel, a markdown image and an image background each load their upload. Record what each one requests and the response.
* If any is broken, every upload URL is built against the API origin, the same way the rest of the client calls the API, with a test that fails on a root-relative URL.
* If all work, close this ticket with the evidence.

## Owner ruling (2026-12-13, relayed by the driver)

Read-only unauthenticated GET/HEAD probes of the public prod frontend and API hostnames are allowed for this ticket only (at most ~20 requests, random UUIDs, no credentials, no writes).

## Prod check result (done at Setup by the orchestrator)

Evidence: `.concertino/runs/HEL-2104/evidence/.concertino/scratch/HEL-2104/prod-requests.md` (main checkout), 5 GETs.

- Frontend `https://helioapp.dev`, API `https://api.helioapp.dev` (baked `VITE_API_BASE_URL`).
- `GET https://helioapp.dev/api/uploads/image/<random uuid>` -> 200 `text/html` (app.html, the SPA catch-all).
- `GET https://api.helioapp.dev/api/uploads/image/<same uuid>` -> 404 `application/json` (the backend route).
- Image panel: BROKEN (renders the stored root-relative path). Markdown `helio://` image: BROKEN (rewritten to root-relative; deployed bundle confirms). Image background: built against `API_BASE_URL`, correct by construction, not yet deployed (HEL-2083 is after tag v0.10.3).

So the second acceptance bullet applies: fix every upload URL to use the API origin, with a red-first test, and cover the share viewer (public dashboard) path.
