# HEL-2233 root cause

## Decision: H1 (spec race). H2, H3, H4 refuted.

The hel514 specs press "Connect Google Sheets" and then call `page.waitForURL(/\/sources/)`. That wait is meant to mean
"back from Google", but at the moment it is called the click's navigation has often not committed, so the page is still on
`/sources` and `waitForURL` resolves at once (playwright-core `frame.js` returns when the current URL already matches). The next
assertion (`expect(...).toBeVisible()`, default 5 s, no `expect` block in `playwright.config.ts`) then has to cover the whole
round trip: stubbed 302, a cold full-page load of the Vite dev app at `/home?googleSheets=connected`, the client navigation to
`/sources`, the reopened modal and the status GET. On a CI runner that trip ends about 4.6-5.1 s after the click (document-to-first-API gap 3.64-4.21 s across the five traces), so the test passes or fails on
a coin flip. The product is right: the trip is no slower than the same tests' own `page.goto` loads.

## Evidence

Never red locally unmutated: `local-unmutated-136-green.txt` (3 spec files, `--repeat-each=8`, 2 workers, 136 passed, 0 failed) and
a second run under 3 `nice -n 19` busy loops (burner PIDs 2307658-60, stopped), `--repeat-each=3`, 33 passed
(`local-unmutated-cpu-load-33-green.txt`, connector-list + return only). So the CI
artifacts are the red evidence of the cause, and a mutation is the local red.

CI artifacts (run 51084778537, 92412ad1e; jobs 157738970097 = shard 6, 157738970537 = shard 9), analysed with a read-only
trace parser: `ci-timeline-connector-list-20.txt` (connector-list :20 desktop) and `ci-timeline-return-23-phone.txt`
(return :23 phone). Times are seconds from test start.

### D2 timeline, connector-list :20 desktop (failed at :45, 19.7 s)

| point                                                          | t       |
| -------------------------------------------------------------- | ------- |
| click "Connect Google Sheets"                                  | 13.69   |
| `POST /oauth/start` answered                                   | 13.84   |
| `accounts.google.com` 302                                      | 13.85   |
| `/home?googleSheets=connected` document 200                    | 13.85   |
| first API call of the app (`/api/auth/me`), i.e. app booted    | 17.80   |
| status GET `/api/google-sheets/oauth` fulfilled                | 18.31   |
| `expect("Google Sheets is connected.")` window (5 s) closes    | 18.83   |
| end-state snapshot (error-context.md): banner IS visible       | by 19.6 |

The failure is a timeout, not a missing state: the page does reach the right state, about 0.5-1 s after the 5 s window closed.
In-trace baseline, same test: `page.goto("/login")` 2.74 s, `page.goto("/sources")` 3.72 s and 3.25 s. The round trip's
document-to-first-API gap is 3.95 s, within the baseline's range plus the extra client navigation. H1 holds.

### Why the wait is racy (return :23 phone, the 50.9 s run)

Return :23 loops over two themes and then runs a third round trip. In `ci-timeline-return-23-phone.txt` the first iteration's
`waitForURL` ("Wait for navigation") lasted 4.0 s (16.85 to 20.85: the click's navigation had already committed, so it waited for
`/sources`), and the dialog assertion then passed. At 44.64 the same call resolved at once ("Wait for load state" at 44.79), and
the dialog assertion (5001 ms) died with the round trip still in flight (`/api/auth/me` only at 49.02). So the same line is
sometimes a real wait and sometimes a no-op. The 50.9 s duration is the length of a test that fails on its last round trip; the
desktop sibling (23.1 s) fails on its first. Neither is a slow product.

### Return :23 desktop (job 157738970537, failed at :49)

The cleanest single proof of the race (`ci-timeline-return-23-desktop.txt`; the phone timeline above shows the same call
both ways). The no-op `waitForURL` ("Wait for load state") ran at 16.292, the dialog assertion at 16.293 passed in 40 ms against
the PRE-navigation dialog (the `/home` document only answered at 16.346), and `toHaveValue` on Spreadsheet then timed out at
5002 ms with the cold load still in flight (`/api/auth/me` at 20.246). The fixed helper cannot hit this: its dialog assertion runs
only after the `/home` commit and the return to `/sources`.

### Every signature

- connector-list :45 (banner not found) and return :23 `toHaveValue` / dialog (:48, :49): `waitForURL` no-op, 5 s window too short
  for the cold load. The "waiting for ... navigation to finish" call-log lines are the click/locator actions waiting on the
  in-flight document load.
- connector-list :87 (list-failed alert): same race on the second test; its call log "waiting for .../home?googleSheets=connected
  navigation to finish" is the same in-flight load.

### H4, H3, H2

- H4 refuted: no 429 and no non-2xx on `/api/auth/*`, `/api/google-sheets/oauth`, `/api/connectors` in either trace set (status
  counts over all four traces: 222 x 200, 11 x 201, 5 x 302, 4 x 401 (pre-login), 2 x 500 (the tests' own stubs), 24 aborted at
  test close). `backend.log` of both jobs: no 429 line (the only "429" matches are a timestamp and an unrelated host warning).
  `frontend.log` of both jobs: no Vite reload / re-optimisation line.
- H3 refuted: no time input exists in the flow (record, landing, status are not date-dependent). The "since 04:09Z" onset rests
  on 4 green runs plus a PR run (#1548) that already failed return :23 earlier; the specs are racy since birth and the CI runner
  speed decides. Passing runs of the same legs are only ~1 s faster per test (50959858033: connector-list :20 17.4 s, return :23
  43.3 s; failing run 92412ad1e: 19.7 s and 23.1 s/50.9 s, siblings :114 20.3 s vs 18.5 s).
- H2 refuted: `useOAuthReturn` consumed the landing and reopened the modal in every trace; nothing is dropped.

## Local red: the mutation probe

`red-mutation-run.txt` is the full unmodified-spec run (`connector-list` + `return`, 2 workers) with ONE mutation: a 6 s delay
in the `accounts.google.com` stub route (emulating a slow runner). Result: 6 failed (connector-list :20 and :59, return :23, each
desktop and phone), 5 passed: the same three CI tests. The mutation was reverted (working tree) before the fix; it supports the
race, the CI timeline establishes the cause.

## Fix and bound (C1)

`connectAndReturn` in `e2e/support/hel514Sheets.ts` arms `waitForURL(/\?googleSheets=connected/, { waitUntil: "commit" })`
before the click, then waits for `/sources` and the reopened dialog, each bounded by `ROUND_TRIP_BOUND_MS = 20_000`: about 4x the
slowest measured trip (about 5.1 s on CI, ~2 s locally), against the 3.7 s baseline load. Not the 120/180 s test timeout.
