# HEL-2312: CI: restore the backend compile cache at the start of each browser test group

## Description

Owner decision, 2026-12-28: try this instead of HEL-2296. Each of the 17 browser test groups compiles the backend itself. HEL-2296 found that waiting for one shared build saves about 12 runner minutes but makes the whole run up to 213 s longer. Restoring a compile cache at the start of each group would not make them wait. Nobody has measured it.

**First: measure, then decide**

* How long each group really waits for the compile, from finished runs.
* The time to download and unpack the cache, and its size against the repository's cache limit.
* How often the cache would fit: a PR that changes backend code compiles part of it again.

**Done when**

* The saving is at least 5 runner minutes per run and the whole run is not longer. Otherwise report the figures and stop.
* A group never runs old code: a cache from other sources leads to a compile, and a test proves it.

HEL-2296's figures come from a replay of 16 runs. HEL-1368 (parked) lists the other setup time in these groups.

origin_kind: followup
origin_ticket: HEL-2296

## Scope notes (driver)

No wider workflow permissions, no change of group counts, no test removals, no product code. HEL-1368 is parked: do not build it.
Red proofs and docs are part of the change.
