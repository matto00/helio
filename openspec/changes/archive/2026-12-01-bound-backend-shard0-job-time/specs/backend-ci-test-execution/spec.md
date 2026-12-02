## ADDED Requirements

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
