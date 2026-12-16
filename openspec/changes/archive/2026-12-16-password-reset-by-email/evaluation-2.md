## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed `d6cc0fa525264c1be5b3f19c41e443235a0127d4` (diff from cycle 1: `320cc8633..HEAD`). origin/main has not moved from
`a0e7e124d`.

All eight cycle 1 change requests are resolved, and so are three of the suggestions.

### Change requests from cycle 1

| CR | Result | How checked |
| --- | --- | --- |
| 1 Success page text | fixed | signed-out text read in the running page; the "different account" text read in code and asserted in jest |
| 2 Sent page limits | fixed | running page: "after a minute, up to three times an hour. The newest link keeps working." |
| 3 Empty submit | fixed | running page: "Enter your email address."; jest asserts `alert`, `aria-invalid` and the description |
| 4 `deleteChallenge` | removed | diff; backend compiles and passes |
| 5 Named mutations | recorded | three raw red runs read: CSRF 202 not 403; same-log test fails on the branch line; secrets test fails on the logged address |
| 6 Design D1/D10 | corrected | matches `HttpResendEmailSender` and `EmailLinkSending` |
| 7 Frontend red evidence | replaced | 183 lines of runner output, 7 suites failed |
| 8 Schema file name | corrected | the file exists |

The same-log test now compares every line for all four kinds of account under three failing senders, so it can no longer
pass on nothing.

### Gates

| Gate | Result |
| --- | --- |
| Backend: auth, API tree, http, protocols, email and the smaller route packages | 170 suites, 1684 passed, 0 failed, 1 canceled (the opt-in login timing measurement) |
| jest, root + frontend | 1377 + 12862 passed |
| lint, typecheck, format:check, frontend build | clean |
| scala-quality, schemas, openspec, spec-structure, e2e-types, e2e-user-cleanup, tokens, no-credential-leak, repo-integrity, test-temp-dir-hygiene | exit 0 |
| e2e `hel1716` + `hel1715` | 38 passed |

- I did not repeat the full backend suite: all 1173 suites passed in cycle 1, and the production change since then is one
  removed method, one unreachable branch and one comment. It must run again after the last merge from main.
- My page probe first timed out on page load, around the network outage. I re-ran it waiting for `domcontentloaded`, and it passed.
- The backend reported `{"available":false}` before the pages were tested, so no mail could be sent.

### Phase 1: Spec Review — PASS
Issues: none. Task 3.6 (full gates) is rightly still open until the final merge.

### Phase 2: Code Review — PASS
Issues: none.

### Phase 3: UI Review — PASS
Issues: none.

### Overall: PASS

### Non-blocking Suggestions
- `evidence/red-mutations-timing.txt` and `red-mutations-guards.txt` from cycle 1 are still filtered result lines, and say
  so. I did not ask for raw runs; the owner's raw-output rule speaks of the red run.
- On `/forgot-password`, submitting an empty field after a server error shows both messages until the next request.

### Before delivery
- Re-check that V161 is free on origin/main, after the last merge.
- For the owner: access tokens and MCP connections survive a reset (design D6).
