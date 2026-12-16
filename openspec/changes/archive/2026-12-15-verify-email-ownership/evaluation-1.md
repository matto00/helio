## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed commit `698dee9ab681aff35097eefda493c42d1386dcf7` against live base `b564d151748dfc544a2d449204c9c8ce9a9fe021`.

### Gates I ran myself

| Gate | Result |
| --- | --- |
| lint, format:check, typecheck, check:schemas, frontend build | all exit 0 |
| `npm test` | root 134 suites / 1377 tests; frontend 1244 suites / 12713 tests; all pass |
| backend, whole suite in 7 shards | 13161 succeeded, 0 failed, 16 canceled (pre-existing gated tests) |
| e2e `hel1715` (2 workers) | 15/15 |
| e2e `hel1574*`, `hel1585*` | 22/22 |

- The executor's single full-run failure (`V119OwnerFkMigrationSpec`) is fixed and passes.
- One of my shards printed nothing on the first attempt. I did not count it; I re-ran it split in two and both halves passed.
- No real email was sent. `HELIO_APP_URL` was never set.

### Phase 1: Spec Review — FAIL

Sound: owner rulings 1-4, the data model, lock order, single use, database-clock expiry, purpose scoping, PAT refusal,
the Google backfill, unchanged tiers, fixed-text mail, and links built only from `HELIO_APP_URL`.

Issues:
1. The banner does not name the address (spec: "SHALL show a banner naming the address"). CR1.
2. The verification page ignores the account's state after a refused link (design D10). CR2.
3. A missing `HELIO_APP_URL` logs no WARN (spec `production-deployment-docs`). CR3.
4. Design D2 (no default `toString` on a token holder) and D7 (required collaborator) are not followed. CR4, CR5.
5. Tasks 1.8, 3.4, 3.6 and 3.9 are ticked but not fully done. CR6, CR7, CR8.

### Phase 2: Code Review — FAIL

**Mutations (all restored; tree clean).** These survived together, 170/170 green across the EmailLink, EmailVerification,
GoogleSignIn, OAuth, BetaAccess and AuthService specs:
- logging the RAW TOKEN when the provider rejects or the outcome is unknown (AC5);
- dropping any provider result that arrives after the deadline (the D4 late-result rule);
- `markVerified = true` regardless of whether Google's email matches the stored one (D1).

These were killed by a matching test: both `FOR UPDATE` locks removed, purpose check removed, PAT check removed, welcome on a
returning Google sign-in, V160's GRANT removed, email-match check removed, expiry check removed. The NOBYPASSRLS proof is
real: it fails without V160's own GRANT.

Other issues: touch targets (CR9), red evidence (CR10), stale docs (CR11), unreadable wait (CR12).

### Phase 3: UI Review — FAIL

Probed at 390x844 and 1280x800, light and dark, against the real backend.

- `.app-body { flex-direction: column }` is safe. On `/home`, `/`, `/sources`, `/pipelines`, `/connectors`, `/chat` and
  `/settings`, `.app-content` has the same box and scroll height in row and column when no banner shows. With the banner
  the document does not scroll and nothing overflows sideways.
- `Referrer-Policy: no-referrer` is served for `/verify-email`.
- Console errors were only the expected 400/429 network lines.
- Fails: CR1, CR2, CR9.
- e2e honesty: the spec header openly says the `no_link`/`link_pending` and send states use routed answers, and the wire shapes
  are pinned by the seam spec. That is acceptable. The gap is coverage (CR8).

### Overall: FAIL

### Change Requests

1. **Name the address in the banner.** `EmailVerificationBanner.tsx` `COPY` says "your address". Show
   `currentUser.email` in all three states (D10: "check `<email>` for the link"); a mistyped address is the ticket's own
   motivation. Make long addresses wrap at 390 px. Assert the address in jest and e2e.

2. **Make `VerifyEmailPage` respect `emailVerification`.** Observed live in all four viewport/theme combinations:
   - a signed-in, already VERIFIED user who reopens their link sees "already been used" and a "Send a new link" button, which
     can only answer 409;
   - a signed-in user on an `unavailable` server gets the same button, which can only answer 503.
   D10 requires "Open Helio" for a verified user, and the banner's honest statement with no button for `unavailable`.
   Apply this in `ResendAction` and `MissingLink`. Add jest cases for signed-in unverified, verified and unavailable: every current
   page test is signed out, so the spec scenario "Expired link while signed in" has no test.

3. **WARN when `HELIO_APP_URL` is missing.** `AppOrigin.fromEnv` is deliberately silent when unset. The spec, `CLAUDE.md` and
   `docs/secrets-inventory.md` all promise one WARN naming the variable. Log it, and test the missing and invalid cases
   (there is no `AppOrigin.parse` test for path, query, user info, or http on a non-localhost host).

4. **Redact `EmailVerificationConfirmRequest.toString`** (`AuthProtocol.scala`). D2: "no case class holding it has a
   default `toString`". Follow `EmailConfig`, with a test.

5. **Remove the `NotTracked` defaults in production classes.** `UserResponseAssembler`, `MfaService` and `BetaAccessRoutes`
   default the collaborator, so a construction site can silently omit the field. D7 requires it to be mandatory. Fixtures can
   pass `NotTracked` explicitly.

6. **Close the three surviving-mutant gaps.**
   - Log-sink test: its title claims "and a failing sender", but the sender always accepts. Add Reject, Unknown, a failed
     Future, and a malformed body holding a token, and assert no raw token in log messages or throwables.
   - Late results: `RecordingEmailSender.Hold`/`release` exist but no spec uses them. Test that late acceptance supersedes older links
     and late rejection discards the token. Also confirm the link from a never-answered send (a spec scenario).
   - Google repair: a NULL Google account whose stored email differs from the verified profile email stays unverified.

7. **Fix tests and tasks that claim more than they do.**
   - `EmailVerificationConfirmRoutesSpec` "never make an allowlisted password account an owner": no allowlist is configured, so it
     cannot fail. Configure one or delete it (`EmailVerificationOwnerAndWelcomeSpec` is the real proof).
   - The same file's "expired link and a replaced link" tests only the expired one.
   - `EmailVerificationSendRoutesSpec` "say no_link once the only link has been used up by a rejection" never checks `no_link`.
   - Task 1.8 says `ExistenceNotLeakedRows` was updated; it was not. The route hand-rolls the PAT refusal instead of using the MFA
     session rule D4 names. Reuse it and register it, or correct the task with the reason.

8. **Cover the required UI state matrix.** The brief asks for banner, resend, verified, expired and already-used at 390 and 1280
   in light and dark. The e2e covers all four combinations only for the `unavailable` banner and the expired, invalid and
   missing pages. Add verified, already used, and banner resend (requested and refused). Use per-test users to stay under 120 requests/min.

9. **44px touch targets, DESIGN.md section 3 [mechanical].** The banner's Send and Dismiss buttons have a measured hit height of
   32px at 390 px with touch. Add the sized `::after` expander behind
   `@media (max-width: 768px), (pointer: coarse)`, keep expanded regions from overlapping, and guard it with `expectTapExpander()`.

10. **Commit real red evidence.** `evidence/red-backend-compile.txt` says "Verbatim tail ... last 60 lines", but it holds about 23
    output lines with paths shortened to `...`. The brief requires verbatim runner output. Regenerate it from `0dcb6bdfa` in a detached
    worktree, or label it as condensed. State the hook bypass on that commit in the PR body.

11. **Correct docs this change made false.**
    - `CLAUDE.md`: the `RESEND_API_KEY` row ("Required only for `POST /api/beta-access/request`", "degrades that one endpoint") and
      the `HELIO_EMAIL_FROM` row. Verification and welcome mail now need both.
    - `EmailProvider.fromEnv`'s WARN names only the beta endpoint.
    - `theme.colors.css` (about line 72) and `docs/contrast-audit.md` (about line 165) say no rendered instance puts `--app-error` on a
      warning tint. The banner's error note now does. Computed contrast over `--app-bg` passes (5.51 dark, 4.86 light), so only the text is
      wrong; or stop using that pairing.

12. **Readable wait.** The daily cap yields "Try again in 80000 seconds". Use minutes or hours above about 90 s (login lockout uses
    whole minutes), and do not say "sent recently" for the daily cap. Keep the fixture and seam spec in step.

### Non-blocking Suggestions
- `auth.email_verification.sent` is audited before the outcome is known, so a rejected send is recorded as sent.
- `sendWelcome` ignores a failed Future, and a synchronous throw there would turn a committed confirm into a 500.
- `updateReturningGoogleUser` writes back the `emailVerifiedAt` it read earlier, so it could overwrite a concurrent confirm with
  NULL. Update that column only when repairing.
- `files-modified.md` gives the same generic phrase for every file; one reason per file would help the next reader.

### Merge note
`origin/main` currently ends at V158, so V160 is free. If HEL-2043 merges V159 after V160 is deployed, Flyway (no `outOfOrder`) fails
at startup. Check order as well as uniqueness immediately before merge.
