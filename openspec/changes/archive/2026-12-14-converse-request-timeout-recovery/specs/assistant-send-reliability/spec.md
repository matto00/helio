## MODIFIED Requirements

### Requirement: A send error is reconciled against the server before being displayed as failure

On a converse rejection, the client SHALL re-fetch the conversation (`GET /:id`) and compare the
response's `lastIdempotencyKey` with the key it sent. A match SHALL be treated as a successful
send end-to-end: the transcript (which, by the append's atomicity, already includes Claude's
reply) replaces the active conversation, the composer's input clears, and no error is shown.

When the rejection is a cut-off rather than an answer about the send (the server's `503`
`CONVERSE_TIMEOUT`, a gateway timeout `504`, or no HTTP response at all), and the first
reconciliation fetch does not match, the client SHALL keep showing that the assistant is working
and SHALL keep re-fetching the conversation at a bounded interval, without sending the converse
request again, until the key matches or a bounded recovery window ends. A match during that window
SHALL be handled exactly like the match above. For every send path (the composer and the palette's
auto-send hand-off) the conversation's composer SHALL show a working state and refuse a second send
for the whole wait and recovery window. Polling SHALL stop without applying anything when the session
changes, and SHALL stop when a poll is answered 401, 403 or 404. A recovered reply SHALL only replace
the open conversation's transcript if that conversation is still the one open.

No match — when the recovery window ends, when the rejection is not a cut-off, or when every
reconciliation fetch fails — SHALL show a clear, specific error message (never the bare text
"Network Error") and SHALL preserve the typed input for a (still idempotency-protected) retry.

#### Scenario: A landed send that surfaced an error is displayed as success

- **WHEN** the converse call rejects but the send's turns were durably appended server-side, and
  the reconciliation fetch returns `lastIdempotencyKey` equal to the sent key
- **THEN** the transcript shows the user's message and Claude's reply, the composer's input is
  cleared, and no error banner is displayed

#### Scenario: A cut-off send whose turn is still running is recovered without a refresh

- **WHEN** the converse call is cut off while the turn is still running, and a later
  reconciliation fetch within the recovery window returns `lastIdempotencyKey` equal to the sent key
- **THEN** the working indicator stays visible until that fetch, then the transcript shows the
  user's message and the reply exactly once, the input clears, no error is shown, and only one
  converse request was sent

#### Scenario: A palette hand-off send shows the working state while it waits

- **WHEN** the palette hands a message to the chat page and its converse call is still waiting or recovering
- **THEN** the new conversation's composer shows the working state and its Send stays disabled until the reply
  arrives or a clear error is shown

#### Scenario: A reply recovered after switching conversations does not replace the open one

- **WHEN** a cut-off send to conversation A is recovered after the user opened conversation B
- **THEN** conversation B's transcript stays shown, and conversation A shows the reply once when reopened

#### Scenario: A genuinely failed send keeps the failure UX

- **WHEN** the converse call rejects and no reconciliation fetch within the window (or, for a
  non-cut-off rejection, the single fetch) returns `lastIdempotencyKey` equal to the sent key
- **THEN** an error message that explains what happened is shown (never the bare text
  "Network Error") and the typed input remains preserved for retry
