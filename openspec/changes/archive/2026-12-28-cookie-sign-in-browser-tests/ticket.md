# HEL-2300: Browser tests: try signing test users in with a cookie instead of the form

## Description
Priority: Medium. Labels: Follow-up. State: Backlog -> In Progress.

Owner approved a trial, 2026-12-27, after the test audit (HEL-2297). About 1,350 browser tests create a user and sign in through the form. A cookie could save about 23 runner minutes per CI run (estimate, range 17 to 34).

1. **Trial:** change one group of tests and measure the real saving. Report it before going on.
2. **Tests that go to a blank page after signing in**, about 14 min.
3. **The rest, file by file.** Some rely on what the form leaves behind: a marker in the browser, audit rows, or an open app page.

**Rules**

* The sign-in, sign-up, session and sign-out tests keep using the form.
* The cookie comes from the real sign-in API. No shortcut that skips authentication is added to the backend.

**Done when** the measured saving is written down and the changed tests pass on several CI runs. Stop after step 1 if it saves less than 5 minutes.

origin_kind: followup
origin_ticket: HEL-2297
