## Why

The shared egress guard refuses loopback, private, link-local, any-local and multicast addresses, but lets through other
special-use ranges that no public source host uses: carrier-grade NAT space, the rest of `0.0.0.0/8`, and the IPv6 forms
that embed an IPv4 address (NAT64, 6to4). An embedded address can be one the guard refuses in its plain form. This closes
gaps in the guard; whether production can route to any of these ranges was not established.

## What Changes

- `ContentSourceSupport.isBlockedAddress` also refuses the ranges the ticket names: `100.64.0.0/10`, all of `0.0.0.0/8`,
  `64:ff9b::/96`, `2002::/16`.
- It also refuses the neighbours of the same two kinds, each one table row: `192.0.0.0/24`, `198.18.0.0/15`,
  `240.0.0.0/4` (including broadcast), IPv4-compatible `::/96`, IPv4-translated `::ffff:0:0:0/96`, local-use NAT64
  `64:ff9b:1::/48`, Teredo `2001::/32`.
- The refusal message and status stay the ones blocked addresses already give.
- The ticket's second item (a byte limit on REST reads) is already on main; no code is added for it.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `outbound-egress-guard`: the shared policy's list of refused address classes grows.

## Impact

`backend/src/main/scala/com/helio/services/sources/ContentSourceSupport.scala` and tests. Every caller (REST, URL, CSV,
SQL, BigQuery, Cloud Storage, S3) already takes its decision there, so none changes.

## Non-goals

- No migration, frontend or API-shape change.
- The documentation ranges (`192.0.2.0/24`, `198.51.100.0/24`, `203.0.113.0/24`, `2001:db8::/32`) stay allowed.
