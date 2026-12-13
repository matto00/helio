## Context

`PublicUploadRoutes` serves `GET /api/uploads/image/:id` under `optionalAuthenticate`; the UUID is the capability (HEL-246 design Decision 2). Verified at Setup (`.concertino/runs/HEL-2105/evidence/premise-validation.md`):

- Uploads are immutable: `ImageUploadRepository` exposes only `insert`, `findById` and `existsOwnedBy`; no path writes new bytes under an existing id.
- An upload row is removed only when its owner's account is deleted (V119 `ON DELETE CASCADE`); the V128 trigger queues the stored object for the HEL-1531 deletion pass. There is no per-image delete route.
- Prod serves `/api` from Cloud Run directly, cross-site from Firebase Hosting, with no reverse proxy or CDN in front (CLAUDE.md `COOKIE_SECURE` row, `docs/deployment.md`). The PWA service worker never caches `/api/**` (`frontend/vite.config.ts`, `pwaRuntimeCaching`).
- The frontend builds the URL with no query string (`dashboardCanvasImage.ts`, `markdownUrls.ts`, `ImagePanel.tsx`), so a response header is honoured as is.

## Goals / Non-Goals

**Goals:**
- Browsers reuse an uploaded image across page loads without a network round trip.
- No error response is marked cacheable.
- A route test pins both.

**Non-Goals:**
- ETag / Last-Modified / `304` handling. With `immutable` and a 30-day `max-age` a browser does not revalidate inside the window, so a validator buys little; it would add a conditional-request path and its tests. Left out deliberately.
- A per-image delete or revoke route; changing the capability model.
- Any frontend change.

## Decisions

### D1. `private`, not `public`

`Cache-Control: private, max-age=2592000, immutable`.

- `private` lets the viewer's own browser cache keep the bytes and forbids any shared cache (a corporate proxy, or a CDN placed in front of `/api` later) from storing them. A shared cache would hold a copy reachable by anyone who learns the URL independently of the origin, and would outlive an account deletion out of the owner's and Helio's control. Prod has no shared cache today, so `public` would gain nothing now and would only widen exposure if one were added.
- A shared/public dashboard viewer is still served: an anonymous viewer's browser caches the image in its own private cache exactly like the owner's. "Private" restricts where a copy may be stored, not who may fetch.
- The response does not vary by credentials (the route ignores the optional session), so no `Vary` header is needed.

Alternative rejected: `public, max-age=31536000, immutable`. Same browser benefit, plus shared-cache storage this deployment does not use, at the cost of the deletion residue described in D3.

### D2. 30 days, `immutable`

`max-age=2592000` (30 days). The bytes behind an id never change, so any max-age is correct for freshness; the bound is chosen for deletion (D3). 30 days covers the realistic revisit pattern of a dashboard (daily or weekly opens) so nearly every repeat load is served from cache, while keeping the post-deletion residue bounded to a month rather than a year. `immutable` stops a browser from revalidating on a normal reload inside the window.

### D3. What this implies for deletion and revocation

- **The governing promise** is `frontend/privacy.html` section 6: "After you delete your account, we delete your data within 30 days, and it leaves our backups 7 days after that." It is about Helio's storage and backups; it says nothing about copies a viewer's browser already received. The 30-day `max-age` matches its 30-day horizon.
- **Account deletion:** after the owner's account is deleted the route answers `404`, and the HEL-1531 pass removes the stored object. A browser that had already displayed the image may keep showing its own cached copy for up to 30 days from its last fetch. This adds no new party who can see the image: only a browser that already received the bytes holds a copy, and that browser could already have saved it. No shared cache holds a copy (D1). No product text promises that a deleted image disappears from viewers' devices; the deletion promise (data removed from Helio's storage) is unchanged.
- **Share revocation:** the image route never consulted dashboard sharing (the UUID is the capability, HEL-246 D2), so revoking a dashboard share has never stopped a holder of the URL from fetching the image. Caching does not weaken a revocation promise that did not cover this route.

Neither weakens a stated promise, so no owner ruling is needed.

### D4. Header only on the success branch

The header is attached inside the `Some((upload, bytes))` branch only, as a `Cache-Control` header on that one `complete`. Every other outcome bypasses it structurally:
- unknown id, well-formed or not: `ImageUploadIdSegment` is `Segment.map(ImageUploadId(_))` (`IdParsing.scala:29`), so any non-empty segment matches, including a non-UUID such as `not-a-uuid`. `find` returns `None` and the route's own `None` branch completes `404` with no header. No rejection is involved;
- empty segment (`/api/uploads/image/`): the only input the matcher does not match. It falls through to `authDirectives.authenticate`: `401` for an anonymous caller, the top-level rejection handler's `404` for an authenticated one. Neither passes through this route's success branch;
- `imageUploadService.find` failing (a stored object missing from storage, or a database error): `onSuccess` fails and `TopLevelErrorHandlers.topLevelExceptionHandler`, installed outside the route at `ApiRoutesTree.scala`, answers `500`. Any header the route attaches inside itself is dropped with the failed inner response.

No `respondWithHeader` wraps the whole route, so no error path can inherit it.

**How the error pins are proven failable.** The `404` pins (unknown UUID, non-UUID) are killed by moving the header outside the success branch (`respondWithHeader` around `get`). That mutation cannot reach the `500`, which is produced outside the route. The `500` pin is killed by a header added globally at the tree: `mapResponseHeaders` adding `Cache-Control` around the whole `ApiRoutesTree.routes` value, outside `handleExceptions(topLevelExceptionHandler)`. That maps the `Complete(500)` the handler has already produced, so the `500` test turns red. A `mapResponseHeaders` around the `PublicUploadRoutes` mount itself would be inert against the `500`: the mount sits inside `handleExceptions`, and `mapResponseHeaders` is `mapResponse` → `mapRouteResult`, a `fast.map` over the inner future (pekko-http 1.1.0 `BasicDirectives`), which never runs when `onSuccess(find(id))` fails; the failure then reaches the handler, which completes the `500` with no header.

### D5. The PWA "API responses are never cached" requirement

`openspec/specs/pwa-installability/spec.md` says no `/api/**` response is stored in or served from a cache. Its intent is service-worker caches (no runtime caching rule may match `/api`; the 401 interceptor must see real responses), which this change does not touch: `pwaRuntimeCaching` (`frontend/src/pwaConfig.ts`) still matches no `/api` URL. The browser HTTP cache is a different layer. The change carries a MODIFIED delta that scopes the requirement to service-worker caches and names `GET /api/uploads/image/:id` as the one route that opts into the browser HTTP cache, so the spec is not left literally contradicted. The opted-in route is unauthenticated and never answers `401` (an absent id is `404`), so the 401-interceptor rationale is unaffected.

## Risks / Trade-offs

- A browser keeps showing a deleted account's image for up to 30 days (D3). Accepted, bounded, and private to browsers that already had it.
- Pinning one exact header string makes the test brittle to a deliberate future change; that is intended: a change to the caching contract should require editing the spec and the test together.
