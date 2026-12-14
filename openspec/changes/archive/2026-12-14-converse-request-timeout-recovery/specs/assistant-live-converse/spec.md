## ADDED Requirements

### Requirement: The converse route outlives the server's default request timeout but ends before the platform's

`POST /api/assistant-conversations/:id/converse` SHALL have its own request timeout that is longer than the server's
default request timeout (20 s) and strictly shorter than the hosting platform's 300 s request limit, so that a
multi-step turn of up to a few minutes returns its normal `200` response. No other route's timeout SHALL change. The
server's connection idle timeout SHALL NOT end a converse request before the converse request timeout does.

#### Scenario: A turn longer than the old default limit completes normally

- **WHEN** a converse turn takes longer than the server's default request timeout but less than the converse route's
  own timeout
- **THEN** the client receives `200` with the refreshed conversation, including the new user turn and the reply

#### Scenario: Other routes keep the default timeout

- **WHEN** any route other than converse runs longer than the server's default request timeout
- **THEN** it is answered by the default timeout exactly as before this change

### Requirement: A converse timeout response is readable by the browser

When the converse route's own request timeout fires, the server SHALL answer `503` with a JSON body
`{ "code": "CONVERSE_TIMEOUT", "message": <non-empty human-readable text> }` (published as a JSON Schema) and SHALL
carry the same CORS response headers (allow-origin, allow-credentials, expose-headers and `Vary`) that an ordinary
converse response to the same allowed origin carries, and none for an absent or disallowed origin, so a cross-origin browser client can read the
status and body. The turn already started SHALL keep running and SHALL be persisted (with its idempotency key) when
it completes, exactly as if the response had not timed out. The timeout SHALL NOT charge the beta daily limit a
second time, and SHALL NOT append any turn by itself.

#### Scenario: A turn that outlives the converse timeout

- **WHEN** a converse turn is still running when the converse route's timeout fires, for a request from an allowed
  origin
- **THEN** the response is `503` with `code` `CONVERSE_TIMEOUT` and the `Access-Control-Allow-Origin` (and
  credentials) headers for that origin
- **AND** when the turn later completes, the conversation holds the new user turn and reply exactly once, and its
  `lastIdempotencyKey` equals the request's key
