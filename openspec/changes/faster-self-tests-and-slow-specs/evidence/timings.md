# Timings

Local: wall seconds of `nice -n 19 npm run ...`, two runs each, nothing else heavy of this lane running (other lanes were;
each file records the load). CI median: the step's duration over 13 successful `main` runs of 2026-12-25 to 27
(`ci-step-times.txt`).

| Item | Before (s) | After (s) | CI median before (s) | Shown to still work |
| --- | --- | --- | --- | --- |
| Credential self-test | 357.3, 354.7 | 116.2, 100.9 | 496 | `red-cred-*.txt` (10 faults) |
| Dev-data self-test | 103.2, 103.1 | 15.4, 15.1 (114/114 pass) | 110 | `red-dev-data-no-clear.txt`, `stuck-psql-still-killed.txt` |
| sbt hang self-test | 41.9, 42.1 | same script; a PR that leaves its files alone does not run it | 45 | `red-needed-*.txt`, leg-guard selftest |
| Commit hook, code commit (`2fec94d69`) | 700.3 (one run, full hook) | unchanged by design | n/a | `hook-mixed-commit.txt`: every check ran, jest included |
| Commit hook, report-only commit | about the same as a code commit (the hook had no skip) | 2.9 (`934f17bba`; amended to add this line, same short path) | n/a | `precommit-scope.selftest.mjs`, `red-scope-*.txt`, `red-parity-real-hook.txt` |

The sbt self-test now runs in `backend-compile`, so `backend` legs start about 45 s later on a `main` run. In 12 of the
13 runs read, `e2e` ended after `backend`, as design D4 says; in run 52009742991 `backend` ended 2 s after `e2e`.

Backend specs and removed classes are not in this table (groups 2 and 3).
