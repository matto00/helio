# HEL-1904: helio-mcp: redact userinfo from HELIO_API_BASE_URL in logs and errors

## Description

Follow-up of HEL-1161. helio-mcp prints `HELIO_API_BASE_URL` exactly as configured in two places:

* the startup line on stderr (`helio-mcp/src/index.ts`, around line 45);
* the "can't reach the backend" error (`helio-mcp/src/httpClient.ts`, around line 287; line ~457 after HEL-1163).

If an operator puts a username and password in that URL, both places echo them. This predates HEL-1161.

## Acceptance criteria

* Both places print the URL with any userinfo removed or masked. Scheme, host, port and path prefix stay visible.
* Tests go red on main with a URL that carries userinfo, and are failable by mutation.
* Also fix two stale test labels in `helio-mcp/src/requestUrl.test.ts`:
  * the comment on the 100,000-slash guard test says it passes against the old regex, but it fails (about 10 s);
  * "RED-FIRST buildRequestUrl gives one URL…" only failed before the fix because the file did not compile, so label
    it GUARD.

## Planning additions (orchestrator premise check, 2026-12-01)

Every other place the base URL, or a request URL built from it, reaches a log line or an error message is in
scope too (driver instruction: "re-find every place ... including any HEL-1163 added"). Found on main d3c82435a:

* Node's `fetch` refuses a URL with userinfo and its TypeError message embeds the full URL
  (`Request cannot be constructed from a URL that includes credentials: https://u:pw@h/x`); the "Could not reach"
  message interpolates that cause text, so it leaks even if `${this.baseUrl}` is redacted.
* `HelioApiError.url` holds the raw request URL; every tool handler prints `for ${err.url}`, and the 429 retry warn
  line prints `${url}`.

## Notes

* `CredentialSurfaceEnumerationSpec` (backend) greps `helio-mcp/src` for the word "credential" (case-insensitive)
  and requires exactly its allow-list: new code, comments and test titles must not contain that word.
* Not live until the next helio-mcp deploy (no deploy in this run).
