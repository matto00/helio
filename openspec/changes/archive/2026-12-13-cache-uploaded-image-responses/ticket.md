# HEL-2105: Add Cache-Control to GET /api/uploads/image/:id

## Description

Found while delivering HEL-2083.

`GET /api/uploads/image/:id` sends no `Cache-Control` header. So every page load downloads image backgrounds and panel images again.

The route is public: the upload's UUID is the access capability (`PublicUploadRoutes`, HEL-246 D2). Uploads are immutable once stored.

## Acceptance Criteria

- The route sends a `Cache-Control` header that lets browsers cache an image for a long time. The design decides `public` or `private`, given that the UUID is the capability and the image may be on a shared dashboard.
- Error responses (`404` and the like) are not cached.
- A route test pins the header on a success and its absence on an error.

## Driver notes (claims, verified at Setup in premise-validation.md)

- Uploads are immutable: no path rewrites an upload's bytes under the same id (confirmed: `ImageUploadRepository` has insert/find only).
- Prod `/api` is served by Cloud Run directly, cross-site from Firebase Hosting, with no CDN or reverse proxy in front (confirmed from CLAUDE.md and docs/deployment.md, without touching prod).
- An upload is deleted only when its owner's account is deleted (V119 cascade); the V128 trigger then queues the stored object for the HEL-1531 deletion pass.
- The frontend appends no cache-busting query string to the image URL (confirmed: `dashboardCanvasImage.ts`, `markdownUrls.ts`, `ImagePanel.tsx`).
