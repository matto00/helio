# HEL-2298: Tests: remove wasted time in self-tests and slow backend tests without losing a check

## Description


From the test audit (HEL-2297). Expected saving: about 14 runner minutes per CI run, plus time in every local commit.

- Credential-leak self-test, about 440 s. It runs itself twice more only to check how a skipped case is reported. Check that in another way. This is what HEL-2085 asks for; close that one with this ticket.
- Nine slow backend tests, about 285 s. Same checks, fewer repeats. The largest is the draft-preview memory test (218 s), which measures everything three times.
- Dev-data self-test, about 86 s. Its cases finish in 21 s, then a timer that nobody cancels keeps it alive.
- sbt hang self-test, about 45 s. Run it on main, and on a PR only when its files change.
- DatabaseConnectionTimeoutSpec checks its own copy of the 5-second limit. Make it read the real setting, so that removing the setting fails the test.
- 16 classes for finished migrations, about 36 s (owner approved, 2026-12-27). Read each body before deleting it. Move the row-level security test out of the V98 class first, and keep a check that the V148 email index exists. Keep any class that still guards live behaviour.

Comment, 2026-12-27: the commit hook runs the full Jest suite even when a commit only adds review reports under openspec/changes/. On HEL-2283 that happened four times, close to 10 minutes each. Skip Jest and the other code checks in the hook when no code changed, and prove with a test that any code file in the commit still triggers them.

Done when each change shows its time before and after, and for each shortened test a deliberate fault still turns it red.

origin_kind: followup, origin_ticket: HEL-2297

## Acceptance criteria

1. Credential-leak self-test runs its cases once. A skipped case in CI is still a hard failure that names the case; outside CI it is a named notice. The guard itself is unchanged.
2. The slow backend tests in design D3 run fewer repeats of the same checks; each is red on a deliberate fault.
3. The dev-data self-test ends when its cases end; the cause is fixed in the script, not hidden in the test.
4. The sbt hang self-test runs on every main push and on a PR only when its files change, or when the changed files can't be read.
5. DatabaseConnectionTimeoutSpec reads application.conf: deleting either `connectionTimeout` line turns it red.
6. Finished-migration classes that guard nothing live are removed after their bodies were read; live checks (V98 RLS, V148 email index, V117/V118 audit tables) are moved first. Classes about stored user data, sign-in, access or a security setting stay until the owner says yes to that class (design D6).
7. A commit whose files are all report files under openspec/changes/ skips the code checks in the hook and keeps the checks that read those files. Any other file that differs from HEAD, a rename out of that folder or a mixed commit runs everything; a test proves it.
8. A table gives, per item, seconds before, seconds after, and how the check was shown to still work.
