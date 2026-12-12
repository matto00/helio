# HEL-2088: SQL drivers bypass the injected host resolver, so tests can't fake DNS for SQL paths

## Description

HEL-2007 added a host gate before refinement previews and reused the injectable host resolver. The SQL connector
drivers resolve hosts themselves rather than through that injected resolver, so a test cannot fully fake DNS on the SQL
paths. The REST paths can.

Goal: route SQL host resolution through the same injectable seam, or document why it can't be done, so the SQL
host-rule tests run without real DNS.

Found during HEL-2007; filed by owner triage on 2026-12-11.

## Acceptance Criteria

- Every SQL connect path (direct connect, connection test, pooled reads, engine reads, infer/preview/refresh) resolves
  the configured host through the injected resolver seam, and the TCP connection is made to an address that seam
  returned and the egress policy validated (no second, independent driver lookup decides the destination).
- The production host rules do not weaken: loopback, private, link-local (incl. cloud metadata), unique-local, any-local
  and multicast addresses are refused, and a DNS rebind between check and connect cannot reach an internal address.
- Each SQL host rule is proven to refuse using a fake resolver, with no real DNS lookup deciding the outcome, for both
  `postgresql` and `mysql`; a mutation that bypasses the seam turns a test red.
- The seam is usable from a test (HEL-2090 will reuse it): a test can name a fake host, map it to a local listener,
  and reach it through the seam.
- Any residual driver-side lookup that cannot be routed through the seam is documented with evidence and shown not to
  decide the destination.
