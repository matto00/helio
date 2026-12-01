## MODIFIED Requirements

### Requirement: The API base URL is validated at configuration load

helio-mcp SHALL reject a `HELIO_API_BASE_URL` that is not an absolute `http:` or `https:` URL, that carries a query
string or fragment, or whose authority carries userinfo (a username, a password, or an empty userinfo such as
`https://@host`), when it loads its configuration (stdio and HTTP mode), with an error message that names
`HELIO_API_BASE_URL`. The message SHALL NOT contain the configured value, its username or its password. The server
SHALL NOT start with such a value.

#### Scenario: Scheme-less base is rejected

- **WHEN** `HELIO_API_BASE_URL` is `localhost:8080`, `helio.test/api` or another value that is not an absolute http(s) URL
- **THEN** configuration loading fails with a message naming `HELIO_API_BASE_URL`

#### Scenario: Non-http scheme is rejected

- **WHEN** `HELIO_API_BASE_URL` is `ftp://h` or `file:///x`
- **THEN** configuration loading fails with a message naming `HELIO_API_BASE_URL`

#### Scenario: Userinfo is rejected without being echoed

- **WHEN** `HELIO_API_BASE_URL` is `https://ops@h`, `https://ops:pw@h`, `https://ops:p%40ss@h`, `https://:pw@h`, `https://@h` or `https://:@h`, in stdio or HTTP mode
- **THEN** configuration loading fails with a message naming `HELIO_API_BASE_URL` and stating that it must not contain userinfo
- **AND** the message contains neither the username nor the password, in raw or encoded form

#### Scenario: An `@` outside the authority is not userinfo

- **WHEN** `HELIO_API_BASE_URL` is `https://h/a@b`
- **THEN** configuration loads

#### Scenario: Valid bases are accepted

- **WHEN** `HELIO_API_BASE_URL` is unset (default `http://localhost:8080`), `https://h`, `https://h/helio` or `https://h/helio/`
- **THEN** configuration loads, and the prefixed forms target the same request URLs

### Requirement: The API base URL's userinfo never appears in output

helio-mcp SHALL NOT write the username or password of `HELIO_API_BASE_URL` (or of any request URL built from it)
to stderr, to an error message, to an error's URL field, or to a tool result. Where a URL carrying userinfo is shown
(a client built directly with such a base URL, configuration load being the first layer that refuses it), the
userinfo SHALL be masked as `***` and the scheme, host, port and path prefix SHALL stay visible. A URL without
userinfo SHALL be shown exactly as configured.

#### Scenario: Startup line masks userinfo

- **WHEN** the stdio server starts with `HELIO_API_BASE_URL=https://ops:pw@helio.example:8443/helio`
- **THEN** it prints no targeting line and exits non-zero with a stderr message naming `HELIO_API_BASE_URL`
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
