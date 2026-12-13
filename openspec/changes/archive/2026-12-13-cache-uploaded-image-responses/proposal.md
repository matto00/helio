## Why

`GET /api/uploads/image/:id` sends no `Cache-Control` header, so a browser re-downloads every uploaded image (panel images, markdown images, and since HEL-2083 dashboard background images) on every page load. Uploads are immutable once stored, so the bytes behind an id never change and are safe to cache. (In prod the canvas background builds its URL from `API_BASE_URL` and reaches the backend; panel and markdown images use root-relative URLs whose prod reachability is a separate, unverified question listed as a follow-up candidate. The header helps every caller that does reach the route.)

## What Changes

- A successful `GET /api/uploads/image/:id` (`200`) carries `Cache-Control: private, max-age=2592000, immutable` (30 days, browser cache only).
- Every non-`200` outcome of the route (an unknown or non-UUID id `404`, a storage or database failure `5xx`) carries no `Cache-Control` header from this route, so browsers apply no long-lived caching to it.
- Route tests in `UploadRoutesSpec` pin the exact header on a success and its absence on each error outcome.
- No frontend change: the image URLs carry no cache-busting query string, so the header takes effect as is.

## Capabilities

### New Capabilities

### Modified Capabilities
- `image-upload`: the "Byte-serving endpoint is unauthenticated" requirement gains the caching contract for success and error responses.
- `pwa-installability`: "API responses are never cached" is scoped to service-worker caches (its intent), naming this route as the one `/api` response the browser HTTP cache may store. No service-worker change.

## Impact

- `backend/src/main/scala/com/helio/api/routes/sources/PublicUploadRoutes.scala` (success branch only).
- `backend/src/test/scala/com/helio/api/routes/sources/UploadRoutesSpec.scala` (new tests).
- `openspec/specs/image-upload/spec.md` and `openspec/specs/pwa-installability/spec.md` via their deltas.
- No schema, migration, API shape, or frontend change. Prod has no CDN in front of `/api` (Cloud Run serves it directly), so `private` changes nothing for any shared cache that exists today and keeps any future one out.
