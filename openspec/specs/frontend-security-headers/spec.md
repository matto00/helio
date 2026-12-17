# frontend-security-headers Specification

## Purpose
Define the response headers every frontend route is served with, the Report-Only content policy, and the check that stops them from drifting or disappearing.

## Requirements

### Requirement: Every frontend route is served with protective headers
Every response from the frontend host SHALL carry an enforced `Content-Security-Policy` with `frame-ancestors 'none'`, `X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`, a `Referrer-Policy` and a `Permissions-Policy` that does not restrict the clipboard.

#### Scenario: App, landing, legal and consent routes
- **WHEN** `/`, `/home`, `/dashboards/<id>`, `/privacy`, `/terms` or `/connect/mcp` is requested
- **THEN** all five headers are present, and the effective `Referrer-Policy` is `strict-origin-when-cross-origin`

### Requirement: Pages whose link carries a token send no referrer
Pages whose URL carries a token or code (share viewer, connector completion, email verification, password reset, OAuth callback) SHALL be served with `Referrer-Policy: no-referrer` and SHALL apply `no-referrer` in the document while shown, from one declared list.

#### Scenario: Share page
- **WHEN** `/dashboards/<id>/panels?token=<t>` is requested
- **THEN** the effective header is `no-referrer`, no request carries a path or query in its `Referer`, and requests made after the page has mounted carry no `Referer`

#### Scenario: A page is listed but not configured
- **WHEN** a page is in the token page list with no matching hosting block, or the reverse
- **THEN** a test fails naming the page

### Requirement: The content policy is reported, not enforced
Every frontend response SHALL carry `Content-Security-Policy-Report-Only` whose `script-src` is `'self'` plus hashes of the inline scripts in the built HTML, with no `'unsafe-inline'`, `'unsafe-eval'` or `'unsafe-hashes'`, and whose `connect-src` names the production API origin. `form-action` SHALL be absent, because the connector consent form is redirected to client-chosen addresses. Images SHALL be allowed from Helio, `data:` and any https host.

#### Scenario: The app runs clean
- **WHEN** the production build is driven through its main pages with the configured headers
- **THEN** no policy violation is raised

#### Scenario: A page breaks the policy
- **WHEN** an inline script with no hash runs
- **THEN** the browser test fails

### Requirement: Header drift fails CI and stops a deploy
A CI check on the built output SHALL fail when the global block or any one required header is removed or weakened, or when a script hash does not match the built HTML, or when a built page uses an element that is not in the check's fixed allow-list, an inline event handler, a `javascript:` URL, or a script that loads from anything but a path on the site itself. The check guards Helio's own four static pages against mistakes; it is not a sanitizer for hostile HTML. The frontend deploy SHALL stop when the build's API origin is not in the policy.

#### Scenario: One header removed
- **WHEN** any single required header is removed from `firebase.json`
- **THEN** the check fails naming it

#### Scenario: An inline script changes
- **WHEN** an inline script's built text changes and its hash does not
- **THEN** the check fails

#### Scenario: A page gains an element that is not listed
- **WHEN** a built page uses an element that is not in the allow-list (an `iframe`, a `select`, a `base`)
- **THEN** the check fails naming the page, the element and where the list is

#### Scenario: A script loads from somewhere else
- **WHEN** a script's `src` is a `data:` or `blob:` URL, is protocol-relative, or is any absolute URL
- **THEN** the check fails
