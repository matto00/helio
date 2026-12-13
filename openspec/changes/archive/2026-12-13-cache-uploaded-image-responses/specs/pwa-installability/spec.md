## MODIFIED Requirements

### Requirement: API responses are never cached
The service worker SHALL treat everything under `/api/**` as network-only: no runtime caching rule may match
`/api`, and the SPA navigation fallback SHALL exclude `/api/**` via `navigateFallbackDenylist`. Authenticated
API responses SHALL never be served from any service-worker cache, preserving the semantics of the global 401
interceptor in `main.tsx`. This requirement governs service-worker caches only; the browser's own HTTP cache
follows each response's `Cache-Control` header, and the one `/api` route that opts into it is
`GET /api/uploads/image/:id` (see the `image-upload` capability).

#### Scenario: API requests bypass the cache
- **WHEN** the app requests any `/api/**` URL while the service worker is active
- **THEN** the response comes from the network as far as the service worker is concerned, and no `/api/**`
  response is stored in or served from a service-worker cache

#### Scenario: OAuth navigation is not intercepted by the SPA fallback
- **WHEN** the browser performs a full navigation to `/api/auth/google` on the same origin (dev/preview proxy)
- **THEN** the service worker does not serve `app.html` for it; the navigation reaches the server

#### Scenario: 401 handling is preserved
- **WHEN** an authenticated API call returns `401 Unauthorized` while the service worker is active
- **THEN** the 401 reaches the axios interceptor and the existing clear-auth/redirect behavior runs unchanged
