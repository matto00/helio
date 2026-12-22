# HEL-2210: Backend CI jobs run out of time after changes that recompile every test

## Description

Each backend CI job stops at a 14-minute limit. When a change makes the job recompile all of the backend's roughly 1,440 test files, some jobs hit that limit without reporting a failing test, and someone has to re-run them. [HEL-527](https://linear.app/helioapp/issue/HEL-527/bigquery-connector-service-account-auth-datasettable-or-query-typed) hit it on several pushes, and main hit it on the merge itself.

The cost is slow merges, and red results on main that people learn to ignore.

## Acceptance Criteria


* We know where the time goes in a slow job: compiling, tests, or uneven splitting between the four jobs.
* A change that recompiles every test finishes with room to spare on several runs in a row.
* A job that really hangs is still stopped, and still leaves the diagnostics it does today.

Try making the work smaller or more even first. Raising the limit alone is the fallback.

+++ Agent notes

* The limit is `--deadline 840` passed to `scripts/ci-sbt.sh`.
* Main run 50786743972 attempt 1 (c47525357), `backend (2)`: 1,441 test sources began compiling at 11:08:16 and tests were visible in the log by 11:12:48, so about 4.5 minutes passed between them.
* Whole-job minutes on recent green main runs range from 7 to 14.
* Ideas, not checked: compile once and share the result with the four jobs; rebalance suite weights; find why one change invalidates every test file.

+++

origin_kind: followup
origin_ticket: [HEL-527](https://linear.app/helioapp/issue/HEL-527/bigquery-connector-service-account-auth-datasettable-or-query-typed)
