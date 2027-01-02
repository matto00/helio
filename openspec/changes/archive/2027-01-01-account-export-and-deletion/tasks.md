# Tasks

## Standing Constraints

- [C1] Every proof about row level security uses the production shape: the schema migrated by a NOSUPERUSER NOBYPASSRLS owner, the app pool as that role, the privileged pool as `helio_privileged`. A superuser run proves nothing.
- [C2] Deletion is tried only in embedded test databases and in the lane database `helio_hel562`, never on `helio` or production.
- [C3] No text, commit, doc or PR line says that HEL-562 or the data export is complete. The audit table, its triggers and its existing rows stay unchanged.

Each group: tests first; the red run is saved whole by the runner as `evidence/red-<n>.txt` and committed before the code. A guard that is green from the start is shown failing by a deliberate fault.

### Backend

- [x] 1.1 V182 (D2), `RlsPolicyGuardSpec` and the dev-data teardown self-test seed if they ask for it, `docs/user-reference-inventory.md` foreign-key row
- [x] 1.2 Request transaction (D3) in its own repository: revocations, blanking, job row, audit event, last owner
- [x] 1.3 The one guard helper and its six writers, and the conditional Google update (D4)
- [x] 1.4 Confirmation service (D6): password through the throttle, recent sign-in, second factor, answers and codes
- [x] 1.5 `GET` and `POST /api/account/deletion`, mounted small in `ApiRoutesTree`; formatters, JSON schemas, cookie removal, API contract skill
- [x] 2.1 Job repository (claim, lease, renew, fail, backoff) and `AccountDeletionService` with the step list (D7, D12), on the tick, first due 10 minutes after the request
- [x] 2.2 `owner_gone` in the queue and the drain (D13)
- [x] 2.2a Steps `hand-over` (D8), `old-settings` and the placeholder source (D9) on the privileged pool
- [x] 2.3 Steps `providers`, `schedules`, `dashboards`, `pipelines`, `sources`, `connectors`, `rest` through the existing repositories as the user; `OtherUsersPanels` (D11)
- [x] 2.4 Last transaction (D10)

### Frontend

- [x] 3.1 Service, types and state for the two routes; sign-out of the client after `202`
- [x] 3.2 "Delete account" section and dialog (D14) with the texts of `texts.md`; the Google round trip back to the section; the notice on the sign-in page
- [x] 3.3 Settings README

### Tests

- [x] 4.1 `AccountDeletionCoverageSpec` (D15), with the mutation: an extra table with a user reference makes it fail by name (the before/after runs and dump are in `AccountDeletionOtherUsersSpec`)
- [x] 4.2 Access specs: each credential kind refused after the request; registering again; every race of D4 (sessions, Google with a second factor, the Google update, share link, grant from either side, email link); two owners at once; token, missing CSRF header, lockout, second factor, old session, over-long password
- [x] 4.3 Job specs: a stop after every step and a second instance finishing; two instances at once; lost lease; data created meanwhile; a provider that hangs; a file written again after the delete; a transcript without a row; a job that dies with its process is counted; the log lines hold no user id, address or name
- [x] 4.4 Other users: both directions of sharing, hand-over, roots added THROUGH THE API by an editor, with one and two roots and lanes of one and of several steps; join, union, lookup and upsert references, form and image panels; a form entry with a file; an image source whose file another user's saved rows name; a run against the placeholder fails and keeps the saved rows; removing an owner predicate turns a test red, with a pipeline and a source that A had shared with the deleted user among the seeds
- [x] 4.5 Jest: every text, field and error of the dialog, the blocked state, the sign-out and the notice. No browser test: each fault shows in jest or a backend spec

### After the owner's answers (2027-01-01)

- [x] 6.1 Merge `origin/main` (HEL-517): `alert_inbox_entries` goes with the alert and the user, proved in the deletion specs; lane database made again
- [x] 6.2 D17: no address in new `auth.login.failed` and `auth.lockout` rows, red first; page text, inventory

### After final review 1

- [x] 7.1 Random replacement address; the throttle charge given back on a server failure; red first
- [x] 7.2 The corrected sentence in the dialog; the privacy policy (wording in `texts.md`, shown to the owner before the push)
- [x] 7.3 The failed file deletion logs the queue id, not the key; room for the error line

### After the statement check

- [x] 8.1 The approved texts of `texts.md` in the dialog and the policy; the answer that never came has its own text; `evidence/statements.md` brought up to date

### Final

- [x] 5.1 `docs/user-reference-inventory.md` (what account deletion does, the list of D16, and the correction of D9), `docs/feature-flags.md` (Twitch still waits for deletion AND export), service and persistence READMEs
- [x] 5.2 Try it in the running app on the lane database, as a password account and with a second factor; look at section, dialog and notice in both themes at 1280 and 390 px
- [x] 5.3 Files over about 400 lines split; lint, types, format, schema drift, OpenSpec, test rules
- [x] 5.4 Merge `origin/main`; the coverage test covers any new table; one full backend suite through the shared lock
