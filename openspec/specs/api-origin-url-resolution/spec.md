# api-origin-url-resolution Specification

## Purpose
Every browser request or URL the web client builds for the Helio API targets the configured API origin, so a production deployment whose SPA and API live on different origins never sends an API request to the SPA host.

## Requirements

### Requirement: Client-built API URLs target the configured API origin
Every request the web client sends to the Helio API, and every API URL it hands to the browser (navigation, `<img>`/`<a>` attributes, streams), SHALL be built from the configured API base origin followed by the `/api/...` path. When no API base is configured, the URL SHALL be the root-relative `/api/...` path, unchanged from today.

#### Scenario: Run-status stream on a separate API origin
- **WHEN** the API base is configured as `https://api.example.test` and a pipeline's live run-status stream opens
- **THEN** the stream request targets `https://api.example.test/api/pipelines/<id>/run-events`

#### Scenario: The dashboard's run stream and joint reads on a separate API origin
- **WHEN** the API base is configured as `https://api.example.test` and a dashboard opens its run stream and refreshes after a run
- **THEN** the requests target `https://api.example.test/api/run-events` and `https://api.example.test/api/run-reads`

#### Scenario: Latest-run reconcile on a separate API origin
- **WHEN** the API base is configured as `https://api.example.test` and the client reconciles a pipeline's latest run
- **THEN** the request targets `https://api.example.test/api/pipelines/<id>/runs/latest`

#### Scenario: No API base configured
- **WHEN** the API base is empty (dev and e2e)
- **THEN** every such URL is the root-relative `/api/...` path

### Requirement: API base trailing slash is ignored
A configured API base ending in one or more `/` characters SHALL be treated as the same origin without them, so no built URL contains `//api`.

#### Scenario: API base with trailing slash
- **WHEN** the API base is configured as `https://api.example.test/`
- **THEN** the run-status stream request targets `https://api.example.test/api/pipelines/<id>/run-events`

### Requirement: New root-relative API URLs are rejected by the lint gate
The frontend lint gate SHALL fail when production source code (not tests) uses a root-relative `/api` URL as a browser request or URL outside the allowed API-URL builders. The allowed builders are the argument of `apiUrl(...)`, the first argument of the `httpClient` request methods `get`, `post`, `put`, `patch` and `delete`, and the `url` property of the first (config) argument of `httpClient.request`. The gate SHALL also fail when production source code other than the environment module reads the raw API base environment variable directly.

#### Scenario: A bare `/api` fetch is added
- **WHEN** a production source file calls `fetch` with a URL beginning `/api/`
- **THEN** the frontend lint gate reports an error naming the rule

#### Scenario: The raw API base is read outside the environment module
- **WHEN** a production source file other than `frontend/src/config/env.ts` reads `import.meta.env.VITE_API_BASE_URL` (dot access, bracket access or destructuring)
- **THEN** the frontend lint gate reports an error

#### Scenario: A `/api` string in a non-URL position of an httpClient call
- **WHEN** a production source file passes a string or template starting `/api` to `httpClient` anywhere other than the first argument of `get`, `post`, `put`, `patch` or `delete` or the `url` property of `request`'s first argument (for example a second argument, a direct string argument of `request`, or any argument of another `httpClient` member)
- **THEN** the frontend lint gate reports an error

#### Scenario: The request method's config url is allowed
- **WHEN** a production source file calls `httpClient.request({ url: "/api/x" })`
- **THEN** the frontend lint gate reports no error for that URL

#### Scenario: A template that starts with an interpolation
- **WHEN** a production source file writes a template literal whose literal part after an interpolation starts `/api` (for example `` `${base}/api/x` ``) outside the allowed builders
- **THEN** the frontend lint gate reports an error

#### Scenario: The allowed builders stay allowed
- **WHEN** a production source file calls `apiUrl("/api/x")` or `httpClient.get("/api/x")`
- **THEN** the frontend lint gate reports no error for that URL
