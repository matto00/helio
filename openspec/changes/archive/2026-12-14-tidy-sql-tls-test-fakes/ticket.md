# HEL-2126: Tidy the SQL TLS test fakes and the cancel spec's Postgres scope

## Description

Three test-only tidies left from HEL-2101:

1. Fold `FakeMysqlTlsServer` into `FakeMysqlServer` as a TLS mode, so there is one MySQL fake.
2. `SqlHostSeamCancelSpec` starts embedded Postgres for the whole suite, although only its Postgres case needs it. Start it only for that case.
3. Two assertions on 127.0.0.2 are always true. Label them as guards in a comment, or replace them with checks that can fail.

## Acceptance criteria

* The specs that use the fakes keep passing, and suite runtime does not grow (report before and after).
* Any check kept as a real assertion is shown to fail under a mutation.

## Driver notes (claims to verify)

* Low priority, backend test-only. TLS certificates stay minted at test runtime (`SqlTlsTestCerts`); no public addresses.
* No production code change unless a seam truly needs it (say so if it does). `SqlConnectorDriver.scala` is 397 lines: do not grow it past ~400.
* sbt: `nice -n 19 sbt -J-Xmx3g`, testOnly the affected specs.
