# HEL-1925: The connector completion page URL still carries the token in its query string

## Description

HEL-1010 moved the completion token off the backend lookup's query string (it is now a POST body, and the app shell sends `Referrer-Policy: strict-origin`). The page URL itself, `/connectors/complete?token=…`, still carries the token to the frontend host, where it can land in host access logs and browser history. Fixing it changes helio-mcp's `completionUrl` contract (for example, a URL fragment `#token=` that is never sent to a server).

Follow-up of HEL-1010 (origin_kind: followup). Overlaps HEL-1861 (secrets in logs, share tokens, OAuth code/state), which is out of scope here.

## Acceptance criteria

* The token never appears in a URL path or query string sent to any server (frontend host included).
* helio-mcp's `completionUrl` and the web client change together, with a seam test that the URL helio-mcp mints is the one the client reads.
* Links already issued keep working, or the change says why not.

## Driver notes (2026-12-01)

* Red first: a test showing the token in the query of the minted URL / the page request on main, committed as .txt, plus mutations.
* Check what a legacy `?token=` link should do (accept once and immediately replace the URL, or refuse), and check browser-history exposure both ways.
* Do not take on share tokens, OAuth `code`/`state` or error-log redaction (HEL-1861); note any overlap in the PR.
* The MCP deploy is the owner's alone. No migration expected.
