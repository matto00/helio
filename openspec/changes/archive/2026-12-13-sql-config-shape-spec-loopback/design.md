## Context

`SqlConnectorConfigShapeSpec.scala` (88 lines) defines `publicResolver` (always `93.184.216.34`) and passes it to:

- `connect` with dialect `oracle`, host `localhost`, permissive `isBlocked` (`:57-69`);
- `execute` and `testConnection` with dialect `oracle` and the DEFAULT `isBlocked` (the real denylist) (`:71-77`);
- `checkConfigEgress` for seven URL-syntax hosts with the default `isBlocked` (`:79-83`).

`SqlConnectorDriver.connect` (`SqlConnectorDriver.scala:171-172`) runs `validateConfigShape` before
`resolveConfigEgress`, so the dialect cases never reach the resolver. `checkConfigEgress` calls
`ContentSourceSupport.checkEgressHost` (`ContentSourceEgressOps.scala:124-145`), which refuses on the host charset
pattern (`ContentSourceSupport.scala:120`, `^[A-Za-z0-9.\-:\[\]]+$`) or the URI round-trip before
`checkResolvedHost` ever calls the resolver. `validateConfigShape` and `buildJdbcUrl` never resolve.

Two traps, both of which make a naive swap pass for the wrong reason:

1. A loopback or private resolver under the real denylist turns a regression into an egress-guard
   `Disallowed` refusal: `checkConfigEgress(...).isLeft` stays true. Same for a resolver that answers `Failure`
   (`Unresolvable` is also `Left`).
2. The `connect`/`oracle` case may not be red on its own mutation even today: with the shape check removed from
   `connect`, `buildJdbcUrl` throws the same `SqlConfigRefusedException` message for `oracle`, and the pinned connect
   never happens. Java's `$` also matches before a trailing `\n`, so `h\n` passes the charset pattern and is refused
   (if at all) by the URI round-trip, not the charset.

## Goals / Non-Goals

**Goals:**

- No resolver in the spec can return a routable non-loopback address; the default `cfg` host is a `.invalid` host.
- Every refusal case proves which branch refused it: the resolver was never asked, and (where a message exists) the
  message names that branch.
- Each assertion fails on its own mutation, with the red recorded before and after the change.

**Non-Goals:**

- No production code change.
- `SqlConnectorEgressGuardSpec` and other specs.

## Decisions

**D1. A recording "must not be asked" resolver replaces `publicResolver`.** A per-test instance that appends the host
to a thread-safe buffer (`ConcurrentLinkedQueue`; `execute`/`testConnection` call it on the `ExecutionContext` thread)
and answers `Success(Array(InetAddress.getLoopbackAddress))`. Loopback is chosen deliberately: if it is ever asked
under the `connect` case's permissive `isBlocked`, a regression dials the case's own loopback `AcceptRecordingListener`,
which is what gives the listener assertion its meaning, and never the internet. Every refusal case asserts the buffer
is empty after the call (on the test thread, after `Await.result`). Alternative rejected: a resolver that throws.
`runGuarded`'s `Try` (`SqlConnectorDriver.scala:245`) and `SqlConnectionProbe.test`'s `Try` absorb a thrown exception
into a `Left`, so on `execute`/`testConnection` a throw would still satisfy `Left`; recording-plus-assert on the test
thread cannot be absorbed. (`checkResolvedHost` itself does not wrap the call.)

**D2. Pin the refusal branch by message.** `checkConfigEgress` URL-syntax cases assert the `Left` message starts
with `Egress refused: Invalid host:` (the `Invalid` branch), not `Disallowed` or `Unresolvable`, and pin the
sub-branch per host: the five charset hosts (`a?b`, `a/b`, `a#b`, `u@h`, `a b`) include `contains a disallowed
character`; `h:5432` and `h\n` (which pass the charset pattern) do not, and are refused by the URI constructor or
round-trip. Dialect cases keep their existing message assertions.

**D3. The `connect`/`oracle` case must prove the shape check runs before resolution, and each of its assertions must
be observable.** The case captures its outcome instead of intercepting inline:
`val outcome = Try(SqlConnectorDriver.connect(...))`, then asserts, in this order: (i) the listener barrier
`accepted shouldBe List(sentinelPort)`; (ii) the resolver-calls buffer is empty; (iii) `outcome` is a `Failure` of
`SqlConfigRefusedException` whose message includes `postgresql, mysql`. An inline `intercept` would end the test
before (i) and (ii) whenever a regression dials, because a dial fails with a communications or TLS exception, never a
`SqlConfigRefusedException` (`SqlConnectorDriver.scala:176-181`). With this shape: (h) is red at (i); (c) alone is red
at (ii) only (the resolver is asked, then `buildJdbcUrl` throws the same refusal); a mutation that throws another
exception without dialing is red at (iii) only. If the executor's red run shows otherwise, report it, do not paper
over.

**D4. Default `cfg` host becomes `db.example.invalid`.** `validateConfigShape`/`buildJdbcUrl` cases never resolve;
`.invalid` (RFC 6761) guarantees a regression that did resolve could not reach a public address.

**D5. Mutation ledger.** The executor writes `mutations.md` in the change dir: per test (or test group), the
mutation applied to `SqlConnectorDriver.scala`/`ContentSourceEgressOps.scala`/`ContentSourceSupport.scala`, the
result on the ORIGINAL spec and on the NEW spec (red/green, with the failing assertion), and which branch refused
each case before and after. Minimum mutations: (a) dialect check removed from `validateConfigShape`; (b) database
pattern loosened to `(?s).*` (plain `.*` leaves `app\n`/`app\r\n` refused: `.` does not match line terminators); (c) `validateConfigShape` call removed from `connect`; (d) `buildJdbcUrl`'s
`case other` returns a URL instead of throwing; (e) charset pattern widened to accept every character; (f) URI
round-trip check bypassed (go straight to `checkResolvedHost`); (g) (e)+(f) together; (h) (c) plus a (d) whose
`case other` returns a real MySQL URL (`jdbc:mysql://host:port/db`), the only combination that reaches a dial, so it
is the listener assertion's own mutation; (i) drop a dialect from `supportedDialects` (i1 `mysql`, i2 `postgresql`:
one per `accept dialect` case); (j) tighten `databasePattern` so each `accept database` case is refused by its own
variant (for example j1 excluding `$`/`.`/`-`/`_`, j2 requiring upper case, j3 requiring a digit). These are a
minimum: the ledger must show, per accept and refuse case, at least one mutation that turns that case red; the
executor adds variants where a listed one leaves a case green.

**D5a. Never dial out from the original spec.** (h), and any combination that gets past both `validateConfigShape`
and `buildJdbcUrl`, is run on the NEW spec only: under the original `publicResolver` and permissive `isBlocked` it
would dial `93.184.216.34`. Its original column records "not run: would dial 93.184.216.34". Under the new spec (h)
dials the loopback listener and, with D3's capture-then-assert shape, the case is red first at the listener barrier
(i); the ledger records that failing assertion and which exception the dial threw (communications or TLS). Every
mutation is reverted; the final diff touches the spec and the change dir only.

## Risks / Trade-offs

- A case that was never red on its own mutation (D3, possibly `h\n`) becomes red only after this change. That is the
  point, but it widens "every existing assertion still fails" into "now fails"; the ledger states it.
- The spec grows; it stays far under the ~400-line limit.

## Planner Notes

- Self-approved: test-only, one file, no new dependency, no contract change (`skip_specs: true`).
- Driver claims checked: the denylist trap is real (trap 1). The "prefer `.invalid` or a must-not-be-asked resolver"
  suggestion is adopted as D1 + D4.
