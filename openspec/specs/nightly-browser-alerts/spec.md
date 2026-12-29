# nightly-browser-alerts Specification

## Purpose
Tells someone when the nightly browser checks fail, and gives a test that keeps failing and then passing a repair ticket of
its own.

## Requirements

### Requirement: A red night opens or updates one ticket
When a nightly run on the default branch fails, the workflow SHALL create one Linear ticket, or add at most one comment per
night to the open one. The text SHALL name the failed tests, the run, and the commits since the last green night, and SHALL
hold no log or error text. When jobs failed without naming a test, it SHALL say so. The ticket SHALL be a bug at Medium
priority, without a parent and without the `parked` label. A red run counts as already filed only by its own run link. With
no open ticket, one is created, also on the same date. An open ticket gets at most one comment per UTC date.

#### Scenario: First red night
- **WHEN** a nightly run fails and no nightly ticket is open
- **THEN** one ticket is created with the failed tests, a link to the run and the commits since the last green night

#### Scenario: Red again
- **WHEN** a later nightly run fails while that ticket is open
- **THEN** that ticket gets one comment for that night, and no new ticket is created

#### Scenario: Same run twice
- **WHEN** the ticket step runs a second time for the same run
- **THEN** nothing is added

#### Scenario: Another red run on the date of a closed ticket
- **WHEN** a run fails on the date of an earlier red run whose ticket is closed
- **THEN** a new ticket is created

#### Scenario: Ticket could not be filed on the red night
- **WHEN** Linear could not be reached on a red night and the next scheduled run skips the unchanged commit
- **THEN** that run files the ticket or comment for the earlier red run

#### Scenario: Details unreadable
- **WHEN** a nightly run fails and the records about it cannot be read
- **THEN** the ticket is still opened or updated, with the link to the run and a note that the details are missing

#### Scenario: A failure without a test name
- **WHEN** a browser job stops before any test reports a failure
- **THEN** the ticket is still opened and says which jobs failed without naming a test

### Requirement: A test that fails and then passes twice gets a repair ticket
The workflow SHALL count, over the last 14 days, the CI runs in which a browser test failed and the same job then passed on a
rerun of the same commit. A test counted in two or more runs SHALL get one repair ticket, unless an open ticket for that test
exists. The ticket SHALL link the runs and SHALL say that the repair must name the cause. Runs from before the test's last
closed repair ticket SHALL NOT count. When the records cannot be read completely, the job SHALL fail and say so.

#### Scenario: Second time within 14 days
- **WHEN** a test failed and then passed on a rerun in two CI runs within 14 days, and no open ticket names it
- **THEN** one repair ticket is opened with links to both runs

#### Scenario: Only once, or a real failure
- **WHEN** a test did so in one run only, or its job never passed on that commit
- **THEN** no repair ticket is opened

#### Scenario: Records incomplete
- **WHEN** a needed record cannot be read
- **THEN** the job is red and names what could not be read, and does not report that there are no such tests

### Requirement: The Linear key stays inside one trusted job
The key SHALL be available only to a job that runs on the default branch from the schedule or a manual start, and that job
SHALL run no test code. No key value, request header or reply body SHALL be printed. Test names and commit titles SHALL be
treated as untrusted text: bounded in length and never placed in a shell command.

#### Scenario: Pull request
- **WHEN** the workflow runs for a pull request or on another branch
- **THEN** the job that holds the key does not run

#### Scenario: Linear is down or refuses the key
- **WHEN** Linear cannot be reached, or refuses the key
- **THEN** the job fails after a bounded number of attempts and says which of the two happened, and a red night stays red
