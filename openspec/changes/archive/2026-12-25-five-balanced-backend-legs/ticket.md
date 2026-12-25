# HEL-2267: Backend CI legs are close to their 840 s limit and growing

## Description
The four backend CI legs get slower as tests are added, and `ci-sbt` stops a leg at 840 s. A stopped leg fails
`ci-complete` and blocks the merge. It has happened repeatedly with every test green: run 51583486031 backend (2), run
51785201644 backend (1), run 51835979292 backend (1).

"Compile and test" step, seconds per leg, first-attempt-green main runs (fastest to slowest):
12-17 23:46: 423, 461, 547, 550 | 12-21 20:47: 459, 461, 487, 599 | 12-22 22:34: 419, 431, 526, 623 | 12-24 00:53: 474, 553, 583, 669
12-24 10:50: 532, 547, 682, 689 | 12-25 04:06: 545, 554, 677, 736 | 12-25 05:05: 519, 555, 752, 759 | 12-25 07:54: 582, 628, 633, 728

The slowest leg grew by about 200 s in a week. Runner speed varies too, so separate the two before choosing a fix.
Look at the slowest suites, how evenly the suites are split, the cost of more legs (at most 20 jobs at once), the test
forks per leg, and raising the deadline only as a last resort.

## Scope set by the driver (2026-12-25)
Regenerate the backend suite weights from recent green main runs, cover the suites with no weight, keep the exactly-once
proof (and show it failing). Backend CI jobs only: no product code, no Sql* specs, no change to what a test proves.
OWNER DECISION 2026-12-25, relayed by the driver: "Add a fifth group (Recommended)". The 840 s limit stays, and so do two
forks at once per leg.

## Acceptance criteria
- The backend job runs five legs; every place that knows the leg count agrees, and a disagreement fails a check.
- Every backend suite on main has a measured weight; the runs read and the command are recorded.
- Every suite runs exactly once across the five legs, and the exact-once check is shown failing.
- The profile separates runner speed from test time and shows the planned seconds per leg for five legs, with HEL-604's
  and HEL-2264's tests counted in.
- The slowest leg on main stays under about 650 s over 5 runs, or the owner has accepted another number. (Cannot be shown
  before the merge: the projection is recorded here, the after-profile is reported as a follow-up.)
