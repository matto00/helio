## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD `8af1ba481f53f9c06a6d61582da1fad1f0156399` (planning artifacts uncommitted). `prior-reports.sh`: `READY count=1`, read in full.

### What I verified (with evidence)

- **The tree matches the design.** `ContentSourceSupport.isBlockedAddress` is as D1 describes: five `InetAddress` predicates plus `isUniqueLocalIPv6`.
- **The edges and expected red counts are right.** I modelled the 11 rows, their edges and today's predicates independently in Python `ipaddress`:
  - full table: 0 wrong edges; no table: 11 of 11 red; one bit longer: 11 of 11 red
  - one bit shorter without `64:ff9b:1::/48`: 9 of 10 red, survivor `240.0.0.0/4`
  - `64:ff9b:1::/48` alone at `/47`: red for `64:ff9b:1::/48` and `64:ff9b::/96`

  All match D5, as do the "no allowed neighbour" statements.
- **The loopback-only namespace works here.** I ran the `unshare` command of D5. Only `lo` was present, and connects to `100.64.0.1`, `240.0.0.1`,
  `0.0.0.1`, `64:ff9b::a9fe:a9fe` and `::169.254.169.254` each failed at once with "Network is unreachable". I did not run sbt in it; D5 has a
  stop-and-report clause for that case.
- **The proof of being inside is obtainable.** `RestRequestIssuer` line 140 logs the failed request with its exception, so the cause reaches the
  output of the REST rows even though the returned message is only "Request failed".
- **The end-to-end rows have a red.** `SqlHostSeamBlockedClassesSpec` requires `SqlEgressRefusedException` and "disallowed address". In
  `RestConnectorEgressGuardSpec` the shared table feeds `create`, `update`, `inferRest` and `testRest`, the last two through a real driver.
- **Scope and spec delta.** Both acceptance criteria are covered (D2 with tasks 1.1 and 2.1-2.3; D4 with task 1.2). The delta keeps the baseline
  requirement and its scenarios unchanged and adds only the D2 ranges and two scenarios.
- **Not re-derived:** the D4 byte-limit trace, which round 1 verified at this same HEAD. Task 1.2 checks it again.

### Stated selection criterion

"Rejected: eleven of those are harder to check than eleven rows." and "Rejected here: a change of policy shape the ticket does not ask for."

### Prior change requests

- skeptic-design-1.md #1: "**The red run and mutation runs would open real outbound connections; D5 says there are none.**" and "State in D5 and
  tasks 2.4/2.5 how these runs stay off the network." — RESOLVED. D5 puts the end-to-end red run in a loopback-only namespace, built outside it,
  with no sbt server left outside, a proof of being inside and a stop clause. Task 2.4 names it. The mutation runs use only the pure spec
  (D5, task 2.5), which opens no socket.
- skeptic-design-1.md #2, first argument: "`240.0.0.0/4` shortened to `/3` adds only `224.0.0.0/4`, which `isMulticastAddress` already refuses. It is
  an equivalent mutant: no test can go red. Name it as an expected survivor with that reason" — RESOLVED. D5 does, with the reason.
- skeptic-design-1.md #2, second argument: "`64:ff9b:1::/48` shortened to `/47` also covers all of `64:ff9b:0::/48` [...] Shorten those two rows in
  separate runs." — RESOLVED. D5 shortens `64:ff9b:1::/48` in its own run and explains the overlap.
- skeptic-design-1.md #2, third argument: "State the expected red set for each batch (longer: 11 of 11; shorter: 10 of 11, across the split) so the raw
  output can be checked by count." — RESOLVED. D5 states 11 of 11, 9 of 10, and the solo run: 10 of 11 across the split. My model gives the same.

### Criterion drift

Unchanged. Both quoted sentences are still in D1.

### Verdict: CONFIRM

### Non-blocking notes

- sbt 2 starts in client mode and leaves a server behind. The server started inside the namespace must also be stopped by exact PID before any later
  run outside it, or that run would execute inside the namespace.
- `create` and `update` never connect. Their rows are red without the guard because the row is accepted, not because of a network error, so "red
  there because the message is not 'disallowed address'" applies only to the connecting rows.
- `RestConnectorEgressGuardSpec` is at 331 lines; keep the added rows inside the 400-line rule.
- `openspec/specs/csv-url-ingestion/spec.md` lists the refused classes again. It stays true but is now incomplete.
