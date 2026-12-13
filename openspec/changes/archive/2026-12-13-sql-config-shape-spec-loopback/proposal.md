## Why

`SqlConnectorConfigShapeSpec` hands `publicResolver` (always `93.184.216.34`) to `connect`, `execute`,
`testConnection` and `checkConfigEgress`. Every case refuses the config before any connect today, but a regression in
the shape or host-syntax check would let a test resolve and pin a public internet address. HEL-2088's final gate left
this as a candidate tidy.

## What Changes

- Replace `publicResolver` with a resolver that never returns a routable address and records every call; each
  refusal case asserts the resolver was never asked, so the refusal is proven to come from the branch the case names
  (shape check, URL-syntax host check), never from the egress guard or a failed lookup.
- Pin each refusal case to its branch's message where it does not already, so a refusal moving to another branch
  turns the case red.
- Change the spec's default `cfg` host from `db.example.com` to a `.invalid` host.
- Record, for every assertion, the mutation that should turn it red, with red runs before and after the change.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. Test-only change (`skip_specs: true`).

## Non-goals

- No production code change in `SqlConnectorDriver` or `ContentSourceSupport`.
- `SqlConnectorEgressGuardSpec`'s public literals feed `checkEgressHost`, which never connects: out of scope.

## Impact

- `backend/src/test/scala/com/helio/domain/connectors/SqlConnectorConfigShapeSpec.scala` only.
