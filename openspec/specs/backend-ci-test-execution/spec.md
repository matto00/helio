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
The backend legs, `frontend`, `security` and `ci-complete` jobs SHALL each declare a job timeout of roughly two to three
times their measured typical duration, so a hung job fails instead of holding a runner until the platform default.

#### Scenario: A job hangs
- **WHEN** a step in one of these jobs stops making progress
- **THEN** the job is failed at its declared timeout and the required aggregate check fails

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
placeholder weight.

#### Scenario: weights cover the current suites
- **WHEN** the weights are regenerated
- **THEN** every backend test suite discovered by the build has a measured weight, and the regeneration command and the
  CI runs it read are recorded

#### Scenario: the heaviest leg has headroom
- **WHEN** the shard partition is computed from the regenerated weights
- **THEN** the predicted test time of the heaviest leg plus its measured compile time is within the headroom budget
  stated in the change's design, and a real CI run of the change shows every leg finishing inside the in-step deadline

### Requirement: Backend legs keep measured headroom under their job timeout
Each backend CI leg's job timeout SHALL exceed that leg's measured worst-case duration (pre-steps, the "Compile and
test" step, and post-steps, including fixed per-leg work such as the compile-cache prune, selftests and main-only cache
saves) by at least the headroom stated in the change's design. Fixed per-leg work SHALL NOT be concentrated on the leg
that also carries the main-only cache saves when another leg can run it with the same guarantee. The compile-cache
prune SHALL keep and drop exactly the same content as before any speed change.

#### Scenario: a main push saves the compile cache
- **WHEN** shard 0 of a `main` push runs its tests, prunes the compile cache and saves it
- **THEN** the job finishes inside its job timeout with at least the stated headroom at the measured worst-case test
  duration

#### Scenario: a pull request runs the prune canary on every leg
- **WHEN** a pull-request run restores a compile cache and prunes it before compiling on every backend leg
- **THEN** every leg finishes inside its job timeout with at least the stated headroom at the measured worst-case test
  duration

#### Scenario: the prune result is unchanged
- **WHEN** the prune runs on the same cache and compile output before and after the speed change
- **THEN** the kept and dropped CAS blobs and `ac` entries are identical

### Requirement: The backend in-step deadline keeps measured headroom over the worst test step
The backend CI "Compile and test" step's in-step deadline SHALL exceed the worst measured duration of that step, taken
over distinct job executions of a stated sample of recent main CI runs, by at least the headroom stated in the
change's design. The deadline plus its thread-dump capture and grace SHALL stay inside the step's `timeout-minutes`,
and the worst measured pre-steps plus the step bound plus the worst measured post-steps SHALL stay inside the job's
`timeout-minutes`.

#### Scenario: the deadline is set from a measured sample
- **WHEN** the backend in-step deadline is set or changed
- **THEN** the change records the sampled main runs, the per-shard worst test step, and the resulting headroom, and the
  headroom is at least the stated threshold

#### Scenario: the deadline stays inside the step and job bounds
- **WHEN** a backend leg's test step is stopped by the in-step deadline
- **THEN** the deadline plus capture and grace is under the step bound, and the worst measured pre-steps plus the step
  bound plus the worst measured post-steps is under the job bound
