## RENAMED Requirements

- FROM: `### Requirement: The ingest endpoint is gated by the token alone`
- TO: `### Requirement: The ingest endpoint is gated by the source's own credential`

## MODIFIED Requirements

### Requirement: The ingest endpoint is gated by the source's own credential
`POST /api/ingest/webhook/:sourceId` SHALL need no session and SHALL ignore any session cookie. It SHALL accept a token only as
`Authorization: Bearer <token>`, never from the path, the query string or the body, and a signature only as the "Signed
deliveries" requirement says. A request with an `Authorization` header SHALL be judged by that header alone. For such a request, and for
one with no signature header, a missing, malformed, unknown,
replaced or revoked token, a personal access token, a token of another source, a source that does not exist, a source of
another kind, and an owner for whom `webhookSource` is off SHALL all get the same `401` status, headers and body, decided
before the body is read. A missing or unknown token SHALL cost the same one lookup whether or not the source exists. An ingest token SHALL
be refused with `401` by every other route. When the token, or the owner's flag, cannot be looked up because the lookup fails, the answer
SHALL be `503` with `Retry-After`, not `401`. A malformed `Authorization` header SHALL get the `401` and SHALL NOT be logged with its value.

#### Scenario: A database fault is not a bad token
- **WHEN** the token lookup, or the flag lookup for a valid token, fails
- **THEN** the answer is `503` with `Retry-After`, and the rows are unchanged

#### Scenario: A mistyped header does not leak the token
- **WHEN** a real server receives `Authorization: Bearer <TOKEN>` or `Bearer "TOKEN"` with the brackets or quotes left in
- **THEN** the answer is `401` and no log line holds the token

#### Scenario: Refusals cannot be told apart
- **WHEN** each refused case above is sent with the same body
- **THEN** the responses are byte-identical in status, body and headers (the date aside), and no row changes

#### Scenario: The token opens nothing else
- **WHEN** an ingest token is sent to `GET /api/data-sources` and `POST /api/hooks/run`
- **THEN** both answer `401`

#### Scenario: Token in the query string
- **WHEN** a valid token is sent as a query parameter and no `Authorization` header is present
- **THEN** the answer is the same `401`

#### Scenario: A token source that is also sent a signature header
- **WHEN** a valid token arrives together with a signature header
- **THEN** the delivery is stored, exactly as without that header

### Requirement: Deliveries are bounded before they are expensive
For a delivery judged by its token, and only after the token is accepted, the endpoint SHALL refuse, in this order and before reading the body: a content type
other than `application/json` or `application/*+json`, or any content encoding (`415`), more than 30 deliveries per minute for the source (`429`, configurable), a
declared length over 2 MiB (`413`), and no free capacity to hold the body (`503`). While reading, it SHALL refuse a body past 2 MiB
(`413`) and one not finished within 10 seconds (`408`). ("Unverified bodies are bounded on their own" says when a signed
delivery gets these refusals.) For every delivery it SHALL then refuse invalid JSON or UTF-8, or nesting deeper than 64
(`400`); and more than 10,000 rows, more than 1,000 columns, more than 8 column names that share a hash code, names
or values too dense to read safely, a U+0000, a U+FFFF or an unpaired surrogate in any name or value of a row, a row that,
flattened as a run does it, is more than 2,000,000 characters as JSON (a nested field's name repeats its parent's name, so a small
body can pass it), or a selector that does not match (`422`). Every `429` and `503` SHALL carry
`Retry-After`. Every message SHALL be fixed text that quotes nothing from the payload, and none of these SHALL be a `500`.

#### Scenario: Malformed and oversized payloads
- **WHEN** a holder of a valid token sends truncated JSON, a 3 MiB body with and without a declared length, a 100-level
  nesting, 10,001 rows and 1,001 columns
- **THEN** the answers are `400`, `413`, `413`, `400`, `422` and `422`, each with a fixed message, and the rows are unchanged

#### Scenario: Characters that cannot be stored
- **WHEN** a delivery holds `\u0000`, `\uffff` or an unpaired surrogate in a top-level name, a nested name or a value
- **THEN** each answer is the same fixed `422`, and the rows are unchanged

#### Scenario: A row too wide for a run
- **WHEN** a delivery holds one row past the width a run can write, from one long value or from long parent names over many fields
- **THEN** the answer is a fixed `422` naming the limit, and the earlier rows still preview and run

#### Scenario: Reading stored rows is bounded too
- **WHEN** the server has no free capacity for a source's rows and a preview is requested
- **THEN** the answer is the busy `503` with `Retry-After`, before the stored rows are parsed

#### Scenario: A stalled sender
- **WHEN** a holder of a valid token sends headers and then stops
- **THEN** the answer is `408` within the read deadline and the capacity it held is free again

#### Scenario: Limits tell nothing without a token
- **WHEN** an oversized body, or one of the wrong content type, is sent with a wrong token
- **THEN** the answer is the same `401` as any other refusal

### Requirement: The source page shows how to send data
The detail of a source that takes a token SHALL show the full delivery URL with a copy action, the token's state, controls to create, replace and
revoke it (replace and revoke ask for confirmation and say what stops working), and the last delivery's time and row count. A new token SHALL be shown once
with a copy action and a warning that it cannot be shown again, and SHALL NOT be kept after the section is left. The wording SHALL set
the source apart from the pipeline-run hook. An example request SHALL use a placeholder, never the token.
While no token is active the section SHALL say that deliveries are being refused and how to create a token, and that a password reset
removes it.

#### Scenario: No active token
- **WHEN** the owner opens a webhook source whose token was revoked, or removed by a password reset, and which has earlier deliveries
- **THEN** the section says there is no active token and deliveries are refused, offers to create one, and still shows the last delivery

#### Scenario: First set-up
- **WHEN** the owner opens a new webhook source and creates a token
- **THEN** the token appears once with its copy action, and after leaving and returning only its state is shown

#### Scenario: The flag is off for the owner
- **WHEN** the owner opens a webhook source while `webhookSource` is off for them
- **THEN** the section says deliveries are turned off for the account and the stored rows are kept, does not call a token
  active, offers no create or replace, and still revokes an existing token

## ADDED Requirements

### Requirement: A webhook source may belong to a signing service
Create SHALL accept an optional `service` in the config, `github` or `stripe`; any other value SHALL be `400` before anything
is stored. The service SHALL be part of the source's responses and SHALL NOT change after create. Without one the source
takes a token. An ingest token SHALL NOT be created for a source with a service, nor a signing secret for one without
(`400`).

#### Scenario: Unknown service
- **WHEN** a source is created with `service: "shopify"`
- **THEN** the answer is `400` with a fixed message and nothing is stored

### Requirement: Signed deliveries
A source with a service SHALL accept a delivery signed as that service documents, over the exact bytes received:
- GitHub: `X-Hub-Signature-256` is `sha256=` and the hex HMAC-SHA256 of the body.
- Stripe: `Stripe-Signature` holds one `t` and at least one `v1`; one `v1` equals the hex HMAC-SHA256 of `t`, a dot and the
  body. Other entries, `v0` included, SHALL be ignored, in any number and order. A `t` more than 300 seconds from the
  server's time, in either direction, SHALL be refused.

Comparison SHALL take the same time whichever byte differs. A wrong, malformed, stale, repeated or ambiguous signature, a source that does not
exist, a path id of any other form than Helio's own ids, a source that has no secret, has no service, belongs to another service or is of another kind, a deleted or replaced secret, and an owner for whom `webhookSource` is off
SHALL all get the endpoint's one `401`. No answer given before the signature is verified SHALL depend on the source: refusals for
content type, size, time or capacity SHALL be the same for a source that exists and one that does not. A failed lookup, and a server
that has no usable encryption key at all, SHALL be `503` for every source alike.
After verification a delivery SHALL be stored under the same rules, limits and answers as a token's. A secret replaced or
deleted before the write SHALL make the answer `401` and leave the rows.

#### Scenario: GitHub's documented example
- **WHEN** GitHub's published secret, body and signature are checked
- **THEN** the signature is accepted, and any changed byte of body, secret or signature is refused

#### Scenario: Stripe during a secret roll
- **WHEN** a header holds two `v1` entries and only the second matches the stored secret
- **THEN** the delivery is stored

#### Scenario: Only a v0 matches
- **WHEN** a `v0` entry holds the right value and no `v1` does
- **THEN** the answer is the `401`

#### Scenario: Malformed path id
- **WHEN** a signed request names the source `%00`, a 1,500-character id or a word
- **THEN** the answer is the `401`, and nothing is logged as an error

#### Scenario: Old Stripe delivery
- **WHEN** a correctly signed Stripe request is sent again 301 seconds after its `t`
- **THEN** the answer is the `401` and no row changes

#### Scenario: Nothing tells a stranger that a source exists
- **WHEN** the same wrongly signed request goes to a real source, a source of the other service, a token source and an unknown id
- **THEN** the responses are byte-identical (the date aside), and so are the `413`, `415`, `408` and `503` cases

### Requirement: Unverified bodies are bounded on their own
Before reading the body of a signed delivery the endpoint SHALL refuse a content type or encoding a token delivery may not have
(`415`), and a declared length over 2 MiB (`413`). The body SHALL be read only within limits that no other read shares: 2 MiB (`413`),
5 seconds (`408`, whose text says 5 seconds), 4 bodies of not yet verified deliveries at a time for one client network, and a fixed total for the instance. The memory a
body holds SHALL be what those limits count, in whatever pieces it is sent, and SHALL grow only as its bytes arrive (at least 64 KiB each).
No capacity SHALL be `503` with `Retry-After`. Once a delivery is verified it SHALL no longer count against its network, and one owner's
verified deliveries that wait for capacity SHALL hold at most a quarter of the total. The hold SHALL be released on every outcome. An unverified request SHALL NOT write
to the database, SHALL NOT count against a source's own limit, and SHALL NOT take capacity from other reads.

#### Scenario: A flood of unverified bodies
- **WHEN** the unverified capacity is full
- **THEN** further signed deliveries get `503`, while a token delivery and a REST source read still succeed

#### Scenario: A body in one-byte chunks
- **WHEN** 2 MiB bodies arrive in one-byte chunks until the unverified capacity is full
- **THEN** the memory they hold stays within the fixed total

#### Scenario: One owner's backlog does not stop another owner
- **WHEN** an owner's capacity is used up, several of their verified deliveries wait, and a delivery for another owner comes from the same address
- **THEN** the second owner's delivery is stored without waiting for the first owner's

#### Scenario: A stalled unverified sender
- **WHEN** a sender declares a 2 MiB body, sends a few bytes and stops
- **THEN** it holds only the least reservation, gets `408` after the deadline, and the capacity is free again

### Requirement: A signing secret is stored encrypted and never shown again
The owner SHALL set the secret with `POST /api/data-sources/:id/signing-secret`, session only (`403` for a personal access token),
`Cache-Control: no-store`, with the flag on. For GitHub, Helio SHALL create it with at least 256 random bits and answer it once. For
Stripe, the body SHALL carry it: printable ASCII starting with `whsec_`, at most 255 characters; it SHALL NOT be in the answer.
Setting one SHALL stop the previous one at once. `DELETE`, session only too, SHALL remove it (`204`, also when there is none). A source that is not
the caller's SHALL be `404`. The secret SHALL be stored only encrypted, in the store that key rotation covers; when it cannot be
encrypted the answer SHALL be `503` and nothing SHALL be stored. No other response, error, audit row or log line SHALL hold the secret
or part of it, a body that fails to parse included. Setting and removing SHALL be audited. Removing the secret, the source, a tagged workspace
or the user SHALL leave no encrypted copy.

#### Scenario: Malformed secret request
- **WHEN** the owner sends the secret with a wrong prefix, or as a JSON number or list
- **THEN** the answer is `400` with a fixed message that does not hold the value

#### Scenario: Deleting the source
- **WHEN** a signed source is deleted, alone or in a tagged teardown
- **THEN** neither its secret's link nor the encrypted value remains

### Requirement: GitHub's setup ping
A verified GitHub delivery whose event is `ping` SHALL answer `200` with `rowCount: 0`, and SHALL change no rows, no columns and
start no run. An unverified one SHALL get the `401`.

#### Scenario: Ping on a source with rows
- **WHEN** a verified ping arrives at a source that holds rows
- **THEN** the rows and columns are unchanged and the status shows that the ping was received

### Requirement: The owner sees the last verified delivery's result
The credential status SHALL say for a signed source whether a secret is stored and since when, and SHALL give the time and result of the
last verified delivery: stored, setup ping, or refused for its content or for capacity, with the fixed reason the sender got. A verified delivery refused by
the per-source limit (`429`) SHALL be shown on its own, with the time of a recent one, and SHALL stay visible after later deliveries are stored. A `503` caused by a
failing database need not be shown. Requests that were not verified SHALL leave no trace there.

#### Scenario: Events lost to the limit
- **WHEN** a burst passes the per-source limit and a later delivery is stored
- **THEN** the status shows the stored delivery as the last result and also when a delivery was last refused by the limit

#### Scenario: A verified delivery that cannot be stored
- **WHEN** a verified delivery is refused because its row path does not match
- **THEN** the status shows it as refused with that reason and time, and the last stored delivery is still shown

### Requirement: The app guides the set-up of a signing service
The create form SHALL ask who sends the data: the user's own system, GitHub or Stripe. The page of a signed source SHALL show the
delivery URL with a copy action, the steps in the service's own words (for GitHub: content type `application/json`), the control to create or paste the secret and to
replace or remove it after a confirmation that says what stops working, and the last result. It SHALL say that each delivery replaces the rows, so only the newest event is kept, how to choose events, and that a
`401` in the service's log means the secret does not match, and, after a limit refusal in the last 7 days, what
happens to the refused events: GitHub does not send them again by itself, so how to redeliver them; Stripe tries again by itself. A secret SHALL live only in the open section, never in shared app
state, and a pasted one SHALL be cleared once saved. While the flag is off the page SHALL say so and offer only removal.

#### Scenario: Stripe set-up
- **WHEN** the owner creates a Stripe source, copies its URL, pastes the signing secret and saves
- **THEN** the field is empty, the page says a secret is stored, and a delivery signed with it is stored and shown as the last result

#### Scenario: GitHub set-up
- **WHEN** the owner creates a GitHub source and creates its secret
- **THEN** the secret is shown once with a copy action, and after leaving and returning only its state is shown
