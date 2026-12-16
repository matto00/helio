## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `8bc65dea07e9adf31a74cce61eec769e5a2b1362` against base `b2e69a26ed0d3fd008f9602a514364af420b568a`.

The product code is ready. Eleven of the twelve cycle 1 change requests are fixed and confirmed. CR10 (verbatim red
evidence) is not, and one behaviour added in this cycle has no test. Both fixes are small.

### Phase 1: Spec Review — FAIL

| CR | Result | How it was checked |
| --- | --- | --- |
| 1 address in the banner | fixed | code; jest for all three states; e2e with a long address, no horizontal overflow at 390 and 1280 |
| 2 verify page follows the account state | fixed | jest; live probe: unavailable shows a reason and no button, verified shows Open Helio |
| 3 WARN when `HELIO_APP_URL` is missing | fixed | `AppOriginSpec` covers missing, blank, invalid and valid values |
| 4 redacted `toString` | fixed | code and test |
| 5 no silent `NotTracked` default | fixed in the three named classes | see the first suggestion about `AuthService` |
| 6 three surviving mutants | fixed | all three re-applied together: 4 tests went red, covering each mutant |
| 7 overclaiming tests and task 1.8 | fixed | replaced-link and `no_link` tests now do what they say; task 1.8 gives its reason |
| 8 UI state matrix | fixed | e2e at both widths and themes; 4 screenshots viewed |
| 9 44px touch targets | fixed | measured live: 44 px hit height at 390 for both buttons |
| 10 verbatim red evidence | **not fixed** | Change Request 1 |
| 11 documentation | fixed | diff |
| 12 readable wait | fixed | route test, `send-daily-cap.json` through the seam spec, screenshot |

### Phase 2: Code Review — FAIL
Issues: Change Request 2 (untested audit rule). No regression found in the fixes or the merge.

Gates, run by me at this HEAD:
- lint, format:check, typecheck, check:schemas, frontend build: exit 0.
- check:openspec, scala-quality, tokens, migration-versions, e2e-types, e2e-user-cleanup, e2e-evidence-paths,
  no-credential-leak, deploy-env-no-emails, test-temp-dir-hygiene, spec-structure, repo-integrity, jest-shards: exit 0.
  `openspec validate --strict`: valid.
- `npm test`: root 134 suites / 1377 tests, frontend 1246 / 12726, all pass.
- Backend in 7 shards: 13176 pass, 0 fail, 16 canceled (also 16 in cycle 1).

New mutants, applied together in one run, 113/113 stayed green:
- A rejected send writes the `auth.email_verification.sent` audit event. Change Request 2.
- The still-NULL filter removed from the Google repair write in `UserRepository`. Suggestion 2.

### Phase 3: UI Review — PASS
- e2e `hel1715*`, `hel1574*`, `hel1585*`: 47/47.
- Live probe at 390 and 1280 in both themes: no document scroll or overflow on the shell pages checked; expired, verified
  and used page states correct. The console held only two resource-load errors, a 429 (the probe routes a 429 resend answer)
  and a 400 (the probe confirms refused links).
- 1100 and 768 were not checked separately.
- The resend answers were routed in the browser, because the e2e backend cannot send mail. No mail was sent.

### Overall: FAIL

### Change Requests
1. **`evidence/red-backend-compile.txt` is still condensed, and its header is wrong.** The driver brief (owner rule,
   2026-12-14) asks for the raw runner output, "not a condensed summary". Line 8 says "Nothing else was edited", but:
   - line 19 replaces the warnings for `build.sbt` 248-256 with a sentence;
   - line 53 replaces 16 stack-frame lines with a sentence;
   - paths are rewritten to `<worktree>` (lines 12-13);
   - line 21 is the harness marker for 16514 missing characters, which include the first test-compile errors.

   Re-run the same command in a detached worktree of `0dcb6bdfa` and commit the complete output. If one tool result cuts it,
   save the run's output to a file in the lane's scratch directory, read it in parts, and write it out in full. State any
   path or colour-code normalisation in the header. Remove the detached worktree afterwards. If a complete capture is really
   not possible, escalate instead of committing a partial file described as unedited.
2. **Test the audit rule added in this cycle.** `EmailVerificationService.deliver` now audits `auth.email_verification.sent`
   on accept and on an unknown outcome, and never on a rejection; task 1.8 and the method comment both state this. No backend
   test mentions the event, and auditing a rejected send leaves the suite green. Add a test with a real `AuditService`:
   one event after an accepted send, one after an unknown outcome, none after a rejection. Cover `auth.email_verified` on
   confirm in the same test.

### Non-blocking Suggestions
- `AuthService.scala:108` still falls back to `NotTracked` through `emailVerification.getOrElse(...)`, so a caller that forgets
  the collaborator silently drops the field. Production wiring passes it.
- `UserRepository.updateReturningGoogleUser`: the still-NULL filter is untested. The race test passes `markVerified = false`,
  so it never enters the repair branch. Without the filter only the timestamp would change.
- `TooSoon.message`: a daily-cap wait with 90 s or less left still reads "was sent recently", although the comment says only
  the 60 s gap does.
- Merge order: V159 belongs to HEL-2043. If V160 deploys first, Flyway (no `outOfOrder`) fails at startup when V159 arrives.
  Check order as well as uniqueness right before merge.
