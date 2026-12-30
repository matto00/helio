## MODIFIED Requirements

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
