## Evaluation Report — EVAL_CYCLES=1 (evaluation-2.md)

Reviewed: `509e9fd4f48ee380d427af051c32b981b667591f` against `5de2b00ec` (`origin/main`, already merged in). I read all changes since `149385ca0`, the commit of evaluation 1, except the two merged tickets (HEL-517, HEL-2346), where I looked only at what touches account deletion.

### Phase 1: Spec Review — PASS

Issues: none.

- The five change requests of evaluation 1 are done, and so is the one I raised during this round (reason codes).
- The narrowed ticket is met: account deletion only, and no text says that the data download (HEL-2349) exists.
- The owner's answers are built as written: other users' panels and alerts on the deleted person's results go and the page says so; new rows of failed sign-ins and lockouts hold no address; existing audit rows are not touched.
- The spec deltas for `audit-mutation-instrumentation` and `auth-login-lockout` match what the code writes.

### Phase 2: Code Review — PASS

Issues: none.

Gates, all run by me on `509e9fd4f`, all exit 0 (logs in `.concertino/runs/HEL-562/gate-logs/` in the main checkout):

- `backend-test` (full `sbt testFull`): 1,665 suites, 17,688 passed, 0 failed, 35 canceled. By their titles the canceled ones are mostly measurements that run only on request; none is about account deletion. Log `backend-test-1798839957880-3785794.log`.
- `lint`, `format`, `build`: passed.
- `test`: 1,453 tests in the root run and 14,850 in the frontend run passed.
- `check-test-rules`: OK.

An earlier full run in this round, on `421ef6944`, was stopped on request because `main` had moved. It is not used as evidence.

The change requests of evaluation 1:

1. **Everything the other user owns is compared.** The table list and the links between tables are read from the schema, the staying user has a row in every user table, and the test fails if one is empty. It goes red when one owner condition is removed (red-14).
2. **`SIGN_IN_INTERRUPTED`** has a shared fixture. The real callback route writes it in `AuthErrorSeamSpec`, and the sign-in page reads it in `authErrors.seam.test.tsx`.
3. **The page text** names alerts, says that saved results stay without the user's files, and says what to do about other services.
4. **No placeholder without a root**: checked after the locks. The test covers a second attempt and an owner who removed the root (red-15).
5. **The comment** in `PipelineSchedulerService` is corrected.

Judged as asked:

- **Hung jobs.** A job that has not renewed its lease no longer counts toward the three places, and the job that has waited longest is claimed first. The test holds three jobs for good and a fourth one finishes; it failed before the change (red-13).
- **Connector completion link.** It uses the same guard as the other writers, and has a race test that failed before the change (red-13).
- **D17, no address.** The only writers of the two kinds of row take a fixed reason and, where the code already has it, the account id. The specs check every column of the stored rows for the address, its two parts and its plain hash.
- **D17, timing and lookups.** The unknown, Google-only and wrong-password paths do the same lookups and the same one password check as before. Only the content of the row changed.
- **D17, lockout.** It still counts `login_attempts` and starts at the fifth failure; that code path is unchanged.
- **Reason codes.** A right password without a session is recorded as `not_completed`, and a wrong second-factor code as `wrong_code`. Both were shown red first (red-20).
- **The three replaced sign-in tests.** Each replacement is at least as strong: exact number of rows, exact reason and account, no other metadata key, and no address in any column. They fail when the audit write is taken out (red-19). The owner has approved exactly these three.
- **`alert_inbox_entries`.** The coverage test named the new table by itself after the merge (red-16). Entries go with the alert and with the user, and the staying user's own entry stays.

### Phase 3: UI Review — PASS

Servers ran on 5994/8901 with `helio_hel562` and were stopped afterwards. Everything outside this machine was blocked in the browser, so the screenshots use fallback fonts and line breaks may differ slightly.

- **Longer texts**, both themes, 1280 and 390 px, checked on `421ef6944`: the dialog fits without sideways scrolling, and the password field and both buttons can be reached. No file under `frontend/src` has changed since.
- **Wrong password, then the right one:** the message appears in view, the second try deletes the account, the notice shows and `/api/auth/me` answers 401. A second Enter while the first answer is still out is ignored, and the typed password stays, so pressing Enter again works. That explains a time-out I had seen in an earlier script.
- **Google sign-in, as far as it goes locally:** the button starts the sign-in at the real server, which answers with a consent address with PKCE and sets the binding cookie. I answered that address inside the browser. The page then sent the callback with the same state, came back to the section, in view, and the account could be deleted. No request went to Google.
- **Not tested in the running app:** the server's exchange with Google's token address. There is no setting to point it elsewhere. I answered the callback myself and set the session's time by hand. Existing backend specs cover the exchange with a replaced address.
- **Failed sign-ins over HTTP:** six tries each for a known and an unknown address gave five times 401 and then 429 in both cases. They left 12 rows, and none holds an address, a part of one or its plain hash.
- **Two-user deletion over HTTP with the real job**, repeated on `421ef6944` with the alert inbox: the staying user's rows changed only in what D3, D8 and D9 name, plus one queue row that I put down to the normal file clean-up. Their inbox entry stayed and the deleted user's went.
- No server error and no page error in these runs. The one console error of the page itself is the browser's own line for the 403 after a wrong password.

### Overall: PASS

### Change Requests

None.

### Non-blocking Suggestions

- `StoredObjectDeletionService.process` prints the storage key when a delete fails, and a transcript key holds the user id. This is older than this change, but it can now happen for deleted accounts.

### Fixtures

Accounts at `example.test` in `helio_hel562`, recorded with `fixtures.sh` as `created user`. Still to be removed by teardown, or by their own pending deletion job when a server next runs: the accounts of this round's page runs, and `3ade4bf8-af9a-4e05-895d-d59895921fa4`, which owns the rows seeded for the two-user check. Probe files are in `.concertino/scratch/HEL-562/eval2/` in the main checkout.
