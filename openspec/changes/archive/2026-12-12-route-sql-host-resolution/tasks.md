## Standing Constraints

(none yet)

## 1. Tests (red first)

- [x] 1.1 Write the seam spec(s) per design D6 (a)-(g) for both dialects (`.invalid` names, loopback-only destinations); run with `nice -n 19 sbt -J-Xmx3g`, confirm red against main's code, and commit the red output as .txt evidence before any implementation change

### Backend

## 2. Backend

- [x] 2.1 Surface the full validated address list from the gate's single resolution (D2) without changing REST behaviour or `EgressCheck.Allowed(_)` matches; verify by spec (c)'s per-connect resolver count
- [x] 2.2 Extend `EgressConnectGuard` with the connect target and set it in `SqlConnectorDriver.connect` (D1); verify `SqlConnectorDriver.scala` stays under ~400 lines
- [x] 2.3 Give `PgEgressSocketFactory` a `(Properties)` constructor capturing the target and returning a pre-connected, re-validated socket (D3); verify by specs (a)-(f), escalating if D3's stop clause applies
- [x] 2.4 Override `MysqlEgressSocketFactory.connect` over the pinned addresses (D4) and pin the cancel session via a synchronized `PropertySet`-keyed weak map (D5); verify by specs (a)-(g), escalating if D5's preconditions fail
- [x] 2.5 Document the pinning model and the cancel paths in the factory doc comments and correct `RefinementEgressFixture.scala`'s stale comment (D7)

### Tests

## 3. Tests (green, mutations, regressions)

- [x] 3.1 Move every D7-listed spec (and any others found by the D7 grep) to loopback destinations without weakening any assertion, listing each legitimately re-expressed rebinding assertion; run each full file green
- [x] 3.2 Run each D6 mutation, record it red, revert it; save the transcript as .txt evidence
- [x] 3.3 Run the SQL connector, TLS, pool, read and egress spec files plus `SourceServiceSpec` and the refinement egress spec in shards under the Bash timeout; all green
- [x] 3.4 Run backend format/code-quality checks and the pre-commit hook; all pass
