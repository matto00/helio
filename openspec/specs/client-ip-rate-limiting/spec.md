# client-ip-rate-limiting Specification

## Purpose
Limits requests with no valid credential, and the sign-up, sign-in and Google start routes, per client address: how the trusted address is found behind a proxy, how it is keyed and bounded in memory, and how a wrong proxy count is detected.

## Requirements

### Requirement: The client address comes only from a trusted position
With a configured count of N trusted proxies (1 to 5) the system SHALL take the Nth entry from the end of all `X-Forwarded-For`
header lines joined in order, read from the raw header text, and SHALL ignore every other entry and every other address
header. It SHALL strip a port and brackets, treat an IPv4-mapped IPv6 address as IPv4, and key IPv6 addresses by their /64,
with a second budget of eight times the limit for their /48. A request is checked against its /64 first and its /48 second, and charged to both only when neither refuses: a request refused by its /64 SHALL NOT be charged to the /48, and one refused by its /48 SHALL NOT create or charge its /64.
It SHALL NOT resolve a host name.

#### Scenario: Caller-supplied entries do not change the key
- **WHEN** one client sends requests with different leading `X-Forwarded-For` entries, `X-Real-Ip`, `Remote-Address` or
  `Forwarded` values while the proxy's entry stays the same
- **THEN** all of them count against one bucket

#### Scenario: The proxy's entry is in a separate header line
- **WHEN** the caller's `X-Forwarded-For` line and the proxy's line are two header lines
- **THEN** the key is the proxy's entry

#### Scenario: A malformed caller entry cannot hide the proxy's entry
- **WHEN** a request over a real connection carries `X-Forwarded-For: not an address!!, 203.0.113.7` and N is 1
- **THEN** the key is `203.0.113.7`

#### Scenario: Ports and IPv6 host parts do not create new keys
- **WHEN** one IPv4 host appears with different ports, or two IPv6 addresses share a /64, with or without brackets and ports
- **THEN** they share one bucket, while two different /64s do not

#### Scenario: Rotating over a /48
- **WHEN** one client uses a new /64 of one /48 for every request
- **THEN** it is refused once the /48 has used eight times the limit

#### Scenario: One client cannot exhaust its /48 for others
- **WHEN** one /64 keeps sending after its own refusal, more than eight times the limit in total, and then another /64 of the same /48 sends
- **THEN** the second /64 is served

### Requirement: An untrusted address is never limited through a shared bucket
When the trusted entry is missing, empty, carries a zone, is not an IP literal, or is in a non-public range (`0/8`, `10/8`, `100.64/10`,
`127/8`, `169.254/16`, `172.16/12`, `192.168/16`, `224/4`, `240/4`, `::`, `::1`, `fc00::/7`, `fe80::/10`, `ff00::/8`), the system SHALL let the request
pass the address limits, SHALL NOT use a caller-supplied entry or a fixed shared key instead, and SHALL count the fault.

#### Scenario: Fewer entries than configured
- **WHEN** N is 2 and requests carry one entry or no header
- **THEN** none is refused by an address limit and a topology fault is recorded

### Requirement: Address source follows the deployment
Without Cloud Run and without a configured count (`0` counts as not configured) the system SHALL use the TCP peer address, ignoring all headers, and SHALL
not limit a peer that is missing or not a public address. On Cloud Run without a valid count, with an invalid count anywhere, or with the value `off`, address limits SHALL be
disabled; `off` SHALL log a warning at start and the other cases an error at start.

#### Scenario: Local development proxy
- **WHEN** requests arrive from a loopback or private peer with no configured count
- **THEN** none is refused by an address limit and no topology fault is logged

#### Scenario: Cloud Run without a count
- **WHEN** the service starts on Cloud Run with no hop count
- **THEN** an error naming the variable is logged and no request is refused by an address limit

### Requirement: Requests without a valid credential are limited per client address
The system SHALL count every `/api` request whose credential is absent or does not resolve against a per-address budget
(default 1200 per window). A request whose credential resolves SHALL NOT be counted or refused by it. A request whose
credential lookup fails SHALL NOT be refused by it.

#### Scenario: A valid token behind an exhausted address
- **WHEN** an address has exhausted its budget and a request with a valid PAT or session arrives from it
- **THEN** that request is served

#### Scenario: A database failure is not a limit
- **WHEN** the credential lookup fails
- **THEN** the answer is `503`, not `429`

### Requirement: Sign-up and sign-in are limited per client address
The system SHALL apply separate per-address budgets to sign-up (default 20 per hour), password sign-in together with the MFA
code step (default 50 per 15 minutes), and both Google sign-in start routes together (default 100 per 15 minutes). They SHALL apply whether
or not the request carries a credential, before the body is read, and each limit SHALL be configurable by an environment variable.

#### Scenario: Many emails from one address
- **WHEN** one address sends 51 sign-in requests for 51 different emails within 15 minutes on one instance
- **THEN** the last is `429`, and a sign-in from another address is unaffected

#### Scenario: A valid session does not lift the sign-in limit
- **WHEN** the requests carry a valid session cookie
- **THEN** the same limit applies

### Requirement: Every refusal says when to retry
Each address-limit `429` SHALL carry `Retry-After` in whole seconds (at least 1) and the standard error body. The sign-up and sign-in
messages SHALL state the wait in minutes and SHALL NOT mention an account.

#### Scenario: Sign-up limited
- **WHEN** sign-up is refused by the address limit
- **THEN** the response has status `429`, a `Retry-After` header and a message stating the wait

### Requirement: The address store is bounded and private
The system SHALL keep at most a fixed number of address keys per limit, dropping expired and then oldest windows. Without any traffic, it
SHALL drop an address within one minute after its window ends. It SHALL NOT write a
client address to a log line or to the database.

#### Scenario: Key flood
- **WHEN** more distinct addresses than the maximum arrive
- **THEN** the number of stored keys never exceeds the maximum and new addresses are still counted

#### Scenario: Addresses expire without traffic
- **WHEN** an address was counted, its window ends and no further request arrives for a minute
- **THEN** the store holds no key for it

### Requirement: A wrong hop count is visible in a running service
The system SHALL compare the length of the received `X-Forwarded-For` chain with the configured count on every `/api` request.
It SHALL log an error when a chain is shorter than configured, when at least half of the requests of a window (at least 10 minutes and 20
requests) carry more entries than configured, or when the trusted entry is unusable. It SHALL log a warning at once for the first longer chain on an
instance that has not yet seen a matching one, and a confirmation for the first matching chain and at each clean window close. These lines
SHALL carry counts only.

#### Scenario: A load balancer is added
- **WHEN** the configured count is 1 and 20 requests with three entries arrive, followed by one more after ten minutes
- **THEN** a warning is logged on the first request and an error naming the configured count and the observed lengths on the last

#### Scenario: A short-lived instance behind a new proxy
- **WHEN** an instance serves a single request, with more entries than configured
- **THEN** a warning is logged

#### Scenario: The count is too high
- **WHEN** the configured count is 2 and a request arrives with one entry
- **THEN** an error is logged for that request, at most once per ten minutes

#### Scenario: A few padded requests
- **WHEN** 9 of the 20 requests of a window carry extra entries
- **THEN** no error is logged and the window is confirmed

### Requirement: A limited visitor is not told a link is dead
When the panel list of a shared dashboard answers `429`, the public viewer SHALL show a temporary "too many requests" state with a
way to try again. Every other failure SHALL keep the single "link isn't available" state. The connector completion page SHALL likewise tell a visitor
whose request answers `429` to try again shortly, not that the link is invalid.

#### Scenario: Panel list limited, then retried
- **WHEN** the panel list answers `429` and the viewer presses "Try again" after the wait
- **THEN** the temporary state is shown first and the dashboard loads afterwards

#### Scenario: Other failures stay indistinguishable
- **WHEN** the panel list answers `404`, `500` or fails on the network
- **THEN** the same "link isn't available" state is shown

#### Scenario: Connector completion limited
- **WHEN** the connector completion page's read or submit answers `429`
- **THEN** it says to try again shortly and does not say the link is invalid or expired

### Requirement: Webhook deliveries are limited per client address
The system SHALL count every request to the webhook ingest endpoint against a per-address budget before looking at its token or
signature, and SHALL count it against no other address budget. A request judged as signed SHALL have its own budget (default 6,000 per minute),
because a signing service sends every customer's deliveries from a few shared addresses; every other request SHALL use the first one (default 600 per
minute). Each SHALL be configurable by an environment variable. The refusal SHALL be the same whether or not the source or credential exists.
An address SHALL never be taken as proof of who is sending.

#### Scenario: A flood of wrong tokens
- **WHEN** one address exceeds the budget with wrong tokens
- **THEN** it gets `429` with `Retry-After` and no token lookup is made, and an address under budget is unaffected

#### Scenario: Deliveries do not spend the anonymous budget
- **WHEN** an address sends webhook deliveries
- **THEN** its budget for other requests without a credential is unchanged

#### Scenario: A shared sender above the token budget
- **WHEN** one address sends 601 verified deliveries for many sources within a minute
- **THEN** none is refused by the address limit

#### Scenario: Token and signed budgets are apart
- **WHEN** an address has used up one of the two budgets
- **THEN** its requests of the other kind are still answered
