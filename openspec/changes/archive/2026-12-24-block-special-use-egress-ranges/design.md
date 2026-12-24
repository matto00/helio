## Context

`ContentSourceSupport.isBlockedAddress` is the one definition of the refused address classes. Every caller uses it
directly or as the default of an injected `isBlocked` predicate, `SqlEgressSocketFactories` included; no driver keeps its
own list. It combines `InetAddress` predicates with `isUniqueLocalIPv6`.

A JDK 21 probe of what `InetAddress.getByName` returns, and whether it is refused today:

| Form | Class returned | Refused today |
| --- | --- | --- |
| `100.64.0.0`, `100.127.255.255`, `0.0.0.1`, `0.255.255.255` | Inet4Address | no |
| `0.0.0.0`, `::`, `::1` | Inet4 / Inet6 | yes |
| `64:ff9b::a9fe:a9fe`, `64:ff9b:1::1`, `2002:a9fe:a9fe::1`, `2001::1` | Inet6Address | no |
| `::ffff:169.254.169.254` (IPv4-mapped) | Inet4Address `169.254.169.254` | yes |
| `::ffff:100.64.0.1`, `::ffff:0.0.0.1` (IPv4-mapped) | Inet4Address | no |
| `::169.254.169.254` (compatible), `::ffff:0:a9fe:a9fe` (translated) | Inet6Address | no |
| `192.0.0.1`, `198.18.0.1`, `240.0.0.1`, `255.255.255.255` | Inet4Address | no |

`InetAddress.getByAddress` with 16 mapped bytes also returns an `Inet4Address`.

## Goals / Non-Goals

**Goals:** refuse the ticket's four ranges whole; settle each neighbouring range; prove both edges of every range.

**Non-Goals:** a new policy shape, caller changes, or a claim that any range is reachable from production.

## Decisions

**D1. A prefix table in `ContentSourceSupport`.** A private list of (network, prefix length) rows and one bit-exact
matcher over `getAddress`, OR-ed into `isBlockedAddress`. An address matches only a network of the same byte length. The
networks are literals, so building the table never does a lookup. The existing predicates and `isUniqueLocalIPv6` stay as
they are. Alternative: one hand-written byte test per range, as `isUniqueLocalIPv6` does. Rejected: eleven of those are
harder to check than eleven rows. Alternative for IPv6: allow only `2000::/3`. Rejected here: a change of policy shape
the ticket does not ask for.

**D2. The rows.** Whole prefixes are refused, not only addresses that embed a private IPv4 address.

- From the ticket: `0.0.0.0/8`, `100.64.0.0/10`, `64:ff9b::/96`, `2002::/16`.
- IPv4 neighbours, none usable by a public host: `192.0.0.0/24` (IETF protocol assignments; its two globally reachable
  addresses are anycast for port control and TURN, not data hosts), `198.18.0.0/15` (benchmarking), `240.0.0.0/4`
  (reserved, with `255.255.255.255`).
- The other IPv6 forms that embed an IPv4 address: `::/96` (compatible), `::ffff:0:0:0/96` (translated),
  `64:ff9b:1::/48` (local-use NAT64), `2001::/32` (Teredo).

**D3. Left out, with reasons.**

- IPv4-mapped `::ffff:0:0/96`: the JDK turns it into an `Inet4Address` before the guard sees it, so the IPv4 rows judge
  it. A test pins that for a mapped address in a new range.
- The documentation ranges: existing tests use them as public stand-ins, and they are not routed.
- `100::/64` (discard-only), `2001:2::/48` (IPv6 benchmarking), `5f00::/16` (segment routing) and `192.88.99.0/24` (retired 6to4 relay anycast): they embed no
  address and reach nothing internal.

**D4. The ticket's second item is already on main.** No code is added. Evidence to re-check and cite in the PR:

- 2xx body of every page, preview, infer and run read: `RestRequestIssuer.readReply` calls `toStrict(timeout, limit)`. The
  limit is `SourceReadLimits.bodyLimit` through `RestApiConnectorDriver.limitOf` (8 MiB default, 16 MiB ceiling), or for a
  bare URL the range-checked `maxResponseBytes` or the same default (`RestEphemeralReads`).
- Connection test: `RestResponseReads.countWithinLimit` with the same limit. Non-2xx bodies stop at
  `RemoteErrorText.MaxBodyBytes`.
- Google Sheets and BigQuery read through the same issuer; Cloud Storage and S3 through
  `GuardedObjectFetch.toStrict(timeout, maxBytes)`.
- Done by HEL-1877 (explicit limit), HEL-1012 (per-source limit) and HEL-1964 (curated refusal). Pinned by
  `RestApiConnectorDriverErrorCapSpec` ("2xx size ceiling"), `RowCapReadPathsSpec` and `SourceReadLimitSourceStatusSpec`.

**D5. Tests.** A new `ContentSourceSupportBlockedRangesSpec` holds one named test per row: last allowed address below,
first refused, last refused, first allowed above. Where no allowed neighbour exists it says so (`0.0.0.0/8` and `::/96`
have nothing below; `240.0.0.0/4` has multicast below and nothing above). For end-to-end refusals, rows for the new ranges
are added to the existing `blockedClasses` tables of `SqlHostSeamBlockedClassesSpec` (both dialects) and
`RestConnectorEgressGuardSpec`; the REST side must include a refusal through a real `RestApiConnectorDriver` read
(`fetchOverride = None`). All use an injected resolver, so no real DNS, and with the table in place no connection. Each
edge assertion names its address.

The red run (no table) is the drop mutation for every row, since each row has its own named test and the rows are
disjoint: 11 of 11 row tests red. With the guard open the end-to-end rows would try to connect, so their red run happens
in a network namespace that has loopback only, after dependencies and test classes are built outside it:
`unshare --user --map-current-user --keep-caps --net sh -c 'ip link set lo up; ...'`. No sbt server may be left running
outside, or sbt hands the tests to that server; the proof that the run was inside is a "Network is unreachable" cause in
its output. A new row is red there because the message is not "disallowed address". If the specs cannot run that way, the
executor stops and reports it instead of running them on the open network.

The prefix-length mutations run only the pure `ContentSourceSupportBlockedRangesSpec`, which opens no socket:

- One bit longer, all rows together: 11 of 11 red.
- One bit shorter, all rows except `64:ff9b:1::/48`: 9 of 10 red. The survivor is `240.0.0.0/4`: `/3` adds only
  `224.0.0.0/4`, which `isMulticastAddress` already refuses, so it is an equivalent mutant.
- One bit shorter, `64:ff9b:1::/48` alone, since `/47` also covers the first allowed address above `64:ff9b::/96`: red for
  the `64:ff9b:1::/48` row, and for the `64:ff9b::/96` row through that overlap.

## Risks / Trade-offs

- [A network that reaches IPv4 hosts through DNS64 answers public names with `64:ff9b::/96` addresses, and the guard
  refuses a host if any of its addresses is blocked, so every such source would be refused there] → the ticket requires
  the whole prefix refused; the comment on the table says so.
- [A source that points at a carrier-grade NAT address, such as an overlay-network host, stops working] → intended: that
  space is not public.

## Planner Notes

Self-approved: the neighbouring ranges in D2 (one row each, no legitimate public source host).
