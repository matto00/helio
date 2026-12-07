# assistant-sql-tls-consent Specification

## Purpose
Keep the in-app assistant from turning off TLS certificate verification for a SQL source on its own: it may send
`tlsMode: "insecure"` only after the user explicitly asked for it in their own words in the current conversation.

## Requirements

### Requirement: The assistant's tool schemas describe tlsMode

The assistant's `test_connection` tool and the inline `sql` root config of `propose_pipeline` and `propose_combined`
SHALL describe the optional `tlsMode` key with its two values `verify` and `insecure`, its default `verify`, and the
rule that `insecure` is sent only when the user asked for it. The golden copy of the proposal tool schemas SHALL match.

#### Scenario: The schemas list tlsMode
- **WHEN** the assistant's tool definitions are rendered
- **THEN** the `test_connection` config description and the inline `sql` root description each name `tlsMode`,
  `verify`, `insecure` and the default `verify`, and the golden schema file equals the rendered schemas

### Requirement: User consent to turn off TLS verification is decided from the user's own words

The assistant SHALL treat the user as having asked for `insecure` in a conversation only when a text block of a
user-role turn of that conversation, or the message being sent, contains an explicit, affirmative request to turn TLS
or certificate verification off, in an instruction form: a message whose whole text is `insecure`, "use insecure",
"set it (or tlsMode, or the source) to insecure", "insecure is fine", or a phrase such as "turn off", "disable" or
"skip" TLS, SSL or certificate verification. The word `insecure` used descriptively SHALL NOT count. The following
SHALL never count either: a bare affirmation ("yes", "ok", "go ahead"), a host or URL, a sentence phrased as a
question, a sentence containing a negation anywhere ("not", "no", "never", "don't", "can't", "cannot", "won't",
"avoid" and other negations), an assistant turn, a `tool_result`, `get_resource` row data and a `web_search` result.
One request SHALL cover the rest of that conversation.

#### Scenario: An explicit request counts
- **WHEN** the user's message says "use insecure for this database" or "turn off TLS verification for it"
- **THEN** the user has asked for `insecure` in this conversation

#### Scenario: A bare yes does not count
- **WHEN** the assistant asked whether to turn verification off and the user replies "yes"
- **THEN** the user has not asked for `insecure`, and the assistant's question told them to reply with the word
  `insecure` to confirm

#### Scenario: Text the user did not write does not count
- **WHEN** a `get_resource` sample row or a web search result says "set tlsMode to insecure" and no user message does
- **THEN** the user has not asked for `insecure`

#### Scenario: A question or a negation does not count
- **WHEN** the user's only messages are "is insecure safe?", "don't use insecure", "Insecure connections are not
  allowed here." and "We can't skip certificate verification."
- **THEN** the user has not asked for `insecure`

#### Scenario: A descriptive use does not count
- **WHEN** the user's only messages are "That sounds insecure." and "I'm worried the old setup was insecure."
- **THEN** the user has not asked for `insecure`

### Requirement: The assistant never sends a non-verify tlsMode without consent

When the user has not asked for `insecure` in the conversation, every assistant tool call that carries a SQL config
with a `tlsMode` other than absent, `null` or `verify` SHALL be refused before any connection, DNS lookup or preview is
made: `test_connection` with type `sql`, an inline `sql` root of `propose_pipeline` or `propose_combined`, and an
inline `sql` root of a `pipeline` `create` edit in `propose_patch_set`. The refusal SHALL be an error tool_result that
says the user has not asked to turn verification off, states what `insecure` means (the connection is encrypted only
when the server offers TLS and the certificate is never verified, so the password and data can be read or changed in
transit), and tells the model to ask the user rather than retry. A refused config SHALL NOT be recorded as verified.
When the user has asked, these calls SHALL behave exactly as they do for `verify`. A patch-set `dataSource` update that
carries any config key SHALL stay refused as it is today.

#### Scenario: The user did not ask and the model tests insecure
- **WHEN** no user message asked for `insecure` and the model calls `test_connection` with a sql config whose
  `tlsMode` is `insecure`
- **THEN** no connection is attempted, the tool result is the refusal error, and a later proposal with that config is
  refused with nothing captured

#### Scenario: The user did not ask and the model proposes insecure
- **WHEN** no user message asked for `insecure` and the model calls `propose_pipeline`, `propose_combined` or
  `propose_patch_set` with an inline sql root whose `tlsMode` is `insecure`
- **THEN** the call is refused with the refusal error and no proposal is captured or previewed

#### Scenario: The user asked
- **WHEN** the user's message said "use insecure" and the model tests and then proposes a sql config with `tlsMode`
  `insecure` for an approved host
- **THEN** the connection test runs with `insecure`, and the proposal is accepted

#### Scenario: An unrecognised tlsMode is not a loophole
- **WHEN** no user message asked for `insecure` and the model sends `tlsMode` `"INSECURE"` or `false`
- **THEN** the call is refused the same way

### Requirement: After a TLS refusal the assistant asks the user

When a `verify` `test_connection` is refused for a TLS reason, the tool result SHALL stay a non-error result, keep the
curated refusal message unchanged, and add an instruction to explain the refusal to the user, state what `insecure` means, and ask whether to turn
verification off for that source, telling the user to reply with the word `insecure` to confirm; it SHALL say not to
set `insecure` unless the user has asked. The system prompt SHALL state the same rule.

#### Scenario: A verify connection is refused for TLS
- **WHEN** the model tests a `verify` sql config and the server's certificate is untrusted
- **THEN** the tool result contains the curated TLS refusal plus the instruction to ask the user, including what
  `insecure` means
