## Why

A REST or URL source read has no upper bound until the response headers arrive. A server a user chose can hold a read,
and the shared capacity it holds, for minutes or without end (measured: 183.8 s against a silent server, still open at
200 s against trickled headers). The paged-run and connection-test deadlines answer the caller but leave the request
running, and an opt-in paged read gives its large-read permit back at that moment while a page may still be buffering.

## What Changes

- One deadline per outbound read covers the host lookup, connect, TLS, response headers and body, including the
  connection pool's own retries: REST single and paged reads, the connection test, and `fetchUrl` (text, PDF, image, CSV).
- When the deadline passes, the connection is closed by the kill switch HEL-568 built for object storage; the caller gets
  the error it gets today; the slot, reservation and permit are released once the aborted read has ended.
- An unpaged pipeline read gets a total limit over its 429/503 retries. The paged 120 s budget now aborts its request.
- The large-read permit of an opt-in paged read is held until the read's last request has ended.
- Connections stay reused per validated address (HEL-1254), but one request at a time owns a connection, so aborting one
  read cannot touch another.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `outbound-egress-guard`: a deadline and abort requirement for caller-influenced fetches.
- `source-read-limits`: capacity is held until the read has ended, and no longer than its deadline.
- `rest-source-rate-limit`: an unpaged run read has a total time limit across its retries.
- `rest-source-pagination`: the budget aborts the request in flight.

## Impact

Backend only: `RestRequestIssuer`, `RestPagedFetch`, `RestRetrier`, `RestApiConnectorDriver`, `LargeReadGate`,
`GuardedObjectFetch` (shares the transport wrapper), `ContentSourceSupport.fetchUrl`, `PinnedPoolSettingsCache`.
BigQuery reads go through the same issuer, so their requests are aborted too. No API, schema or migration change.

## Non-goals

- Other outbound clients (OAuth, Google token, Claude, Resend, SQL, google-auth): listed in `outbound-clients.md`, not fixed.
- The server's 20 s request timeout (HEL-1997) and the blocked address ranges (HEL-1873).
