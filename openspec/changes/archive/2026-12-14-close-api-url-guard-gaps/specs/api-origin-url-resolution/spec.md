## MODIFIED Requirements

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
