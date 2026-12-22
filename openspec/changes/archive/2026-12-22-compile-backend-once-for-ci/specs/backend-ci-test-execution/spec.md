## ADDED Requirements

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

## MODIFIED Requirements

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
