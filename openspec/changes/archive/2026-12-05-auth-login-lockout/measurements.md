# HEL-499 login timing measurement (design D4)

Harness: `LoginTimingMeasurementSpec` (runs only with `HELIO_LOGIN_TIMING=1`; every test is cancelled otherwise). It drives
the real `AuthService.login` on an embedded Postgres with the production-default throttle (5 / 900 s / 900 s) wired in,
so the admission write is inside the timed path. 6 warm-up rounds, then 40 interleaved samples per case. Each 401 sample
uses a fresh email or fresh account (created before timing starts); each 429 sample uses an email locked before timing
starts (existing account / unknown email). The status of EVERY sample is asserted (401 for cases 1-3, 429 for 4-5; any
mismatch fails the test). Command (backend/): `HELIO_LOGIN_TIMING=1 nice -n 19 sbt -J-Xmx3g "testOnly com.helio.services.auth.LoginTimingMeasurementSpec"`.

Pass rule: medians of cases 1-3 within 5% of each other; medians of cases 4-5 within 5% or 1 ms (the larger).

## Before the fix (Google-only branch without bcrypt)

| case | samples | statuses | median ms | p90 ms |
| --- | --- | --- | --- | --- |
| 1 unknown email (401) | 40 | 401 x 40 | 187.90 | 196.06 |
| 2 wrong password (401) | 40 | 401 x 40 | 192.33 | 202.52 |
| 3 Google-only account (401) | 40 | 401 x 40 | 10.43 | 13.26 |
| 4 locked existing (429) | 40 | 429 x 40 | 2.60 | 4.11 |
| 5 locked unknown (429) | 40 | 429 x 40 | 2.42 | 3.33 |

Result: FAILED (`401 medians List(187.9, 192.3, 10.4): false was not equal to true`). A Google-only account answers about
18x faster than an unknown email, which reveals that the account exists.

## After the fix (dummy bcrypt in the no-password-hash branch)

| case | samples | statuses | median ms | p90 ms |
| --- | --- | --- | --- | --- |
| 1 unknown email (401) | 40 | 401 x 40 | 186.49 | 195.44 |
| 2 wrong password (401) | 40 | 401 x 40 | 190.55 | 197.28 |
| 3 Google-only account (401) | 40 | 401 x 40 | 189.65 | 198.52 |
| 4 locked existing (429) | 40 | 429 x 40 | 3.27 | 3.65 |
| 5 locked unknown (429) | 40 | 429 x 40 | 2.49 | 3.10 |

Result: PASSED. Cases 1-3 medians span 186.49-190.55 ms (2.2% apart, under 5%). Cases 4 and 5 differ by 0.78 ms (under the
1 ms floor; both are refused before any account lookup, so the difference is noise, not a signal).
