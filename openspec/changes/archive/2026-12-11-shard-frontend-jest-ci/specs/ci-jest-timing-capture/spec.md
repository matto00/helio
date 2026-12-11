## MODIFIED Requirements

### Requirement: Runner load is sampled during the CI jest run
Each leg of the CI `frontend-jest` job SHALL sample runner CPU utilisation (including steal and iowait), load average
and memory (available memory and swap use) at a fixed interval of about one second for the duration of its jest step,
timestamped in epoch milliseconds, and the sampler SHALL terminate on its own after a bounded duration shorter than
the leg's timeout even if never stopped.

#### Scenario: Samples cover the test run
- **WHEN** a `frontend-jest` leg's jest step completes
- **THEN** that leg's load file contains samples whose timestamps span its jest run's start to end

### Requirement: Capture is uploaded as a bounded artifact
Each leg of the CI `frontend-jest` job SHALL upload its timing and load files as one artifact, named uniquely per
leg and run attempt, whether its jest step passed or failed, with an explicitly set retention period, and SHALL NOT
add any third-party action or change workflow permissions.

#### Scenario: Failing run
- **WHEN** a leg's jest step fails
- **THEN** that leg's artifact is still uploaded and contains the timing records of the tests that ran
