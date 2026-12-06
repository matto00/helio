# HEL-1987: Bound the per-instance heap of concurrent source reads and the rows they keep

## Description

origin_kind: followup
origin_ticket: HEL-1963

Each source read now has a heap bound of its own. One instance has no bound across reads that run at the same time.

* **SQL reads** (HEL-1963): each one stops at a 192 MB budget. Nothing limits how many run at once on one instance.
* **REST reads** (HEL-1961): the transient parse cost of default-limit reads is bounded per instance (a 256 MB body pool and a 384 MB parse pool).
* **Rows kept after a read**, for every source kind: no per-instance bound. HEL-1961's design names this gap (D6).

These rows become a run's source frame, which `RunLimits` prices per run, not per instance. Concurrent runs are capped per user (`PIPELINE_RUN_MAX_CONCURRENT`), not per instance. Many concurrent SQL reads, or runs holding large source frames, can together exceed the 1,536 MB prod heap.

## Acceptance criteria

* State a per-instance heap bound for concurrent SQL reads, and for the rows every source kind keeps after a read (until the run walk takes them over). The bound may compose with HEL-1961's REST pools or replace them, but it must be measured against the 1,536 MB prod heap.
* Past the bound, a read waits a bounded time, then fails with a curated busy message naming the limit. It never ends in an OOM.
* Measure the worst concurrent case before and after, in the format of HEL-1012's and HEL-1963's `measurements.md`.
* Realistic concurrent workloads keep working (state the shapes and concurrency tested). Name any new busy-failure mode for workloads that work today, and get an owner ruling on it before shipping.

## Minor, same area

Every SQL read's whole-read deadline runs on one shared JVM timer thread (`SqlRowReader`, HEL-1963 design D2a). An abort that hangs on that thread would delay every other SQL read's deadline. Both drivers close the socket at once, and the per-row deadline check backs it up. So this is theoretical. TLS connections were never probed.

## Agent notes

* Evidence: `openspec/changes/archive/2026-12-04-bound-sql-read-memory/` (design D7, measurements.md); `openspec/changes/archive/2026-12-04-bound-default-rest-read-heap/` (design D4-D6); `openspec/changes/archive/2026-12-02-per-source-row-cap/measurements.md`.
* Limits live in `SourceReadLimits`. Read HEL-1963's D7 before designing. It rejected two options: joining HEL-1012's single opt-in permit, which would serialise every large SQL read with every opt-in REST read across tenants; and joining HEL-1961's REST pools, which price REST pages and have no body to reserve for a SQL read.
* Triage: owner chose standalone on 2026-12-05 (ac_relevant=no, effort=large, overlap=none).

## Driver brief (owner ruling 2026-12-06, relayed by the driver; treat as claims to verify)

* Any new busy-failure mode that a workload working today would hit needs an owner ruling BEFORE shipping (escalated with the workload shape, numbers and a recommendation).
* A busy refusal follows HEL-1964's class rules: `503` with `Retry-After` (`SourceReadLimits.BusyRetryAfterSeconds`).
* The Minor item (shared JVM timer thread for SQL deadlines) is in scope only if small and proven; otherwise report it, do not file.
* Any file this PR creates or grows past ~400 lines is split in this PR. Update CLAUDE.md's per-source read limits paragraph if behaviour changes.
* Avoid `api/ApiRoutesServiceWiring.scala` and `api/http/TopLevelErrorHandlers.scala` (another lane's files); if needed, park and report first.
