# HEL-1873: SSRF blocklist gaps and REST connector response size cap

## Description

Found in the Nov 24 pre-release security review. The core SSRF design is solid: it resolves the IP, pins the connection
and doesn't follow redirects.

Why:

- `services/sources/ContentSourceSupport.scala:105-111` doesn't block 100.64.0.0/10, the rest of 0.0.0.0/8, NAT64
  `64:ff9b::/96` or 6to4 `2002::/16`.
- `domain/connectors/RestApiConnectorDriver.scala:351,386` read responses with `toStrict(30.seconds)` and no byte cap,
  unlike `fetchUrl`.

Ticket comment (2026-12-23): HEL-568 (S3) hit the same gap; it was still on main at 649078483. A NAT64 address can embed
169.254.169.254, the cloud metadata address. REST, URL and SQL sources and the BigQuery, Cloud Storage and S3 sources
(those three behind flags that are off) all depend on this check. Not checked: whether production can route to either
range, so this is a gap in the guard and not a proven way in. The second item may already be done by later REST body-limit
work such as HEL-1964. Check that before building it.

## Acceptance Criteria

- [ ] The ranges above are blocked, with tests.
- [ ] REST connector reads pass a max-bytes limit, as `fetchUrl` does. (Setup check: already true on main; see design D4.)
