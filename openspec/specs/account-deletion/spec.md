# account-deletion Specification

## Purpose
Lets a signed-in user delete their account: confirming it is them, ending all access at once, and removing everything they own in the background without touching what belongs to other users.

## Requirements

### Requirement: Only the signed-in user can request the deletion, after confirming
`POST /api/account/deletion` SHALL require a browser session with the CSRF header and SHALL refuse a personal access token with `403` before reading the body. An account with a password SHALL confirm with it. An account without one SHALL use a session that is at most 10 minutes old, otherwise the answer is `403` with code `RECENT_SIGN_IN_REQUIRED`. An account with a second factor SHALL also give a current or backup code. Failed confirmations SHALL count toward the existing sign-in lockout.

#### Scenario: Password account
- **WHEN** a signed-in user without a second factor sends the right password
- **THEN** the answer is `202` and the session cookie is removed

#### Scenario: Wrong proof
- **WHEN** the password or the code is wrong
- **THEN** the answer is `403` with code `CONFIRMATION_FAILED`, the user stays signed in, nothing is changed, the attempt counts toward the lockout, and the answer does not say which of the two was wrong

#### Scenario: The request fails on the server
- **WHEN** the proof was right and the request fails with a server error
- **THEN** nothing is changed and the attempt does not count toward the lockout

#### Scenario: Locked out
- **WHEN** the account has reached the sign-in lockout
- **THEN** the answer is `429` with `Retry-After`, also for the right password

#### Scenario: Google account with an old session
- **WHEN** a user without a password uses a session older than 10 minutes
- **THEN** the answer is `403` with `RECENT_SIGN_IN_REQUIRED`, and after signing in again the request succeeds

#### Scenario: Access token or missing CSRF header
- **WHEN** the request carries a personal access token, or a session cookie without the CSRF header
- **THEN** the answer is `403` and nothing is changed

### Requirement: The last owner account cannot be deleted
The system SHALL refuse the request with `409` and code `LAST_OWNER` when no other owner account would remain.

#### Scenario: Two owners at the same time
- **WHEN** the only two owners request their deletion at the same moment
- **THEN** exactly one request succeeds

### Requirement: All access ends with the request
When the request is answered with `202`, every session, personal access token, connected app, pending sign-in, email link, share link, webhook address and sharing grant of the account SHALL have stopped working, and no sign-in that was in progress SHALL produce a session. The email address SHALL be free for a new account that receives nothing of the old one.

#### Scenario: Old credentials
- **WHEN** the old password, a second session, a token or a connected app is used after the request
- **THEN** each is refused

#### Scenario: A sign-in in progress
- **WHEN** a Google sign-in had found the account before the request and finishes after it
- **THEN** no session is created for the account, also when a second factor is asked for in between, and the account's row gets none of its old values back

#### Scenario: A share link being made
- **WHEN** a request that makes a share link or a sharing grant was in progress and finishes after the deletion request
- **THEN** the link or grant is not created, also when another user is sharing something with the closing account

#### Scenario: Somebody else cannot block a deletion
- **WHEN** another person has registered any address they could derive from the user's id
- **THEN** the deletion request still succeeds

#### Scenario: Registering again
- **WHEN** someone registers with the same email address, or signs in with the same Google account
- **THEN** a new, empty account is created that is not locked out and sees nothing of the old one

### Requirement: Everything the user owns is deleted
A background job SHALL start within 15 minutes of the request and delete every row that belongs to the user, including saved pipeline rows, sharing grants and settings kept by old migrations, and SHALL remove stored files through the stored-object deletion queue only, also when another user's saved results name the file. Afterwards the user's id SHALL remain only in the audit log and in undo records of other users. Ids, names, values and files of what the user owned or wrote SHALL remain only in the audit log (ids) and in rows that another user owns: things handed over to them, references by id in their steps and panels, entries in their datasets with the files those entries name, results and run records of their pipelines, and their undo records, conversations, notes, alert rules and token scopes.

#### Scenario: A user with data in every table
- **WHEN** the deletion of a user with at least one row in every table that holds user data has finished and the queue is drained
- **THEN** the user's id, and the id, name or file key of anything they owned, is found only in the places the requirement names, and none of their stored files exist, except a file that an entry in another user's dataset names

#### Scenario: Another user's saved result names a file of the deleted user
- **WHEN** another user's pipeline had run on an image source of the deleted user and its saved rows name the image file
- **THEN** the file is deleted and the saved rows stay

#### Scenario: What the user entered in another user's form
- **WHEN** the deleted user had submitted a form with a file on another user's dashboard
- **THEN** the entry and its file stay in that user's dataset without the deleted user's id, and the file is deleted when that entry is deleted

#### Scenario: A run writes a file again
- **WHEN** a run that had started before the deletion stores a file again after it was deleted
- **THEN** the file is removed by a later pass

#### Scenario: A provider does not answer
- **WHEN** Google or Twitch does not answer the request to end Helio's access
- **THEN** the deletion goes on and finishes

### Requirement: A stopped deletion is finished later
The job SHALL be resumable at any point, SHALL be safe with several server instances, and SHALL be retried with growing pauses without a limit on attempts. A job that fails three times, or is older than 24 hours, SHALL be logged as an error that names the job and the step and holds no personal data.

#### Scenario: Stopped between any two steps
- **WHEN** the server stops after any step
- **THEN** another instance picks the job up after the lease has ended and finishes it

#### Scenario: Data that appears meanwhile
- **WHEN** a request that was in progress creates something for the user during the deletion
- **THEN** the user is not left half deleted: a later attempt removes it and finishes

### Requirement: Other users keep what is theirs
The deletion SHALL NOT delete or change what another user owns, with these named exceptions. A panel or Output that the deleted user made on another user's dashboard or pipeline SHALL be handed to that user. A pipeline of another user that reads a source of the deleted user SHALL keep its steps, Outputs, panels, alerts and saved rows, and its source SHALL be replaced with a placeholder owned by that user that holds nothing and cannot be read. A panel or alert rule of another user that shows or watches an Output of a pipeline of the deleted user SHALL go with that Output. What other users had added to the deleted user's own dashboards and pipelines SHALL go with them. References by id in another user's steps, form panels and image panels SHALL stay as they are.

#### Scenario: A panel made on someone else's dashboard
- **WHEN** the deleted user had added a text panel to another user's dashboard
- **THEN** the panel is still there and belongs to the dashboard's owner

#### Scenario: Another user's pipeline on the deleted user's source
- **WHEN** the deleted user, as an editor, had added a root on their own source to another user's pipeline, also when it is its only root
- **THEN** the pipeline, its steps, Outputs, panels and saved rows are unchanged, its source is a placeholder called "Removed source" that cannot be read and holds nothing of the deleted user, and its next run fails and leaves the saved rows as they were

#### Scenario: Another user's step uses the deleted source
- **WHEN** a join, union, lookup or upsert step in another user's pipeline named a source of the deleted user
- **THEN** the step is unchanged, the next run fails, and the saved rows stay as they were

### Requirement: The deletion is recorded in the audit log
The request and the completed deletion SHALL each write one audit entry that holds the user's id and no other personal data. The second SHALL be written in the same transaction that removes the account. Existing audit entries SHALL stay unchanged.

#### Scenario: Audit entries
- **WHEN** a deletion has finished
- **THEN** both entries exist with empty metadata, and every earlier entry of the user is unchanged

### Requirement: The settings page explains the deletion
The page SHALL say what is deleted, what is kept, that access ends at once, that shared dashboards and pipelines disappear for other people with what others added or entered there, that panels and alerts of others that use results of the user's pipelines go too, that pipelines of others lose the user's sources and stop updating while results they saved stay without the user's files, that access at Google for signing in, and at services a connector signs in to, has to be ended there by the user, that panels, Outputs and form entries the user made in other people's things stay there without pictures the user uploaded and except panels that show results of the user's pipelines, that a copy of the data has to be asked for before the deletion, that older records of failed sign-ins can hold the email address, and that it cannot be undone. It SHALL NOT state when entries of the log of changes and sign-ins are removed. When no answer to the request comes back, it SHALL NOT claim that the account was not deleted.

#### Scenario: Confirming on the page
- **WHEN** the user opens the dialog, gives the needed proof and confirms
- **THEN** they are signed out and the sign-in page says that the account is deleted and the data is being removed

### Requirement: The privacy policy describes account deletion truthfully
The public privacy policy SHALL say that a user deletes the account in Settings, SHALL say which records stay after a deletion, and SHALL NOT say that a download of the data exists in the app.

#### Scenario: Reading the policy
- **WHEN** someone reads how to delete their account
- **THEN** the page points to Settings, names email for a copy of the data before the deletion, and says that the log of changes and sign-ins and what was added to other people's things stay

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
