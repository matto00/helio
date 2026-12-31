# pipeline-run-guard Specification

## Purpose
Caps how many pipeline runs a single submitter can start per window, and how many real runs a
pipeline's OWNER can have in flight at once (an editor grantee's run counts against the owner's
budget, not the editor's), enforced globally across every backend instance and every trigger path
(manual, hook/external, scheduled, and any future automated trigger), so no single user or automated
trigger can exhaust compute.

## Requirements

### Requirement: Pipeline-run submission enforces a per-user rate limit
The system SHALL reject a pipeline-run submission (dry or real) with HTTP 429, a `Retry-After`
header, and a JSON `ErrorResponse` body when the submitting user has already submitted the
configured limit of runs within the current window, regardless of which backend instance or
trigger path (manual API, external hook, scheduled, or any future automated trigger) received the
submission, except a run started by a live schedule (see `live-pipeline-schedules`), which neither uses nor is limited by it.
Dry-run submissions count toward this rate limit identically to real-run submissions.

#### Scenario: Under-limit submission succeeds
- **WHEN** a user has submitted fewer runs than the configured per-window limit
- **THEN** the submission proceeds to execution

#### Scenario: Over-limit submission is rejected
- **WHEN** a user has already submitted the configured limit of runs within the current window
- **THEN** the system responds with status 429, a `Retry-After` header, and a JSON `ErrorResponse` body
- **AND** the pipeline is never executed for the rejected submission

#### Scenario: The rate limit holds across backend instances
- **WHEN** a user's submissions are handled by different backend instances within the same window
- **THEN** the combined count across all instances is what the limit is enforced against, not each instance's own count independently

#### Scenario: Windows are fixed and aligned to the epoch
- **WHEN** a user reached the configured limit in one window and submits again after the next epoch-aligned window boundary (a whole multiple of the configured window duration since the Unix epoch)
- **THEN** the submission counts against a fresh budget for the new window, even if only seconds have passed since the previous submission

#### Scenario: Live runs leave the budget alone
- **WHEN** an owner's live schedules start more runs in a window than the limit
- **THEN** none is rejected by the limit, and the owner can still submit the configured number of other runs in that window

### Requirement: The guard applies uniformly regardless of trigger source
The system SHALL apply both the rate limit and the concurrency cap identically whether a pipeline
run was submitted via the manual run-submission API, an external hook trigger, a scheduled
trigger, a dataset-write auto-run trigger, or any future automated trigger — no trigger path SHALL
be able to bypass either guard, with one exception: a run started by a live schedule is bounded by the limits of
`live-pipeline-schedules` instead. A dataset-write auto-run MAY be withheld BEFORE submission when a
read-only pre-check of the same in-flight count shows the owner already at the concurrency cap; that
withholding consumes no rate slot, is stricter than (never looser than) the guard, and leaves the
bound on created runs unchanged, because admission still happens only in the guarded submission path.

#### Scenario: A hook-triggered submission is subject to the same guards as a manual one
- **WHEN** an external hook trigger submits a run for a user already at their rate or concurrency limit
- **THEN** the submission is rejected exactly as a manual API submission would be

#### Scenario: A scheduled submission is subject to the same guards as a manual one
- **WHEN** a scheduled trigger fires a run for a user already at their rate or concurrency limit
- **THEN** the submission is rejected exactly as a manual API submission would be

#### Scenario: An auto-run submission is subject to the same guards as a manual one
- **WHEN** a dataset-write-triggered auto-run fires for a pipeline whose owner is already at their
  rate or concurrency limit, whether the debounce window collapsed a burst of writes into one fire
  or the burst was spread across multiple debounce windows (multiple individual fires)
- **THEN** each fire is rejected as a manual API submission would be, except that a fire that would
  hit the owner's concurrency cap may be withheld before submission by a read-only pre-check of the
  same count, consuming no rate slot; either way no run is created, and the total number of
  `pipeline_runs` rows created from the burst never exceeds the owner's configured budget

### Requirement: Limits are configurable via environment variable with conservative defaults
The system SHALL read the rate limit, its window duration, the concurrency cap, and the
concurrency rejection's advisory `Retry-After` value from environment variables, applying
documented conservative defaults when unset.

#### Scenario: Defaults apply when env vars are unset
- **WHEN** the pipeline-run guard's environment variables are not set
- **THEN** the system applies its documented default rate limit, window duration, concurrency cap, and advisory retry-after value

### Requirement: Pipeline-run submission enforces the pipeline owner's concurrency cap
The system SHALL reject a real (non-dry) pipeline-run submission with HTTP 429, a `Retry-After`
header, and a JSON `ErrorResponse` body when the pipeline's owner already has the configured
maximum number of real runs in flight (not yet completed or failed), counted across every
pipeline that owner owns, regardless of which backend instance or trigger path received the submission
and regardless of whether the submitter is the owner or an editor grantee of the pipeline. A real run
submitted by an editor grantee SHALL count toward, and be limited by, the pipeline owner's budget.
Runs started by a live schedule are neither counted nor limited by this cap; they have their own.
Dry-run submissions are NOT subject to this concurrency cap (see the pipeline-run-guard's design
documentation for why); they remain subject to the rate limit above.

#### Scenario: Under-cap submission succeeds
- **WHEN** a user has fewer than the configured maximum number of in-flight runs
- **THEN** the submission proceeds to execution

#### Scenario: Over-cap submission is rejected
- **WHEN** a user already has the configured maximum number of in-flight runs
- **THEN** the system responds with status 429, a `Retry-After` header, and a JSON `ErrorResponse` body
- **AND** the pipeline is never executed for the rejected submission

#### Scenario: Completing a run frees a concurrency slot
- **WHEN** one of a user's in-flight runs reaches a terminal state (succeeded, failed, or completed as a dry run)
- **THEN** that run no longer counts toward the user's concurrency cap, and a subsequent submission that would otherwise be rejected can succeed

#### Scenario: The concurrency cap holds across backend instances
- **WHEN** two submissions from the same user, that together would exceed the cap, are handled concurrently by different backend instances
- **THEN** at most the configured maximum number of them succeed — never more, regardless of instance

#### Scenario: A dry-run submission is not subject to the concurrency cap
- **WHEN** a user already has the configured maximum number of real runs in flight
- **THEN** a dry-run submission from that same user still proceeds to execution, unaffected by the concurrency cap

#### Scenario: An editor grantee's real run is rejected when the pipeline owner is at the cap
- **WHEN** a pipeline's owner already has the configured maximum number of real runs in flight
- **AND** an editor grantee submits a real run of that owner's pipeline
- **THEN** the system responds with status 429 and a `Retry-After` header, and the pipeline is never executed

#### Scenario: An editor grantee's in-flight real run occupies one of the owner's slots
- **WHEN** an editor grantee's real run of an owner's pipeline is in flight
- **THEN** it counts toward that owner's concurrency cap, so the owner can start at most one fewer real run until it completes
