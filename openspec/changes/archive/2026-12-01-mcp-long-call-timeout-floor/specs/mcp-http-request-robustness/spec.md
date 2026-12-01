## MODIFIED Requirements

### Requirement: Model-backed routes get a longer timeout

Requests to `POST /api/dashboards/:id/ask` and `POST /api/refinements`, the synchronous pipeline run
`POST /api/pipelines/:id/run` (dry or real), and the multipart CSV content upload `POST /api/data-sources` SHALL use a
timeout of 120 seconds, or the configured request timeout when that is larger. Every other request, including the
image upload `POST /api/uploads/image` and a CSV source created from a URL, SHALL use the configured request timeout.

#### Scenario: Ask is not cut at 30 seconds

- **WHEN** an ask request takes 90 seconds with the default configuration
- **THEN** it completes normally, and it would time out only after 120 seconds

#### Scenario: A synchronous pipeline run is not cut at 30 seconds

- **WHEN** `run_pipeline` waits on the backend with the default configuration
- **THEN** the request is not abandoned at 30 seconds, and it times out only after 120 seconds

#### Scenario: A CSV content upload is not cut at 30 seconds

- **WHEN** `create_csv_data_source` uploads `content` and the backend has not answered within 30 seconds, with the default configuration
- **THEN** the request is not abandoned at 30 seconds, and it times out only after 120 seconds

#### Scenario: A configured timeout above 120 seconds wins

- **WHEN** `HELIO_API_TIMEOUT_SECONDS` is 200 and a pipeline run, CSV content upload, ask or refinement request waits on the backend
- **THEN** the request times out after 200 seconds

#### Scenario: Other requests keep the configured timeout

- **WHEN** any other request, such as a pipeline read or an image upload, waits on the backend with the default configuration
- **THEN** it times out after 30 seconds
