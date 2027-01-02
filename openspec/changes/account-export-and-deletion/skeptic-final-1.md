## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed: `509e9fd4f48ee380d427af051c32b981b667591f` against `5de2b00ec` (live `origin/main`; its newest migration is V181, so V182 is free).

The deletion itself is well built. I refute for one defect that lets another person stop a deletion for good, and for two public texts that are not true once this ships. All three fixes are small.

### What I verified (with evidence)

**Gates.** I ran `lint` and `format` again with `--fresh`: both passed. For `test`, `build` and `backend-test` I read the stored logs for this code, as instructed: exit 0 each. The backend log has 1,665 suites and 17,688 passed tests, 0 failed, 35 canceled, and all eight `AccountDeletion*Spec` suites are in it.

**Acceptance criteria**

- **Delete after confirming.** Works in my live runs (202), except in the case of change request 1. Token, missing CSRF header, old session and second factor: read in `AccountDeletionRoutes`, `AccountDeletionRequestService` and `AccountDeletionAccessSpec`.
- **Access ends at once.** I read every writer of a session, challenge, token, app family, webhook token, signing secret, share link, grant, completion link and email link. Each one takes the user row's lock and then checks a live session, the password hash or `LiveAccountGuard`. The shared run stream checks its credential again while open. In four live runs with sign-ins, tokens, dashboards and sources created around the request, no session or token was left after the 202. Most of those writes had ended before the commit, so the proof of the exact overlap is `AccountDeletionRaceSpec`, not this probe.
- **Finishes later.** Lease, retries and logging read in the service and the job repository. In the same four runs the 12 dashboards created meanwhile were found and the job finished (I had set `not_before` of my own jobs to now).
- **Coverage test.** Every public table must be seeded or be in a short list with a reason. It named `alert_inbox_entries` by itself after a merge (`evidence/red-16.txt`).
- **RLS proofs.** The harness migrates as a NOSUPERUSER NOBYPASSRLS owner, uses that role for the app pool and `helio_privileged` for the privileged pool, and adds no blanket grant.
- **Other users' rows.** The comparison covers every table that holds user data and allows only the named differences. The statements of the request name the user id in each predicate. The source delete refuses while any root is left.
- **Audit.** The writers of `auth.login.failed` and `auth.lockout` take a fixed reason and the account id only. Both deletion entries have empty metadata.
- **Migration.** Additive, one short lock on `users`. An older revision ignores the new columns and does not run the job; it finds no address, hash or Google id.

**Dialog in the running app.** I looked at section, dialog top and dialog bottom for a password account and a Google account, in both themes at 1280 and 390 px. No sideways overflow, readable in both themes, same button and modal styles as the rest of Settings. Wrong password, right password and the notice on the sign-in page work. Requests to other hosts were blocked, so the fonts are fallbacks. The design passes.

### Verdict: REFUTE

### Change Requests

1. **Anyone who knows a user's id can stop that user from ever deleting the account.**
   `AccountDeletionRequestRepository.close` sets `email = 'deleted-<user id>@deleted.invalid'`, and `users.email` is unique. Registration accepts that address (`RequestValidation.EmailRegex`), and collaborators know each other's ids because the share dialogs ask for them.
   Reproduced on `helio_hel562`: I registered a second account with `deleted-<victim id>@deleted.invalid` (accepted). The victim then confirmed with the right password and got `500` five times, then `429`. No job was created. A sign-in with the right password was refused with `429` as well, because a failure on the server keeps the charge of the attempt.
   Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-562/evidence/.concertino/scratch/HEL-562/skeptic1/probe.log` and `probe.cjs` beside it.
   Needed:
   - Make the replacement address impossible to guess in advance, for example with a fresh random UUID in it. Correct D3.5 in `design.md` and the two specs that expect the old form (`AccountDeletionAccessSpec`, `AccountDeletionRaceSpec`).
   - Give the charge back when `repo.request` fails with an exception (`AccountDeletionRequestService.submit`). The page says "Try again", and five such tries after a correct password must not lock the person out.
   - Tests, red first: the address `deleted-<id>@deleted.invalid` is already taken and the deletion still answers 202; a failing `request` leaves the failure count as it was.

2. **One sentence in the dialog is not true of the code.**
   "Panels and Outputs you added to their dashboards and pipelines, and what you entered or uploaded in their forms, stay with them." A panel the user added to someone else's dashboard that shows a result of their OWN pipeline does not stay. It is handed over and then removed with the Output. Reproduced through the API: of two panels an editor had added to another user's dashboard, the text panel stayed and the panel on the editor's own Output was gone (same log, "panels before" and "panels after"). It is a likely reason for an editor to add a panel, and the sentence reads as a promise.
   Needed: say the exception in that sentence, for example "Panels you added to their dashboards stay, unless they show results of your pipelines". Change `DeleteAccountConsequences.tsx`, `texts.md`, the page requirement in `specs/account-deletion/spec.md` and the jest text check together.

3. **The public privacy policy contradicts the feature.**
   `frontend/privacy.html`, section 7, says: "To delete your account or get a copy of your data, email support@helioapp.dev and we'll do it within 30 days. Self-service deletion and export are coming." After this ships, self-service deletion is there, in Settings. Section 6 says "After you delete your account, we delete your data within 30 days" and does not say that the security log stays, which the dialog does say.
   Needed: a minimal correction of both places. Say where the deletion is in the app. Keep the copy of the data by email, with nothing that says a download exists. Say that the security log keeps entries with the user id and that older entries of failed sign-ins can hold the address, with no date. Update the date at the top if the page's own rule asks for it. This is the owner's public legal text, so show them the exact wording before the push.

### Non-blocking notes

- `StoredObjectDeletionService.process` logs the storage key when a file delete fails, and a transcript key holds the user id. Older code, but it now also runs for deleted accounts. Logging the queue id instead would be a one-line change.
- After a wrong password at 1280 px the error banner sits directly on the footer line, because it is scrolled only just into view. A small `scroll-margin-bottom` would fix it.
- Not tested by me: the exchange with Google's token address, and anything in production.

### Fixtures

All my accounts are at `example.test`, except the one at `deleted-<victim id>@deleted.invalid` from change request 1. Each was recorded with `fixtures.sh` as `created user helio_hel562/<uuid>`. Five were removed by their own deletion jobs. Five are left: the blocked account and the account that blocks it, the staying user of the panel check, and two accounts of the page check, one of which has a deletion job pending.
