## MODIFIED Requirements

### Requirement: Byte-serving endpoint is unauthenticated
`GET /api/uploads/image/:id` SHALL serve the stored bytes for `id` with the recorded `Content-Type`
header, without requiring authentication, so a plain `<img src>` element can load it directly.
Unknown `id`s SHALL respond `404 Not Found`.
A `200 OK` response SHALL carry exactly `Cache-Control: private, max-age=2592000, immutable`, so a
browser may reuse the bytes for 30 days without revalidating while no shared cache (proxy or CDN)
may store them. Every other response of the route (an unknown id, a malformed id, a storage or
database failure) SHALL carry no `Cache-Control` header set by this route.

#### Scenario: Serving a valid upload
- **WHEN** `GET /api/uploads/image/<id>` is requested for a previously uploaded image, with no
  `Authorization` header
- **THEN** the response is `200 OK` with the original bytes and the recorded MIME type as
  `Content-Type`

#### Scenario: Serving an unknown id
- **WHEN** `GET /api/uploads/image/<id>` is requested for an id that was never uploaded
- **THEN** the response is `404 Not Found`

#### Scenario: A served upload is cacheable by the browser only
- **WHEN** `GET /api/uploads/image/<id>` answers `200 OK`
- **THEN** the response carries exactly one `Cache-Control` header whose value is
  `private, max-age=2592000, immutable`

#### Scenario: An error response is not marked cacheable
- **WHEN** `GET /api/uploads/image/<id>` answers `404 Not Found` (an unknown id or a malformed id)
  or a `5xx` (the stored object cannot be read)
- **THEN** the response carries no `Cache-Control` header
