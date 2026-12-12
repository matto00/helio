## Why

The refinement gate (HEL-2007) refuses an inline `sql` pipeline root whose host the user never saved or typed, or whose
`tlsMode` turns verification off without consent. Its refusal text is sent to the model and then shown to the user in
the `422`, and the spec says it names no credential or database. No test checks that: the SQL cases assert only that
the gate refuses, against non-distinctive fixture values (`database: "app"`, `user: "ro"`, empty password), so a change
that put the database name or user into the message would pass every gate.

## What Changes

- The SQL refusal tests assert that the refusal message contains none of the root's database name, user or password,
  using distinctive fixture values, for both refusal kinds (host not admitted, TLS consent missing) and at every layer
  the message reaches: the gate unit, the refinement service `422` after the repair round, and the wired
  `POST /api/refinements` response body.
- The TLS refusal additionally asserts the host is absent (it names no host today); the host refusal keeps asserting
  the `host:port` it intentionally names.
- A recorded mutation that adds the database name, and one that adds the user, to each message turns the tests red.
- No production code change unless a test finds a leak (then the leak is fixed here).
- The `conversational-refinement` requirement on refusal text names the SQL user explicitly alongside the database
  name, with a scenario for a refused SQL root.

## Capabilities

### New Capabilities

### Modified Capabilities
- `conversational-refinement`: the refusal-text requirement lists the SQL user and password explicitly and gains a
  scenario for a refused inline SQL root.

## Impact

- Tests: `backend/src/test/scala/com/helio/services/patchsets/RefinementPatchSetGateSpec.scala`,
  `RefinementHostGateSpec.scala`, `RefinementWiredHostGateSpec.scala` (possibly a small shared fixture helper).
- Production: none expected (`RefinementPatchSetGate.scala` only if a leak is found).

## Non-goals

- The in-app assistant's own SQL refusals (`AssistantConnectionGate`, `AssistantPatchSetGate`, `AssistantTlsConsent`):
  different messages, not this ticket.
- Preview/run error text after an admitted host (`SqlTls`, HEL-1964 curated messages).
- The patch-set apply route: it does not run this gate.
