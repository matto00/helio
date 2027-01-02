## ADDED Requirements

### Requirement: The owner is told about a stuck deletion
When a deletion is not finished 24 hours after its request, the system SHALL send an email to the configured owner list that names the job, the step it stopped at, how long it has been waiting, the number of tries and the date 30 days after the request. One email SHALL list all deletions that one check finds due for a message. A deletion SHALL be named in at most one sent email per 24 hours, also with several server instances and after a restart. Neither the email nor a log line about it SHALL hold the user's id, email address, name or content. Sending SHALL NOT delay, stop or change a deletion or its retries.

#### Scenario: A deletion keeps failing
- **WHEN** a deletion has failed at a step on every try and 24 hours have passed since the request
- **THEN** the owner list gets one email with the job, that step, the waiting time, the tries and the date, and another one 24 hours later if the deletion is still not finished

#### Scenario: A deletion that hangs or kills its server
- **WHEN** a deletion never reported a failure and is not finished after 24 hours
- **THEN** the email names the step that was begun last

#### Scenario: Several stuck deletions
- **WHEN** one check finds two deletions due for a message
- **THEN** one email lists both

#### Scenario: Several server instances
- **WHEN** two instances look for the same stuck deletion at the same moment
- **THEN** one email is sent

#### Scenario: The email is refused or email is not set up
- **WHEN** the provider refuses the email, or no sender or no owner address is configured
- **THEN** an error that names the jobs is logged, the next try is about an hour later, and the deletion goes on being retried as before

#### Scenario: It is not known whether the email arrived
- **WHEN** the connection to the provider fails or the call ends unexpectedly
- **THEN** an error that names the jobs is logged, the next email about these deletions is sent 24 hours later, and the deletion goes on being retried as before

#### Scenario: A provider that never answers
- **WHEN** the email provider does not answer
- **THEN** the pass that started the email still claims and runs a deletion
