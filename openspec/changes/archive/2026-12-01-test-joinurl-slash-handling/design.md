## Context

`RestRequestComposer.joinUrl` (`backend/src/main/scala/com/helio/domain/connectors/RestRequestComposer.scala:17`) is a
pure function with four branches: empty endpoint returns `baseUrl`; both sides have the `/` (strip one); neither side
has it (insert one); exactly one side has it (concatenate). The object is `private[connectors]`; the driver re-exports it
publicly as `RestApiConnectorDriver.joinUrl` (line 102), used by `RestSourceConnectorMigration`. No spec in
`backend/src/test` references `joinUrl` (grep, zero hits).

## Goals / Non-Goals

**Goals:** pin every branch with an exact expected string, so each single-branch mutation turns at least one test red.

**Non-Goals:** behaviour changes; property-based tests; editing existing specs.

## Decisions

1. **New spec file in `com.helio.domain.connectors`** (same package, so the `private[connectors]` object is reachable).
   Style mirrors `RemoteErrorTextSpec` (`AnyWordSpec with Matchers`, pure, no actor system or DB). Alternative: add
   cases to `RestApiConnectorDriverSpec` - rejected, the driver asked for a new file to avoid HEL-1901 conflicts.
2. **Exact-string assertions** (`shouldBe "https://api.example.com/v1/items"`), not "contains no `//`" checks, so a
   mutation that changes the result in any way is caught. Base URLs include a scheme and a path segment
   (`https://api.example.com/v1`) so the scheme's own `//` cannot mask or fake a result.
3. **Matrix:** base `.../v1` and `.../v1/` x endpoint `items` and `/items`; endpoint `""` with both bases (returns the
   base unchanged); one case through `RestApiConnectorDriver.joinUrl` to pin the delegate.
4. **Mutations, recorded not committed** (each applied to `RestRequestComposer.scala`, spec run, source restored, `git
   diff --exit-code` on main code confirmed clean):
   - M1 (the AC): drop `.stripPrefix("/")` - expect the both-slash case red.
   - M2: drop the `"/" +` insertion - expect the neither-slash case red.
   - M3: drop the empty-endpoint branch - expect the empty-endpoint cases red (base without `/` yields `base/`).
   Each red run is saved as `.txt` evidence and committed; the green run likewise.
5. **Red-first ordering:** the spec file is written, M1's red run committed as `.txt` evidence before (or in the same
   commit as) the spec; there is no implementation code. If the hook refuses, keep the `.txt` and say so in the PR.

## Risks / Trade-offs

- [The spec could pass while not exercising the real function] -> mutations M1-M3 must each turn it red.
- [A case reveals a wrong URL] -> stop and escalate; do not change `joinUrl`.

## Planner Notes

- Self-approved: spec file name `RestRequestComposerJoinUrlSpec`; mutations M2/M3 beyond the AC's M1 (cheap, closes
  the same gap for the other branches).
