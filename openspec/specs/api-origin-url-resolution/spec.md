# api-origin-url-resolution Specification

## Purpose
Every browser request or URL the web client builds for the Helio API targets the configured API origin, so a production deployment whose SPA and API live on different origins never sends an API request to the SPA host.

## Requirements

### Requirement: Client-built API URLs target the configured API origin
Every request the web client sends to the Helio API, and every API URL it hands to the browser (navigation, `<img>`/`<a>` attributes, streams), SHALL be built from the configured API base origin followed by the `/api/...` path. When no API base is configured, the URL SHALL be the root-relative `/api/...` path, unchanged from today.

#### Scenario: Run-status stream on a separate API origin
- **WHEN** the API base is configured as `https://api.example.test` and a pipeline's live run-status stream opens
- **THEN** the stream request targets `https://api.example.test/api/pipelines/<id>/run-events`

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
The frontend lint gate SHALL fail when production source code (not tests) uses a root-relative `/api` URL as a browser request or URL outside the allowed API-URL builders.

#### Scenario: A bare `/api` fetch is added
- **WHEN** a production source file calls `fetch` with a URL beginning `/api/`
- **THEN** the frontend lint gate reports an error naming the rule
