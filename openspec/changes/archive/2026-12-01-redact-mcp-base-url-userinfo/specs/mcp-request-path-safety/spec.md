## ADDED Requirements

### Requirement: The API base URL's userinfo never appears in output

helio-mcp SHALL NOT write the username or password of `HELIO_API_BASE_URL` (or of any request URL built from it)
to stderr, to an error message, to an error's URL field, or to a tool result. Where the URL is shown, the userinfo
SHALL be masked as `***` and the scheme, host, port and path prefix SHALL stay visible. A URL without userinfo
SHALL be shown exactly as configured.

#### Scenario: Startup line masks userinfo

- **WHEN** the stdio server starts with `HELIO_API_BASE_URL=https://ops:pw@helio.example:8443/helio`
- **THEN** stderr shows `helio-mcp: targeting https://***@helio.example:8443/helio`
- **AND** neither `ops` nor `pw` appears anywhere on stderr

#### Scenario: Unreachable backend error masks userinfo

- **WHEN** a request fails before any HTTP answer and the base URL carries userinfo
- **THEN** the error message names the masked base URL
- **AND** neither the username nor the password appears in the message, in the error's URL, or in the tool result

#### Scenario: Retry log and HTTP errors mask userinfo

- **WHEN** a request whose base URL carries userinfo is rate limited or answered with an error status
- **THEN** the stderr retry line and the error's URL show the masked request URL

#### Scenario: A base URL without userinfo is unchanged

- **WHEN** the base URL is `http://localhost:8080`
- **THEN** the startup line shows `http://localhost:8080` exactly (no trailing slash added)
