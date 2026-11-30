# HEL-1893: osv-scanner suppressions expired 2026-11-26: re-verify aircompressor/zookeeper advisories, upgrade or extend

## Description

CI's `security` job (backend osv-scanner) now fails on every PR, and will fail on main's next run. The three
suppressions in `backend/osv-scanner.toml` had `ignoreUntil = 2026-11-26` and have expired:

* `io.airlift:aircompressor` GHSA-vx9q-rhv9-3jvg (8.2)
* `org.apache.zookeeper:zookeeper` GHSA-7286-pgfv-vxvh (9.1)
* `org.apache.zookeeper:zookeeper` GHSA-r978-9m6m-6gm6

HEL-452 added them with these reasons:

* aircompressor: the fix needs a version Spark 3.5.x can't use without a Spark major bump.
* ZooKeeper: it is reached only through Spark's HA path, which this deployment never uses.

HEL-1882 (PR #1283) passed every gate but can't merge until this lands.

Owner ruling, 2026-11-25: re-verify, upgrade where a compatible fix exists, otherwise extend.

## Acceptance criteria

* For each advisory, check whether a fixed version now exists that the current Spark line can use.
  * If one exists, upgrade and remove that suppression.
  * If none exists, keep the suppression and say why.
* Re-verify from the current tree that the ZooKeeper path is unreachable in prod. Do not copy the HEL-452 reasoning
  without checking it.
* Give each remaining suppression a fresh written reason and an `ignoreUntil` 90 days out.
* Run an unsuppressed osv-scanner scan on the current SBOM and record the result. The suppression list must match
  exactly what that scan reports.
* The `security` job passes in CI. If any dependency changes, the full backend suite passes too.

## Agent notes

The failure was seen on HEL-1882's PR jobs 139598329063 and 139605812417 (2026-11-26 ~00:28Z). Main's last green
`security` run was on 014317f53 at 22:49Z, before the expiry. The header comment in `backend/osv-scanner.toml`
describes how the list was derived (HEL-459/HEL-1367).

Driver constraints (binding): if an upgrade needs a Spark major bump or any API change, do not do it: escalate. Keep
the change narrow; no unrelated tidies.
