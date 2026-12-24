## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD `8af1ba481f53f9c06a6d61582da1fad1f0156399` (planning artifacts uncommitted). `prior-reports.sh`: `READY count=0`.

### What I verified (with evidence)

- **One list only.** `git grep` for `isLoopbackAddress|isSiteLocal|isLinkLocal|isAnyLocal|isMulticast` over `backend`: all main-code hits are
  in `ContentSourceSupport.scala` 95-100. Every other main-code site calls `isBlockedAddress` as a default predicate, including
  `EgressConnectGuard.isBlocked`. No caller needs a change.
- **Ranges and JDK claims.** JDK probe (`.concertino/scratch/HEL-1873/skeptic/P.java`) of all 11 rows: every row has the edges the design
  describes, rows are disjoint, allowed neighbours are allowed. `::ffff:x` literals become `Inet4Address`; compatible, translated, NAT64 and
  6to4 forms stay `Inet6Address` and are not refused today. The D2 choices and D3 exclusions are sound.
- **Byte limits (D4).** True. `RestRequestIssuer.readReply` is the only 2xx body read (`toStrict(timeout, limit)`); `issuePage`,
  `issueAndParse` and `issueOutcome` all reach it, retries included. The limit is `limitOf`/`bodyLimit`, the ephemeral
  `maxResponseBytes.getOrElse(defaultLimit)`, or `defaultLimit` (explicitly read from config). The test path uses `countWithinLimit`;
  non-2xx uses `RemoteErrorText.MaxBodyBytes`; `GuardedObjectFetch` passes `maxBytes`. The three cited specs exist, and
  "2xx size ceiling" asserts the exact and the one-over sizes. No code is needed for AC 2.
- **Existing tests.** No backend test uses a newly blocked address as an allowed host. Allowed stand-ins are `93.184.216.34`, `192.0.2.1`,
  `203.0.113.7` and admitted loopback. The `100.64.*`/`240.*` literals in `ClientIpResolverSpec` belong to a different component.
- **Spec delta.** Keeps all existing text and scenarios of the modified requirement; the additions match D2.
- **Can each row go red?** Without the table: yes, all 11 (for `0.0.0.0/8` and `::/96` only through the last address, since the first is
  already refused as any-local). One bit longer: yes, all 11. One bit shorter: **no** for one row, and one row is masked (change request 2).

### Stated selection criterion

"Rejected: eleven of those are harder to check than eleven rows." and "Rejected here: a change of policy shape the ticket does not ask for."

### Verdict: REFUTE

The production change is right as designed. Both requests are about the test and evidence plan, and are small.

### Change Requests

1. **The red run and mutation runs would open real outbound connections; D5 says there are none.** D5 states "no real DNS, no outbound
   connection". That holds only once the guard refuses. Tasks 2.4 and 2.5 run the 2.2 and 2.3 rows while the guard lets the address through:
   `SqlConnectorDriver.connect` and the real REST driver (`inferRest`, `testRest`) then connect to `100.64.0.1`, `240.0.0.1`,
   `64:ff9b::a9fe:a9fe` and so on. On this machine `ip route get` sends each of those to the LAN gateway over wlan0. This breaks the lane rule
   "No test may make a real DNS lookup or a real outbound connection", and black-holed connects would also make the red slow and dependent on
   the network (the SQL driver sets no MySQL connect timeout). State in D5 and tasks 2.4/2.5 how these runs stay off the network. Either:
   - run the red and mutation runs of the end-to-end specs in a network namespace that has loopback only. Probed here and works without root:
     `unshare --user --map-current-user --keep-caps --net sh -c 'ip link set lo up; ...'`; Java loopback connects, and each new-range address
     fails at once with "Network is unreachable" (that still turns the row red, since the message is not "disallowed address"). Resolve
     dependencies and compile first, outside it. Or
   - limit the red and mutation runs to the pure `ContentSourceSupportBlockedRangesSpec` plus an end-to-end probe that cannot connect when the
     guard passes, and say what shows the end-to-end rows can fail.
2. **The "one bit shorter" batch cannot prove every row, and the plan does not say so.** D5 says the batches "make every prefix one bit longer
   and one bit shorter" as proof for each row.
   - `240.0.0.0/4` shortened to `/3` adds only `224.0.0.0/4`, which `isMulticastAddress` already refuses. It is an equivalent mutant: no test can
     go red. Name it as an expected survivor with that reason, so the executor neither reports a false kill nor bends a test to get one.
   - `64:ff9b:1::/48` shortened to `/47` also covers all of `64:ff9b:0::/48`, which includes `64:ff9b::1:0:0`, the first allowed address above
     `64:ff9b::/96`. In a joint batch that row's test goes red even if its own shortening did nothing. Shorten those two rows in separate runs.

   State the expected red set for each batch (longer: 11 of 11; shorter: 10 of 11, across the split) so the raw output can be checked by count.

### Non-blocking notes

- D3 could name `2001:2::/48` (IPv6 benchmarking, the counterpart of `198.18.0.0/15`), since the goal is to settle each neighbouring range. Either
  choice is fine.
- `openspec/specs/csv-url-ingestion/spec.md` 54-55 lists the refused classes again. It stays true but is now incomplete; no delta is required.
- In `ContentSourceSupportBlockedRangesSpec`, use one named test per row and edge, or `withClue`, so a red names the edge that failed.
- `RestConnectorEgressGuardSpec` is at 331 lines; keep the added rows inside the 400-line rule. Its `blockedClasses` table already feeds
  `inferRest`/`testRest` through a real driver with `fetchOverride = None`, so adding rows there meets the "real driver read" requirement.
