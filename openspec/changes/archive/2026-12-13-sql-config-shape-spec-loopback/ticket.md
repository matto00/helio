# HEL-2102: SqlConnectorConfigShapeSpec: stop resolving to a public address in tests

## Description

Found while delivering HEL-2088.

`SqlConnectorConfigShapeSpec` gives a resolver that returns a public internet address to code paths that today refuse
the config before connecting. If a regression ever let one of those configs through, the test would try to connect out
to that address.

## Acceptance Criteria

- The spec uses a loopback address or `.invalid` hosts, so no regression in it can make a test connect to a public
  address.
- Every existing assertion in the spec still passes, and each still fails on its own mutation.

## Driver notes (claims to verify)

- The egress guard refuses loopback/private addresses, so swapping the public address for loopback could make a case
  fail at the guard instead of at the config check it was written to prove. For each case, show which branch refuses
  it before and after, so no assertion silently moves to a different refusal.
- Prefer `.invalid` hosts mapped through the injected resolver, or a resolver that fails the test outright if it is
  ever asked, whichever keeps the original branch under test.
