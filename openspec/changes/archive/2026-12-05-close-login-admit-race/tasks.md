## Standing Constraints

- [C1] HEL-499 owner rulings are binding: no observable lockout change beyond removing the 500; if one would change, park and report.
- [C2] Red first: the race test and the bcrypt-count test are run red against main and the red output committed as .txt before implementation.
- [C3] No migration, and api/ApiRoutesServiceWiring.scala is not edited; needing either means park and report.
- [C4] Lane brief /home/matt/Development/helio/.concertino/scratch/HEL-1989/lane-brief.md binds every agent (no .env reads, lane DB helio_hel1989, nice -n 19 sbt -J-Xmx3g, no shell redirects, scratch in main checkout).

### Tests (red first)

- [x] 1.1 Add the second-connection interleaving test(s) for admit (reset-style and cleanupStale-predicate delete) per design D2; seed timestamps so the cleanupStale delete really matches, and assert each DELETE's row count is 1
- [x] 1.2 Run the race test(s) against unmodified main code; save and commit the red output as .txt under the change dir before any implementation
- [x] 1.3 Write the bcrypt-call counting spec for AuthService.login (Google-only, unknown email, wrong password, correct password) per design D4; its red proof is the named mutations in 3.3 (the seam does not exist on main)

### Backend

- [x] 2.1 Replace admit's INSERT DO NOTHING + SELECT FOR UPDATE with the single locking upsert RETURNING the row (design D1); decide unchanged
- [x] 2.2 Add the defaulted verifyPassword constructor parameter to AuthService and route all three bcrypt calls through it (design D4)

### Verification

- [x] 3.1 Run the new tests green, plus LoginAttemptRepositorySpec, LoginLockoutRoutesSpec, LoginLockoutAuditSpec, LoginLockoutSeamSpec, LoginAttemptsGrantsSpec and every AuthService/auth spec
- [x] 3.2 Concurrency mutation (design D3): run red, record, revert
- [x] 3.3 Bcrypt mutations (design D4 a and b): run red, record, revert
- [x] 3.4 Extend LoginAttemptsGrantsSpec (or equivalent) so the new upsert runs as helio_privileged, proving V152's grants cover it (superuser specs mask grant gaps)
- [x] 3.5 Confirm no file created or grown past ~400 lines; run the commit gates
