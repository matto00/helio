# HEL-2253: A slow server can hold a REST or URL source read open far past its deadline

## Description

REST and URL sources start their read timeout only after the response headers arrive. Nothing in Helio's own code bounds the wait for connect and headers, so a server that answers very slowly, or never, keeps a read open well past its deadline. While it is open it holds shared capacity. REST sources are live for every user, and a user chooses the server, so one user could slow other users' reads.

Where (main at 33b8fb18a): `RestRequestIssuer.send` and `ContentSourceSupport.fetchUrl` call `singleRequest(...)`, then apply `toStrict(timeout, ...)` to the body only.

Measured on the HEL-568 branch against a local test server:

- Server that never answers: a GET failed only after 183.8 s (6 attempts, each ended by the 30 s idle timeout). A POST failed after 30.8 s.
- Server that sends one header byte every 2 s: still open when the probe stopped at 200 s. Each byte resets the idle timeout, so no upper bound is known.
- Held meanwhile: an opt-in large read holds the shared large-read permit. A default read holds the tenant's principal slot and body reservation.

From reading the code, not measured: the 120 s paged-run deadline and the 15 s connection-test deadline answer the caller but don't abort the request.

HEL-568 fixes the same problem for the object-storage reads (`GuardedObjectFetch`). Reuse its abort mechanism.

origin_kind: followup. origin_ticket: HEL-568. Priority High. Labels Bug, Follow-up.

## Acceptance Criteria

- AC1: one deadline covers connect, headers and body, retries included, for REST reads (single and paged), the connection test and `fetchUrl`.
- AC2: when it passes, the caller gets the existing curated error, the connection is really closed, and the permit, slot and reservation are released.
- AC3: a permit is never released while a read may still be buffering bytes.
- AC4: tests are red first against a server that never sends headers, one that trickles headers, and one that trickles the body, and they check that the server sees the connection close.
- AC5: every other outbound HTTP client is listed with whether it has the same gap (listed with evidence, not fixed here).

## Driver constraints (dispatch, claims verified in premise-validation)

- HEL-597's 429/backoff behaviour stays, inside the one deadline. HEL-1961, HEL-1877, HEL-1964, HEL-1013 rules unchanged.
- The egress guard and connection pinning (`validateAndResolve`, `pinnedPoolSettings`) are unchanged, and that is proven.
- A permit, slot or reservation is released only once the read has really ended, never on a timer alone.
- Decide in the design whether the deadline covers the host lookup, and say what is held while it finishes.
- Do not absorb HEL-1997 (the server's 20 s request timeout) or HEL-1873 (`isBlockedAddress` ranges). No migration. No test waits 30 s.
