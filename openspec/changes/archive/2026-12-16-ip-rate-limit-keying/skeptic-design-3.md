## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD 402e30e4e991a1c568c6be9e361444662ac1b898 (planning artifacts are untracked in the worktree).

### What I verified (with evidence)

Round 2 change requests:

| # | Result | Evidence |
|---|---|---|
| 1 /48 lockout | Resolved | D2 T5 gives the order in one atomic step: exhausted /64 refuses without charging the /48, then exhausted /48 refuses without touching the /64, else both are charged. The spec has "Rotating over a /48" and "One client cannot exhaust its /48 for others"; T5 names a red case for each; task 2.2 carries it. D4's 160 keys per /48 and 125 /48s still hold. |
| 2 address lifetime | Resolved | D4 sweeps every 60 s from a timer independent of traffic. The spec bounds it to one minute after the window ends, with a no-traffic scenario. D8's "about an hour at most" covers 1 h + 1 min. Task 2.2 has the timer and injected clock. |
| 3 runbook with two instances | Resolved | Ten refusals in a row, then ten forged calls that must all be 429, then ten from B of which none may be. 2 x 20 + 10 gives the stated 50-70 calls. B's ten stay under its own 20. |

Round 1 change requests: all five are still resolved (first-window rule, key test, explicit ranges, /48 budget, share viewer), and design, spec and tasks agree. Round 2's notes (completion page,
`0` as unset, spec Purpose, task headings) are also in.

Also checked:
- `openspec validate ip-rate-limit-keying --strict`: valid, no warnings.
- Google quotes fetched today: the two load-balancer sentences, the `remoteIp` description and the "created automatically" sentence are all on the cited pages. The container contract page returned no `X-Forwarded-For` match.
- `ApiRoutesTree.scala`: the general wrap sits inside the CSRF check and outside every `/api` branch, as D6 assumes.
- `RateLimitDirective.scala`: the session branch folds "failed" and "not found" into one `None`, so task 2.5's separation of a failed lookup is needed and is planned.
- `InMemoryRateLimiter` charges refused requests, so the new limiter must not copy that for the /48; T5 says so.
- `useGoogleSignIn.ts` falls back on every failure and never clears `pending`; task 3.1 covers both.
- `deploy-backend.sh` caps at 2 instances with min 0, and the CD flags do not change that: D4 and D5 arithmetic holds.
- `privacy.html`: no sentence becomes false; task 3.4 adds the new one.

### Verdict: CONFIRM

No remaining gap would cause a real defect or leave a requirement untestable.

### Non-blocking notes

1. D5 "distinct addresses limited" must not be built from a set of addresses in the monitor: a monitor window closes only on a request, so such a set would outlive the one-minute bound. Count a key's first refusal in the limiter instead.
2. Define "clean window" for the confirmed line: no shorter chain, no unusable entry, and under half longer. D5's "otherwise" could be read as confirming a window whose ERROR was throttled.
3. Key-cap test: include IPv6. One request can insert two keys (/64 and /48), so a check for one free slot would exceed the maximum by one.
4. D4 says a full store drops expired windows, "then the oldest tenth". Do both in the same pass, or a store that frees one key at a time rescans on every request.
5. The 60 s timer is started by the wiring, and specs build `ApiRoutes` many times. Use the actor system's scheduler so it ends with the system.
6. Runbook: give step 2 a ceiling (no ten in a row within about 100 calls is a failure); pin one IP family on A (`curl -4`); say the forged values must be public addresses; repeat step 3 once before switching to `off`, since an instance recycled in between gives a false failure.
7. The spec requirement text for IPv6 names the /48 budget but leaves the charging order to the scenarios. One sentence there would keep it after archive.
8. Tell the owner: an MFA sign-in costs two `sign_in` units, so 25 of them in 15 minutes fill an office's budget.
