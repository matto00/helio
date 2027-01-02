# HEL-562: A user can delete their account and everything they own

## Description

A signed-in user can delete their account, and after a deletion nothing they owned is left.

**Why:** Privacy rules give people a right to their data and to its removal. Helio has neither path today, and `DELETE FROM users` fails (`read from code`). It must be live before Twitch sign-in goes on for users (`docs/feature-flags.md`). The owner confirmed the behaviour below ("Yes, as proposed", 2026-12-31): sign-in is revoked at once, everything the user owns is deleted within 30 days, audit rows stay until they age out after 1 year and hold only the user id, and backups roll off 7 days after that.

## Scope of this change

The ticket was narrowed in Linear on 2027-01-01: HEL-562 is ACCOUNT DELETION only ("A user can delete their account and everything they own"); the data download is HEL-2349. Nothing may use a closing keyword (the driver sets the ticket), and nothing may say that the download exists. `docs/feature-flags.md` keeps saying that Twitch waits for both, deletion (HEL-562) and download (HEL-2349).

## Done when (this change)

- A signed-in user can delete their account after signing in again or confirming with their password, and a second factor where they use one.
- Sign-in, every session, every personal access token and every connected app stop working at once.
- Everything the user owns is deleted within 30 days (an upper limit; this change starts 10 minutes after the request). A deletion that stops half-way is picked up again and finishes.
- A test creates a user with at least one row in every table that refers to a user (a pipeline with several steps, an image, an assistant conversation file, an alert event and each kind of sign-in grant included), deletes the account, and finds no row with the user's id and no stored file left. The test fails when a later table with a user reference is not covered.
- Audit rows stay, and the deletion itself has one that holds only the user's id.
- New audit rows for failed sign-ins and lockouts no longer hold the typed email address (owner, 2027-01-01).
- The page says what is deleted, what is kept, that shared dashboards disappear for the people who use them, and that it cannot be undone.

## Must not

- Delete or change anything that another user owns. The owner's exceptions (2027-01-01): other users' panels and alerts that use the deleted person's results go too, and so does what others added inside that person's dashboards and pipelines. The page says so.
- Delete audit rows, or stored files other than through the existing deletion queue.
- Let a personal access token, or a request without the CSRF header, delete an account.
- Out of scope: ageing out audit rows (HEL-2021), scheduled retention, the data export.

## Rulings

1. Split as above (driver, then the ticket itself).
2. A panel on user A's dashboard that shows an Output of the deleted user's pipeline goes with that Output, as it does today when the pipeline is deleted. The page says so. The choice sits in ONE place in the code. OWNER, 2027-01-01 (relayed by the driver): "Delete them (Recommended)", as built: other users' panels and alerts that use the deleted person's results go, and the page says so before they confirm.
3. OWNER, 2027-01-01 (relayed by the driver, their choice word for word: "Stop storing, clear old (Recommended)"): new rows of `auth.login.failed` and `auth.lockout` no longer hold the typed address, in any field. Existing rows are not touched: HEL-2021 clears them, before launch. The audit table and its triggers stay unchanged. The page says that older records can hold the address, and does not promise when they go.

## Driver's checks for the plan

- A job that keeps failing is noticed well before 30 days: an error log that names the job and the step, without personal data.
- Nothing later needs what is blanked at the request: provider revoke, the folder of conversation files, the audit entry.
- A new account with the freed address gets nothing from the old one: invites, shares by address, lockout counters, Google sign-in links.
- The hand-over of Outputs and panels gives the other user no access to the deleted user's data or credentials.
- The placeholder source: what the other user sees in their source list, and what their next run does. It must not replace their saved rows with nothing.

## Agent notes (not binding)

`docs/user-reference-inventory.md` is the map; `V119OwnerFkMigrationSpec` compares it with the schema. 11 foreign keys to `users` are `NO ACTION`. Pipelines go before data sources (the V99 trigger; `pipeline_steps.parent_step_id` is `NO ACTION`). Row triggers queue the stored files; `StoredObjectDeletionService` drains the queue.

## Further answers of the owner, 2027-01-01 (relayed by the driver)

- The smaller choices: "Keep them all (Recommended)": last owner refused, address free at once, no email, what others added inside the person's dashboards and pipelines goes, form entries and uploads in others' data stay.
- The three sign-in tests named in `removed-tests.json`: "Yes, replace them (Recommended)", these three and no others.
