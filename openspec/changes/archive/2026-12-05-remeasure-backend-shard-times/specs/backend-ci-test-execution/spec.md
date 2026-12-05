## ADDED Requirements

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
