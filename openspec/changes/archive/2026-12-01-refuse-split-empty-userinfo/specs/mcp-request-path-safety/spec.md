## MODIFIED Requirements

### Requirement: The API base URL is validated at configuration load

helio-mcp SHALL reject a `HELIO_API_BASE_URL` that is not an absolute `http:` or `https:` URL, that carries a query
string or fragment, or whose authority carries userinfo (a username, a password, or an empty userinfo such as
`https://@host`), when it loads its configuration (stdio and HTTP mode), with an error message that names
`HELIO_API_BASE_URL`. The empty-userinfo check SHALL apply to the value as the URL parser reads it, after removing
every ASCII tab, line feed and carriage return, so a tab or newline inside the scheme separator does not hide an
empty `@`. The message SHALL NOT contain the configured value, its username or its password. The server SHALL NOT
start with such a value.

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

#### Scenario: An empty userinfo split by a tab or newline is rejected

- **WHEN** `HELIO_API_BASE_URL` is `"https:/\t/@h"`, `"https:\t//@h"` or `"https:/\n/@h"`, in stdio or HTTP mode
- **THEN** configuration loading fails with the same message naming `HELIO_API_BASE_URL` and stating that it must not contain userinfo

#### Scenario: An `@` outside the authority is not userinfo

- **WHEN** `HELIO_API_BASE_URL` is `https://h/a@b`
- **THEN** configuration loads

#### Scenario: Valid bases are accepted

- **WHEN** `HELIO_API_BASE_URL` is unset (default `http://localhost:8080`), `https://h`, `https://h/helio` or `https://h/helio/`
- **THEN** configuration loads, and the prefixed forms target the same request URLs
