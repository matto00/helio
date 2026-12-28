# backend-ci-test-execution Specification

## Purpose
Defines how the backend test suite is executed in CI so that every test suite runs exactly once per pipeline, every
part of that execution gates merges, and a test is only ever removed with named surviving coverage.

## Requirements

### Requirement: Every backend test suite runs exactly once per CI pipeline
When the backend test suite is split across parallel CI shards, the assignment of test suites to shards SHALL be a
deterministic partition of the full set of discovered test suites: every suite assigned to exactly one shard. The
build SHALL verify this partition each time a shard runs and SHALL fail that shard, naming the offending suites, if
any suite is assigned to no shard or to more than one.

#### Scenario: A newly added spec is picked up without configuration
- **WHEN** a new test suite is added that no shard-balancing data mentions
- **THEN** it is assigned to exactly one shard and runs in CI

#### Scenario: A partition defect fails loudly
- **WHEN** the shard assignment would leave a discovered suite unassigned or assign it to two shards
- **THEN** the shard run fails before executing tests, and its output names each such suite

#### Scenario: Unsharded runs are unchanged
- **WHEN** the backend tests run with no shard selected (a local `sbt testFull`)
- **THEN** every discovered test suite runs, exactly as before this change

### Requirement: Every backend CI shard gates merges
The required CI aggregate check SHALL fail when any backend shard fails or is cancelled, and SHALL NOT succeed before
every backend shard has completed.

#### Scenario: One shard fails
- **WHEN** a single backend shard has a failing test while all other shards pass
- **THEN** the backend job's aggregate result is failure and the required aggregate check fails

### Requirement: A backend test is removed only with named surviving coverage
Removing a backend test for redundancy SHALL be recorded with the removed test's suite and name, the reason class
(duplicate, retired feature, or copy-pasted variant), and the suite and name of a test that still asserts the same
behaviour. A test SHALL NOT be removed or weakened to resolve flakiness.

#### Scenario: A removal without surviving coverage
- **WHEN** no remaining test can be named that asserts the removed test's behaviour
- **THEN** the test is not removed without an explicit driver or owner ruling

### Requirement: Backend CI timing is profiled from CI logs
The change that alters backend CI execution SHALL carry a profile, measured from CI run logs, giving per-phase
timings (setup, dependency resolution, compile, test-compile, test execution) and the 20 slowest test suites, both
before and after the change, together with the total test count before and after.

#### Scenario: The profile reconciles test counts
- **WHEN** the after-change profile reports per-shard test counts
- **THEN** their sum equals the before-change count minus the tests listed as removed, plus any tests added

### Requirement: Superseded pull-request CI runs are cancelled; main runs never are
The CI workflow SHALL cancel an in-progress or pending run for a pull request when a newer commit is pushed to that same
pull request, and SHALL NOT cancel, or leave pending behind another, any run triggered by a push to `main`.

#### Scenario: A new push supersedes a PR run
- **WHEN** a run for a pull request is in progress and a new commit is pushed to the same pull request
- **THEN** the older run is cancelled and the newer run proceeds

#### Scenario: Two pushes to main in quick succession
- **WHEN** two commits are pushed to `main` while the first commit's run is still in progress
- **THEN** both runs complete; neither is cancelled

### Requirement: Every CI job owned here has a bounded run time
The backend compile job, the backend legs, `frontend`, `security` and `ci-complete` jobs SHALL each declare a job
timeout of roughly two to three times their measured typical duration, so a hung job fails instead of holding a runner
until the platform default. The backend compile job's timeout SHALL instead be set from its measured worst-case cold
compile plus its stated headroom, because its typical duration (an exact compile-cache hit) is far shorter than a
legitimate cold compile; the change records that arithmetic.

#### Scenario: A job hangs
- **WHEN** a step in one of these jobs stops making progress
- **THEN** the job is failed at its declared timeout and the required aggregate check fails

#### Scenario: A cold compile is not mistaken for a hang
- **WHEN** the backend compile job runs with no compile-cache match and compiles every source
- **THEN** it finishes inside its in-step deadline and job timeout with at least the stated headroom

### Requirement: A failing backend test always fails the sbt invocation
Any backend sbt test invocation (`testOnly`, `testFull`, `test`, through any launcher, thin client or server, locally
or in CI) in which at least one test fails or a suite aborts SHALL exit non-zero, even when sbt's own forked-test
result reporting loses that group's results. The failure output SHALL report the failed and aborted counts and point
to ScalaTest's per-suite output in the same log (the suite's header line followed by its `*** FAILED ***` test lines).
A whole-run abort inside a forked JVM that still exits zero SHALL fail the CI step; locally it is a documented
residual risk, not a guarantee.

#### Scenario: Lost forked-test events
- **WHEN** a forked test group's tests fail and sbt receives no result events for that group
- **THEN** the sbt invocation exits non-zero, its output reports the failed count, and the same log shows the failed
  suite's header line followed by its `*** FAILED ***` test lines

#### Scenario: Passing run is unaffected
- **WHEN** every selected test passes
- **THEN** the sbt invocation exits zero, and a failure recorded by an earlier invocation never fails a later one

#### Scenario: CI log carries a failure summary
- **WHEN** the CI sbt wrapper's sbt process exits zero but its log contains a ScalaTest failed or aborted summary or a
  run-aborted line
- **THEN** the CI step fails and names the reason

### Requirement: Backend shard packing weights reflect current suites
The per-suite weights used to pack backend test suites into CI shards SHALL be regenerated from measured CI suite
timings, cover every suite that exists in the tree at regeneration time, and be reproducible by a documented command,
so that no shard leg's predicted test time drifts toward its in-step deadline because new suites were packed at a
placeholder weight. A suite with no row SHALL be packed at the 75th percentile of the known rows.

#### Scenario: weights cover the current suites
- **WHEN** the weights are regenerated
- **THEN** every backend test suite discovered by the build has a measured weight, and the regeneration command and the
  CI runs it read are recorded

#### Scenario: the heaviest leg has headroom
- **WHEN** the shard partition is computed from the regenerated weights
- **THEN** the predicted test time of the heaviest leg plus its measured compile time is within the headroom budget
  stated in the change's design, and a real CI run of the change shows every leg finishing inside the in-step deadline

> Delivery note (HEL-2263, 2026-12-26): the CI run of this change is still to come.
> The predicted headroom comes from replaying finished runs.

#### Scenario: a suite without a row is weighed cautiously
- **WHEN** a discovered suite has no row in the weight table
- **THEN** it is packed at the 75th percentile of the known rows, on exactly one leg

### Requirement: Backend legs keep measured headroom under their job timeout
Each backend CI job (the compile job and each test leg) SHALL have a job timeout that exceeds that job's measured
worst-case duration (pre-steps, its sbt step, and post-steps, including fixed work such as the compile-cache prune,
selftests, the compile-output hand-off and main-only cache saves) by at least the headroom stated in the change's
design. Work that only needs compiled output (the pull-request prune canary, the main-only compile-cache prune and the
cache saves) SHALL run once, in the compile job, not on every test leg. The compile-cache prune SHALL keep and drop
exactly the same content as before any speed change.

#### Scenario: a main push saves the compile cache
- **WHEN** the compile job of a `main` push compiles, prunes the compile cache and saves it
- **THEN** the job finishes inside its job timeout with at least the stated headroom at the measured worst-case
  compile duration, and no test leg prunes or saves a cache

#### Scenario: a pull request runs the prune canary on every leg
- **WHEN** a pull-request run restores a compile cache
- **THEN** the prune canary that used to run on every leg runs once, in the compile job, before compiling; no test leg
  runs it, and every backend job finishes inside its job timeout with at least the stated headroom

#### Scenario: the prune result is unchanged
- **WHEN** the prune runs on the same cache and compile output before and after the speed change
- **THEN** the kept and dropped CAS blobs and `ac` entries are identical

### Requirement: The backend in-step deadline keeps measured headroom over the worst test step
The backend test legs' sbt step in-step deadline SHALL exceed the worst measured duration of that step, taken over
distinct job executions of a stated sample of CI runs that include changes recompiling every test source, by at least
the headroom stated in the change's design. The compile job's in-step deadline SHALL likewise exceed its worst measured
cold compile by that headroom. Each deadline plus its thread-dump capture and grace SHALL stay inside its step's
`timeout-minutes`, and the worst measured pre-steps plus the step bound plus the worst measured post-steps SHALL stay
inside the job's `timeout-minutes`.

#### Scenario: the deadline is set from a measured sample
- **WHEN** a backend in-step deadline is set or changed
- **THEN** the change records the sampled runs, the per-shard worst test step, the worst compile step, and the
  resulting headroom, and the headroom is at least the stated threshold

#### Scenario: a change that recompiles every test source, several runs in a row
- **WHEN** at least three consecutive CI runs of a change that recompiles every backend test source complete
- **THEN** every backend test leg finishes its sbt step within its deadline with at least the stated headroom, and the
  change records each leg's step time against the deadline

#### Scenario: the deadline stays inside the step and job bounds
- **WHEN** a backend sbt step is stopped by its in-step deadline
- **THEN** the deadline plus capture and grace is under the step bound, and the worst measured pre-steps plus the step
  bound plus the worst measured post-steps is under the job bound

### Requirement: The backend is compiled once per CI run and the test legs reuse that output
A CI run SHALL compile the backend's main and test sources in exactly one job, and every backend test leg SHALL start
from that job's compile output, so a change that recompiles every test file costs compile time once, outside every
test leg's in-step deadline. The compile job SHALL run sbt through the same deadline wrapper as the test legs. A test
leg SHALL NOT silently recompile what the compile job produced: if its sbt run compiles any source, the leg's log SHALL
say so with a warning naming the count. The compile job SHALL be required by the aggregate `ci-complete` check.

#### Scenario: a change that recompiles every test file
- **WHEN** a pull request's change makes sbt recompile every backend test source
- **THEN** the compile job compiles them once, and each backend test leg's sbt step compiles zero sources and runs only
  its shard's suites

#### Scenario: the hand-off is lost or stale
- **WHEN** a backend test leg's sbt run compiles one or more sources after restoring the compile job's output
- **THEN** the leg's log carries a warning that names the number of sources compiled, and the leg still runs its tests

#### Scenario: one failed test leg is re-run on its own
- **WHEN** a single backend test leg is re-run without re-running the compile job, within the hand-off's stated
  retention period
- **THEN** the re-run leg finds the compile job's output from the earlier attempt, compiles zero sources and runs its
  suites

#### Scenario: the hand-off has expired
- **WHEN** a test leg cannot download the compile job's output
- **THEN** the leg fails with an error that names the missing output and says to re-run the compile job as well

#### Scenario: the compile job fails or hangs
- **WHEN** the compile job's sbt step fails, or exceeds its in-step deadline
- **THEN** no backend test leg runs, the compile job captures the same diagnostics a test leg captures on a deadline
  stop, and the required aggregate check fails

#### Scenario: why one change recompiles every test file
- **WHEN** the change is delivered
- **THEN** its evidence states, from a reproducible probe, which kind of change makes sbt recompile every test source

### Requirement: The backend leg count agrees across the workflow
The number of backend test legs SHALL be set by the backend job's matrix list. The shard count passed to the build SHALL
be derived from the matrix size, and a CI check SHALL fail, naming both values, when the job's `max-parallel` differs from
the number of legs. The leg
count is an owner decision recorded with the change that sets it (six legs since the owner decision of 2026-12-27, up from five).

#### Scenario: a leg is added and a dependent value is not updated
- **WHEN** the backend matrix list is extended and `max-parallel` keeps its old value
- **THEN** the CI check fails and its message names the stale value and the value the matrix implies

#### Scenario: every leg runs
- **WHEN** the backend job runs with six legs
- **THEN** all six may run at the same time, and each discovered suite runs on exactly one of them

### Requirement: The hang-diagnostics self-test runs on main and when its files change
The sbt hang-diagnostics self-test SHALL run once per CI run, in a job that also runs when `main` reuses a pull request's
result, on every push to `main`. On a pull request it SHALL run when the pull request changes a file it covers, and also
when the list of changed files can't be read or is empty. A CI check SHALL fail when the step sits in a job that a reused
`main` run skips, or when its condition could skip it without an explicit "not needed" answer.

#### Scenario: A push to main
- **WHEN** CI runs for a push to `main`, reused or not
- **THEN** the self-test runs

#### Scenario: A pull request that leaves its files alone
- **WHEN** a pull request changes none of the covered files
- **THEN** the self-test is skipped and the log says why

#### Scenario: The list can't be read
- **WHEN** the changed files of a pull request can't be read
- **THEN** the self-test runs
