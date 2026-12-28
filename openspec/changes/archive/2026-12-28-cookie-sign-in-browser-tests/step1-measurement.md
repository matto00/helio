# Step 1: measured saving

Base commit cc598434d, 2026-12-28. "Before" and "after" are two detached checkouts of that commit; "after" differs only in the
shared helpers (`loginThenIsolate`, and `registerAndLogin` with `isolate: true`): the page's own cookie jar takes the response of
`POST /api/auth/login` and the form is not opened. Same machine, same backend and Vite servers, lane database, 2 workers,
order of the runs alternated (before-after, after-before, ...). Load average 7 to 17 (other lanes were working).

Group: 42 tests in 7 files (folders, palette search, home icons, chart drill-down, chat, form submit, audit sort). All 420 results passed.

```
tests 42
1 test s 287 192 saved/test 2.27 wall 151 99 wall saved/test 1.23
2 test s 351 203 saved/test 3.52 wall 182 105 wall saved/test 1.84
3 test s 283 196 saved/test 2.08 wall 148 102 wall saved/test 1.1
4 test s 311 179 saved/test 3.14 wall 161 93 wall saved/test 1.62
5 test s 306 217 saved/test 2.13 wall 159 112 wall saved/test 1.11
per-test saving median 2.55 mean 2.54 min 1.81 max 3.79
CI a 42 sum ratio 1.401 median ratio 1.336 range 0.99 2.5
CI b 42 sum ratio 1.511 median ratio 1.533 range 1.06 2.15
```

## Count of tests on cc598434d (1,769 in the dev project)

Static call-graph count, joined with the test statuses of CI run 52309336646. "Keep" is every sign-in, sign-up, session and sign-out spec.

| What happens after the form | Tests that ran |
| --- | --- |
| blank page straight away | 742 (104 more are skipped by default); 121 of them do it with a separate call in the test |
| waits for the dashboards screen | 54, and 12 more that then go to a blank page |
| the test opens another page itself | 308 |
| uses the open app page | 265 |
| keep the form (sign-in specs that use the shared form helper) | 25 |

## Scaled to a CI run

- CI-to-desktop factor: the same 42 tests took 1.40 times (run 52243676734) and 1.51 times (run 52309336646) the desktop "before" time.
- One test second costs 0.508 runner seconds (193.4 runner minutes for 380.8 test minutes, run 52309336646).
- 742 tests x 2.27 s x 1.45 x 0.508 / 60 = **about 21 runner minutes per CI run** (range 18 to 33, from the lowest and highest pair and factor).
- With no CI factor at all and the lowest pair: 13 minutes. The gate was 5 minutes.
- With the 374 further plain swaps (54 + 12 + 308) at the same rate: about 10 more. An estimate, not measured.
