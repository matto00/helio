# Statements about deleting an account, checked against the code

Every statement in the Settings section and dialog, the sign-in notice, the Privacy Policy and the Terms of Service about deleting an account: what goes, what stays, for how long, what signs out. Statements deletion does not touch are left out.

"True" means that the code named in the row does it. "Partly" means true with an exception that the text does not give. "Doubtful" means that the text can be read in a way that is not true.

Every row that is not plainly true carries an answer: **changed** (the owner approved a new text on 2027-01-01, and the row shows it), **owner decided** (the owner ruled on exactly this), or **left for a later revision** (nobody has ruled on it; the wording is in the list at the end).

Short names for the files:

- **Req** `backend/src/main/scala/com/helio/infrastructure/persistence/account/AccountDeletionRequestRepository.scala`
- **Shared**, **Owned**, **Jobs**, **Guard** the files `AccountSharedRowsRepository`, `AccountOwnedRowsRepository`, `AccountDeletionJobRepository`, `LiveAccountGuard` in the same folder
- **Steps**, **Runner**, **Confirm** `backend/src/main/scala/com/helio/services/account/AccountDeletionSteps.scala`, `AccountDeletionService.scala`, `AccountDeletionRequestService.scala`
- **Drain** `backend/src/main/scala/com/helio/services/sources/StoredObjectDeletionService.scala`; **Queue** `backend/src/main/scala/com/helio/infrastructure/persistence/sources/StoredObjectDeletionRepository.scala`
- **CoverageSpec**, **OtherUsersSpec**, **AccessSpec**, **UseSpec**, **JobSpec**, **RaceSpec** `backend/src/test/scala/com/helio/api/account/AccountDeletion{Coverage,OtherUsers,Access,CredentialUse,Job,Race}Spec.scala`
- **Consequences**, **Dialog**, **Hook** `frontend/src/features/settings/ui/DeleteAccountConsequences.tsx`, `DeleteAccountDialog.tsx`, `useAccountDeletion.ts`
- **Allowlist** `frontend/src/shared/session/sessionStorageAllowlist.ts`
- **V94** and so on: files in `backend/src/main/resources/db/migration`

## The table

| # | Where | Statement | True? | Code or spec that shows it | Remark |
| --- | --- | --- | --- | --- | --- |
| 1 | `DeleteAccountSection.tsx:17` | "Delete your account and everything in it." | True | Steps:44-74; CoverageSpec:42 | What was added to other people's things is not "in" the account. The dialog says so. |
| 2 | Dialog:61 | "Delete your account?" | True | Confirm:39 | |
| 3 | Dialog:88 | "Signed in as [address]" | True | Dialog:19 reads the signed-in user | |
| 4 | Consequences:6 | Deleted: "your dashboards" | True | Steps:54; Owned:22 | |
| 5 | Consequences:6 | Deleted: "pipelines" | True | Steps:55-58; V94 (`outputs.pipeline_id` cascades) | Saved rows, history and insights go with them. |
| 6 | Consequences:6 | Deleted: "sources" | True | Steps:59-60, 90-94 | |
| 7 | Consequences:6 | Deleted: "connectors" | True | Steps:61-62; Owned:79 | All stored credentials too. |
| 8 | Consequences:6 | Deleted: "files" | True | Steps:64-69, 84-94; Drain:84-91 | Files uploaded in other people's forms stay, and the dialog says so (row 27). A file is removed at the delete and looked for once more 24 hours later. Nothing to change. |
| 9 | Consequences:6 | Deleted: "conversations with the assistant" | True | Steps:67-71; Owned:106, 116; `agent_memory` cascades (V82) | The assistant's notes too. Cannot be shown from the code: what Anthropic keeps (row 60). |
| 10 | Consequences:6 | Deleted: "alerts" | True | Owned:84; V181 (inbox cascades) | Includes alerts the person set on other people's results. |
| 11 | Consequences:6 | Deleted: "settings" | True | Req:95-98 (blanked at once); `agent_preferences` cascades (V81) | |
| 12 | Consequences:6 | Deleted: "access tokens" | True | Req:75 | At the request, not in the background. |
| 13 | Consequences:6 | "This runs in the background" | True | Req:72; `PipelineSchedulerService.scala:215` | Starts 10 minutes after the request. |
| 14 | Consequences:6 | "and is finished within 30 days" | Doubtful | Runner:82-110, 124 | Normally minutes, and the second file pass a day later. The code retries without a limit and logs errors (Runner:73-78, 107), but nothing in it enforces 30 days. It is a promise that people keep. **Owner decided** (ticket.md, 2026-12-31). |
| 15 | Consequences:9 | "You are signed out everywhere at once." | True | Req:74; Guard:16-25; AccessSpec:69; RaceSpec:57 | Every new request is refused. A pipeline run or an assistant answer already under way is not stopped. An already open stream of one pipeline's run events (`PipelineRunStreamRoutes.scala`) does not check again. A page open elsewhere shows what it had loaded until its next request. |
| 16 | Consequences:10 | "Access tokens [...] stop working." | True | Req:75; AccessSpec:69 | |
| 17 | Consequences:10 | "connected apps [...] stop working" | True | Req:75 (`mcp_refresh_families` cascades, V147); UseSpec:32 | |
| 18 | Consequences:10 | "share links [...] stop working" | True | Req:80-81; RaceSpec:83; UseSpec:32 | |
| 19 | Consequences:10 | "webhook addresses stop working" | True | Req:78-79; UseSpec:32 | |
| 20 | Consequences:14 | "dashboards and pipelines you shared disappear for them" | True | Req:89-92 | At once: the sharing goes at the request. |
| 21 | Consequences:14 | "with everything others added or entered there" | True | V94, V98 cascades; design.md D11 | **Changed**: "or entered". Their own sources, used in the person's pipeline, stay in their account. |
| 22 | Consequences:14 | "and so do panels [...] of theirs that use results of your pipelines" | True | `OtherUsersPanels.scala:11`; V94 (`panels.output_id` cascades); OtherUsersSpec:128 | |
| 23 | Consequences:14 | "and alerts of theirs that use results of your pipelines" | True | V94 (`alert_rules.target_output_id` cascades); OtherUsersSpec:128 | |
| 24 | Consequences:14 | "Panels [...] you added to their dashboards [...] stay with them, without pictures you uploaded" | Partly | Shared:23-26; OtherUsersSpec:149-153; Steps:64-66, Drain:91 (the pictures) | **Changed**: the pictures. One rest: a form that saves into the person's own dataset stays but stops working (design.md D9a). **Left for a later revision.** |
| 25 | Consequences:14 | "and Outputs you added to their [...] pipelines stay with them" | True | Shared:28-29; OtherUsersSpec:151, 154 | |
| 26 | Consequences:14 | "except panels that show results of your pipelines" | True | OtherUsersSpec:90, 128 | |
| 27 | Consequences:14 | "What you entered or uploaded in their forms stays too." | True | `dataset_rows.submit_user_id` SET NULL (V149); Drain:86; OtherUsersSpec:151, 158 | The link to the person is cleared. |
| 28 | Consequences:14 | "Their pipelines lose the sources you added" | True | Shared:62-86; OtherUsersSpec:131-148 | They see a source called "Removed source". A join, union or lookup step keeps the id of the deleted source. |
| 29 | Consequences:14 | "and stop updating" | True | OtherUsersSpec:160-166 (every next run fails) | The whole pipeline stops, also where it has other sources. |
| 30 | Consequences:14 | "results they already saved stay with them" | True | OtherUsersSpec:164 | For as long as their own plan keeps results. |
| 31 | Consequences:14 | "without your files" | Partly | Drain:86-89; Queue:165-181; OtherUsersSpec:157 | Exception: an upsert step that copied a form entry into their own dataset holds its file, and that file stays (design.md D13, D16). Rare. **Left for a later revision.** |
| 32 | Consequences:18 | "the log of changes and sign-ins keeps its entries" | True | V91 (triggers refuse UPDATE, DELETE, TRUNCATE); CoverageSpec:70 | No end is given, as decided. |
| 33 | Consequences:18 | "They hold your user ID" | True | `AuditEventRepository`, V91 columns; `WorkspaceTeardownService.scala:55-62` | **Changed** (row 32): the log now has the name of what it is. Each entry also holds the action, the time, the id of the thing and of the token, counts and names of settings, no content; one action (`workspace.teardown`) keeps a tag the caller chose. |
| 34 | Consequences:18 | "older records of failed sign-ins can hold your email address" | True | `FailedSignIn.scala`; `AuthService.scala:191, 225`; `LoginThrottle.scala:50` (new rows hold none) | design.md D17. |
| 35 | Consequences:18 | "Your data leaves our backups 7 days after it is removed." | Cannot be shown from the code | None | **Changed**: the 7 days have a start now. No backup setting in the repository's code or docs that I found, and whether Cloud Storage keeps deleted files is not shown either. The 7 days are **owner decided** (ticket.md, 2026-12-31). |
| 36 | Consequences:22 | "If you connected Google Sheets [...], Helio asks them to end its access." | True | Steps:50, 77-82; `GoogleSheetsGrantService.scala:113-125` | **Changed**: only for a connected account. One call, if the stored token can be read. |
| 37 | Consequences:22 | "If you connected [...] Twitch, Helio asks them to end its access." | True | `TwitchGrantService.scala:94-103` | As row 36. |
| 38 | Consequences:22 | "If you sign in with Google, remove Helio in your Google account yourself." | True | No revoke call in `OAuthRoutes.scala`; Helio keeps no token of the sign-in | **Changed**: new sentence. That Google lists Helio there cannot be shown from the code. |
| 39 | Consequences:22 | "For other services that your connectors sign in to, end the access there yourself." | True | No revoke call in `services/oauth` or `ConnectorRepository.delete` | Helio's own copy is deleted (Owned:79). |
| 39a | Consequences:25-26 | "Want a copy of your data? Email support@helioapp.dev before you delete your account." | True | Req:65-99, Steps | **Changed**: new line. Right after the request the address no longer leads to the account. |
| 40 | Consequences:28 | "This cannot be undone." | True | Req:95-98; no route or action takes a request back | Already from the confirmation, not only once the job runs. |
| 41 | Dialog:112 | "To confirm it is you, sign in with Google again. Then come back here within 10 minutes." | True | Confirm:60, 108; AccessSpec:144 | The sign-in leads back to this section; the dialog has to be opened again. |
| 42 | Dialog:123, 136 | "Password"; "Code from your authenticator app, or a backup code" | True | Confirm:94-102; AccessSpec:134 | |
| 43 | Dialog:70, 79 | "Cancel"; "Delete my account" / "Deleting…" | True | Dialog:49-51 (cannot be closed while it runs) | |
| 44 | Dialog:102 | "Couldn't check what is needed to delete your account." | True | Hook:76-86 | |
| 45 | Hook:52, 54 | "That password or code is not right." / "That code is not right." / "That password is not right." | True | Confirm:83-87; AccessSpec:53 | Names only the fields shown. |
| 46 | Hook:15 | "This is the only owner account, so it cannot be deleted." | True | Req:28-31; AccessSpec:154 | |
| 47 | Hook:57-58 | "Too many sign-in attempts. Try again in N minutes." (the server's text) | True | `LoginThrottle.scala:37, 93-96`; AccessSpec:122 | Wrong confirmations count as sign-in attempts. |
| 48 | Hook:16 | "Your account was not deleted. Try again." | True | Hook:27-43, 95-104; AccessSpec:106 | **Changed**: shown only when Helio itself answered. A 502 or 504 comes from the hosting and gets the text of row 48a; Helio writes neither on this route (`AccountDeletionRoutes.scala`, Confirm:121-130, `ServiceResponse.scala:168`). |
| 48a | Hook:17 | "We could not confirm that your account was deleted. Try again." | True | Hook:28-33; `DeleteAccountSection.lostAnswer.test.tsx` | **Changed**: new text, for no answer from Helio. If the account is in fact gone, the page reads 401, signs the browser out and goes to the sign-in page, without the notice of row 49. |
| 49 | `LoginPage.tsx:86` | "Your account is deleted." | True | Req:95-98; AccessSpec:69 | Nobody can use it any more. The data follows (next row). |
| 50 | `LoginPage.tsx:86` | "Your data is being removed." | True | Req:72; Steps:44-74 | Starts within about 10 minutes. |
| 51 | `privacy.html:69` | "Effective December 8, 2026" | Doubtful | `privacy.html:355` | See row 79. **Owner decided**: the date stays. |
| 52 | `privacy.html:132` and 294 | "product events [...]": "90 days, after which only daily totals remain" | True | `ProductEventRepository.scala:180-198`; `ProductTelemetryConfig.scala:13` | The totals hold no user id (V113) and stay after a deletion. |
| 53 | `privacy.html:294` | "The sign-up and first-dashboard events are kept until your account is deleted." | True | V113:22 (cascade); CoverageSpec:42 | All events go with the account. Events waiting in a browser are in row 65. |
| 54 | `privacy.html:137` | "A log of changes made in your workspace [...]" | True | V91 | **Changed** in section 6 (row 70), which now calls it the "log of changes and sign-ins". |
| 55 | `privacy.html:140` | "Counts of failed sign-in attempts per email address" | True | Req:93; `LoginAttemptRepository.scala` (`cleanupStale`) | The count goes at the request. A later attempt with the address makes a new short-lived one. Held under a hash of the address. |
| 56 | `privacy.html:142` | Network address "held in our server's memory for about an hour at most" | True | `services/ratelimit/ClientIpLimits.scala` | Not changed by a deletion. |
| 57 | `privacy.html:146` and 297 | Request logs: "30 days" | Cannot be shown from the code | None | Setting of the hosting provider. They stay after a deletion until then, which section 6 covers. **Left for a later revision**: the owner can check the setting. |
| 58 | `privacy.html:150` and 297 | Security reports: "30 days" | Cannot be shown from the code | None | As row 57. **Left for a later revision.** |
| 59 | `privacy.html:159` | "If you email us, we keep the conversation." | True | `BetaAccessService.scala:97-103` | Section 6 now says so as well (row 75a). Mail is outside the database: no step deletes it. A request for beta access sends the address, name and user id to the owner's mailbox. |
| 60 | `privacy.html:214, 220` | Anthropic receives messages and data; Resend receives the address and the text | Cannot be shown from the code | No call to either provider in Steps | Nothing says what they keep after a deletion. **Left for a later revision.** |
| 61 | `privacy.html:245` | Connected agents "can read and change your workspace" | True | Req:75 | Ends with the deletion (row 17). |
| 62 | `privacy.html:250` | "Anyone with a share link you create can view that dashboard until you revoke it." | Partly | Req:80-81 | Also ends when the account is deleted (or the link expires). **Left for a later revision.** |
| 63 | `privacy.html:273-276` | Local storage holds "recently visited pages, unsaved drafts, [...] your number of unread alerts and when we last checked it, and a note that you are signed in" | True | `lastAlertStatus.ts`, `recentHistoryStore.ts`; Allowlist, second list | All of these are cleared in the browser used for the deletion (`signOutDeletedAccount.ts:9-15`). Another browser keeps them until Helio is opened there and the session is refused. |
| 64 | `privacy.html:273-276` | The list as a whole | Partly | `lastAlertStatus.ts` (`userId`); `warmStore.ts` (`helio-warm`) | Not listed: the alert note also holds the user ID, and the browser keeps copies of recently opened dashboards WITH their data (IndexedDB). Older than this change; the copies are cleared as in row 63. **Left for a later revision.** |
| 65 | `privacy.html:274` | "product events waiting to be sent" | True | Allowlist, first list (`helio.telemetry.queue.v1`) | NOT cleared by a deletion. What stays in the browser: unsent events, and three small flags or sizes whose names contain the user ID. None is ever sent for another user (`track.ts`, `flush`). That they stay is **left for a later revision**. |
| 66 | `privacy.html:288` | "Account and workspace data: while your account is open." | True | CoverageSpec:42 | Together with row 67. |
| 67 | `privacy.html:299` | "After you delete your account, we delete your data within 30 days" | Doubtful | As row 14 | A promise, not enforced by the code. **Owner decided** (row 14). |
| 68 | `privacy.html:299-300` | "and it leaves our backups 7 days after that" | Cannot be shown from the code | None | As row 35. **Owner decided.** |
| 69 | `privacy.html:300` | "Two things stay in Helio." | Partly | Rows 52, 57; design.md D16 | **Changed**: "in Helio", and the emails are named (row 75a). One rest: other people's own records also stay, namely undo records (which can hold the user ID), run messages, conversations and notes that name the person's things. **Left for a later revision.** |
| 70 | `privacy.html:300-301` | "Our log of changes and sign-ins keeps its entries: they hold your user ID" | True | As row 33 | **Changed**: the name of the log. |
| 71 | `privacy.html:301-302` | "older records of failed sign-ins can hold your email address" | True | As row 34 | |
| 72 | `privacy.html:302-303` | "What you added to other people's dashboards, pipelines and forms [...] stays with them" | Partly | As rows 24, 25, 27 | Pictures the person uploaded go, and so do alerts they set on other people's results (Owned:84). The dialog names the pictures (row 24). **Owner decided**: this sentence stays as approved. |
| 73 | `privacy.html:303` | "and results they saved from your sources, stays with them" | True | As row 30 | Files that those results point to go (row 31). |
| 74 | `privacy.html:303-304` | "except your sources themselves" | True | As row 28 | |
| 75 | `privacy.html:304` | "and panels that show results of your pipelines" | True | As row 26 | |
| 75a | `privacy.html:304-305` | "Emails you sent us stay in our mailbox." | True | As row 59 | **Changed**: new sentence. |
| 76 | `privacy.html:313-314` | "To delete your account, open Settings in the app and choose Delete account." | True | `SettingsPage.tsx`, `DeleteAccountSection.tsx:25` | Not for the only owner. No way is named for a person who cannot sign in any more; the old text named email. **Left for a later revision.** |
| 77 | `privacy.html:314-316` | "To get a copy of your data, email support@helioapp.dev before you delete your account and we'll send it within 30 days." | True | Req:65-99, Steps | **Changed**: "before you delete your account". Sending it is work by hand. |
| 78 | `privacy.html:347` | Children: "contact us and we'll delete it" | Cannot be shown from the code | Confirm:39 is the only way in | No tool lets the owner delete someone else's account; it would be work by hand. **Left for a later revision.** |
| 79 | `privacy.html:355` | "We'll update the date at the top when this policy changes" | Untrue with this change | `privacy.html:69` | Sections 5, 6 and 7 change, the date stays. **Owner decided.** |
| 80 | `terms.html:66` and 215 | "Effective December 8, 2026"; "We'll update the date at the top when these terms change" | Untrue with this change | `terms.html:66, 176` | As row 79, for one small change. **Owner decided.** |
| 81 | `terms.html:97` | "You give us permission to store [...] it only as needed to run Helio for you" | Doubtful | Shared:18-32; rows 24-30 | After a deletion Helio still stores what the person added to other people's things, and that is not "for you". **Left for a later revision.** |
| 82 | `terms.html:114` | Agents and access tokens "act with your permissions until you revoke them" | Partly | Req:75 | Also ends with the deletion. **Left for a later revision.** |
| 83 | `terms.html:114` | "A share link lets anyone who has it view that dashboard" | True | As row 18 | Until the deletion at the latest. |
| 84 | `terms.html:176` | "You can stop using Helio at any time and delete your account as described in the Privacy Policy." | True | As row 76; the link leads to section 7 | |
| 85 | `terms.html:180` | "reasonable notice so you can export your data" | Cannot be shown from the code | None | The app has no export of everything; the way is email (row 77). **Left for a later revision** (the download is HEL-2349). |

## What to change, with the smallest wording that would be true

Changed, as approved by the owner on 2027-01-01 (`texts.md` has the words): rows 21, 24, 32, 33, 35 to 38, 39a, 48, 48a, 54, 69, 70, 75a and 77.

Owner decided, no change: the 30 days (rows 14, 67), the 7 days of backups (rows 35, 68), the dates (rows 51, 79, 80), and the sentence on other people's things in the policy (row 72).

Left for a later revision, none of them decided by anyone yet:

1. **Row 81**, terms section 3. "only as needed to run Helio for you" -> "only as needed to run Helio for you and the people you share with".
2. **Rows 64, 65**, privacy section 5. After "product events waiting to be sent" add "copies of dashboards you opened recently". For the rest: "Some of these notes hold your user ID and stay in your browser until you clear it."
3. **Row 69**, privacy section 6, other people's own records. "[...] and results they saved from your sources, and their own records of that work, stay with them, except [...]".
4. **Rows 62, 82**. Privacy section 4: "until you revoke it or delete your account". Terms section 4: "until you revoke them or delete your account".
5. **Row 76**, privacy section 7. Add: "If you can't sign in, email support@helioapp.dev."
6. **Row 31**, dialog. Rare. "without your files" -> "without your files, unless they saved one in their own data".
7. **Row 24**, dialog. "without pictures you uploaded" -> "without pictures you uploaded; forms that save into your sources stop working".
8. **Rows 57, 58, 60, 78, 85**. Nothing the code can settle: what the hosting, Anthropic and Resend keep, deletion on a parent's request, and the word "export" in the terms.

For the owner to confirm, because the code cannot show it: 7 days of backups, including deleted files in Cloud Storage (rows 35, 68); 30 days of request logs (rows 57, 58); the 30 days of rows 14 and 67, which hold only if somebody reacts to the error log of a stuck job.
