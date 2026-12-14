## Why

HEL-2101 left three test-only loose ends around the SQL connector's egress/TLS tests: two hand-rolled MySQL wire fakes that
duplicate the greeting and packet framing, an embedded Postgres started for a whole spec when only one case uses it, and two
assertions on `127.0.0.2` that cannot fail (the fake binds only that address, so a socket it accepted always has it as its
local address). Duplicate fakes drift, a suite-wide Postgres start costs every MySQL case, and an always-true assertion reads
as proof it is not.

## What Changes

- `FakeMysqlServer` (`backend/src/test/scala/com/helio/testsupport/`) gains a TLS mode that reproduces everything
  `FakeMysqlTlsServer` does today (optional `CLIENT_SSL` offer, TLS upgrade on an SSLRequest, a deliberately broken TLS reply,
  and the four observation flags), and `FakeMysqlTlsServer.scala` is deleted. `SqlTlsMysqlSpec` uses the one fake.
- `SqlHostSeamCancelSpec` starts embedded Postgres inside its one Postgres case (try/finally), not in `beforeAll`.
- The two always-true `127.0.0.2` local-address assertions in `SqlHostSeamMysqlCancelSpec` are labelled as guards in a comment
  (or replaced by a failable check, per design.md); every other assertion touched is shown red under a mutation.
- No production code change.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None (test-only tidy; `skip_specs: true`).

## Impact

Test code only: `FakeMysqlServer.scala`, `FakeMysqlTlsServer.scala` (deleted), `SqlTlsMysqlSpec.scala`,
`SqlHostSeamCancelSpec.scala`, `SqlHostSeamMysqlCancelSpec.scala`. Runtime of the affected specs must not grow (before/after
reported).
