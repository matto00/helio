# CI evidence (draft PR https://github.com/matto00/helio/pull/1496)

Job: `e2e-prod-build`, step "e2e DB guard self-tests (strict)". Each break was its own commit, pushed alone, and the job was waited to completion before the next push.

## Green (HEAD 9b8e24cf5)

Run https://github.com/matto00/helio/actions/runs/49368091114, job https://github.com/matto00/helio/actions/runs/49368091114/job/151933193457: step success. Raw step log (timestamps trimmed):

```
throwaway database: e2e_probe_other_49368091114_4608; backend database: helio; backend port: 8080
> node e2e/support/dbGuard.selftest.mjs && node e2e/support/dbGuardProbe.selftest.mjs
  ok - URL unset: the call throws
  ok - URL unset: psql is never spawned
  ok - URL unset: the message tells the reader what to export
  ok - URL unset: the message carries no user or password
  ok - URL unset: an unanchored call refuses too
  ok - backend/.env names a database but the helper refuses and spawns nothing
  ok - E2E_DATABASE_URL wins over DATABASE_URL
  ok - DATABASE_URL is used (jdbc: stripped) when E2E_DATABASE_URL is unset
  ok - anchored: the guard runs in the same psql input, before the caller's SQL
  ok - a call with neither anchor nor unanchored declaration throws before spawning
  ok - a call with both throws before spawning
  ok - a non-UUID anchor throws before spawning
  ok - a foreign-database refusal is the fixed message
  ok - the refusal carries no URL, user, password or host
  ok - a DB_USER inside the fixed message still yields the fixed refusal
  ok - any other psql failure is scrubbed of URL, user, password and host
  ok - a user the database does not have: the call refuses
  ok - the refused call's SQL never ran (row count unchanged)
  ok - the real refusal carries no URL, user, password
  ok - a user the database has: the call runs and writes

20 passed, 0 failed, 0 skipped
dbGuardProbe self-test: backend db helio, other db e2e_probe_other_49368091114_4608
  ok - case 0 probe exits non-zero without BACKEND_PORT
  ok - case 0 stderr names BACKEND_PORT
  ok - case 0 refusal leaves both databases' tables unchanged
  ok - case 1 probe exits non-zero when registration fails
  ok - case 1 failure leaves both databases' tables unchanged
  ok - case 2 pre-existing users survives
  ok - case 2 pre-existing users keeps its row
  ok - case 2 e2e_guard_probe is gone from both databases
  ok - case 2 table sets unchanged
  ok - case 3 probe user is deleted from helio
  ok - case 3 probe exits zero
  ok - case 3 registered user is present in helio
  ok - case 3 success leaves both databases' tables unchanged
13 passed, 0 failed, 0 skipped
e2e DB guard self-tests wall time: 3s (exit 0)
OK: both self-tests ran every case (2 summaries, 0 skipped)
```

## Runtime

- Step: 3 s wall (script prints `3s`; step 19:08:07 to 19:08:10). On the final green run the step took 5 s (20:57:34 to 20:57:39).
- `e2e-prod-build` job: 234 s on the green run above (19:05:05 to 19:08:59); 245 s on the final green run (20:54:32 to 20:58:37).
- Recent `main` runs of the same job (before): 226 s (run 49357901311), 191 s (49346372660), 249 s (49331857831). The added step is about 3-5 s, inside the run-to-run noise.

## R1 (HEL-2130 red): restore the `backend/.env` fallback in `e2e/support/db.cjs` (commit 4e5a07850)

Run https://github.com/matto00/helio/actions/runs/49370972185, job https://github.com/matto00/helio/actions/runs/49370972185/job/151944236511: step "e2e DB guard self-tests (strict)" failed (exit 1), the later steps were skipped. Excerpt:

```
  FAIL - backend/.env names a database but the helper refuses and spawns nothing: 1 spawn(s): env-file url
19 passed, 1 failed, 0 skipped
e2e DB guard self-tests wall time: 1s (exit 1)
##[error]Process completed with exit code 1.
```

Reverted in 04faf7317; the next run's job (https://github.com/matto00/helio/actions/runs/49377519149) was green.

## R2 (HEL-2150 red): remove a probe table drop in `e2e/support/dbGuardProbe.mjs` (commit 400f2c9b1)

Run https://github.com/matto00/helio/actions/runs/49382614390, job https://github.com/matto00/helio/actions/runs/49382614390/job/151985408656: step failed (exit 1). Excerpt:

```
  FAIL - case 1 failure leaves both databases' tables unchanged: helio gained e2e_guard_probe; e2e_probe_other_49382614390_4628 gained e2e_guard_probe,users
  FAIL - case 2 e2e_guard_probe is gone from both databases
  FAIL - case 2 table sets unchanged: helio gained e2e_guard_probe; e2e_probe_other_49382614390_4628 gained e2e_guard_probe
  FAIL - case 3 success leaves both databases' tables unchanged: helio gained e2e_guard_probe; e2e_probe_other_49382614390_4628 gained e2e_guard_probe,users
9 passed, 4 failed, 0 skipped
e2e DB guard self-tests wall time: 4s (exit 1)
```

(The self-test restores each leaked table by exact name, so the job's database is left as found.)

## Final green after the R2 revert (HEAD 1967b5f73)

Run https://github.com/matto00/helio/actions/runs/49385328207, job https://github.com/matto00/helio/actions/runs/49385328207/job/151995678543: `e2e-prod-build` success; the step succeeded in 5 s.

## Green at the reviewed head (fe5de1ca5, after the merge from main and the case-0 / output-file fix)

Run https://github.com/matto00/helio/actions/runs/49397805487, job https://github.com/matto00/helio/actions/runs/49397805487/job/152041217764: `e2e-prod-build` success (209 s job). Step summary lines:

```
20 passed, 0 failed, 0 skipped
  ok - case 0 probe exits non-zero without BACKEND_PORT
  ok - case 0 stderr names BACKEND_PORT
  ok - case 0 the probe created and dropped nothing (no 'probe table' line)
  ok - case 0 refusal leaves both databases' tables unchanged
14 passed, 0 failed, 0 skipped
e2e DB guard self-tests wall time: 3s (exit 0)
OK: both self-tests ran every case (2 summaries, 0 skipped)
```
