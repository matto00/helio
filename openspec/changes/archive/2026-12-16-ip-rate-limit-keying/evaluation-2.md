## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed head: `d3221c5806f15558377caab92bed2b91f32e57d7`. Nothing new on origin/main.

### Phase 1: Spec Review — FAIL

Cycle 1 change requests 2, 4, 5, 6 and 7 are resolved, and so are the suggestions. CR 1 and CR 3 are done in shape but state wrong facts.

- **CR 1: the key check now has D5's four steps, but the diagnosis in steps 3 and 4 is backwards.** An operator who follows it changes the count in the wrong direction.
  - Step 3 says that if forged entries are not refused, "the key is the caller's own entry: the count is too **low**". It is too HIGH: `N` reaches past the proxy's entries
    into the caller's (or the proxy sends no header).
  - Step 4 says that if network B is refused, everyone shares "a proxy address: the count is too **high**". It is too LOW: `N` stops at an added proxy's entry.
  - I ran both cases on the live backend, with `AUTH_REGISTER_IP_LIMIT=20`, 25 empty-body sign-ups each:

    | Case | Requests | Result |
    |---|---|---|
    | Count too high: N=2, one real entry | same client, varying forged entry | 25 x 401, never 429 (step 3's symptom) |
    | Count too low: N=1, one extra proxy | 25 different clients, same last entry | 20 x 401, then 5 x 429 (step 4's symptom) |

  - Steps 3 and 4 also contradict step 1 of the same list, which has the directions right.
  - Step 3 names `201`/`400` as the not-limited answer. The real answer to an empty-body sign-up is `401 {"message":"Unauthorized"}`.
  - "normally 20-60" calls is wrong. Ten refusals in a row need at least 30 calls (one instance), and about 50-70 with two, as D5 says.
- **CR 3: the reason given in `CLAUDE.md` is false.** It says a longer window "would sign users out". Since HEL-1577 only a `401` signs out. After about 75 s of waiting the check
  ends as `unavailable` (`sessionCheck.ts`) and the app shows its error state with Retry. D6 says it never signs anyone out.

### Phase 2: Code Review — PASS

Run by me at this head, all exit 0:

| Gate | Result |
|---|---|
| sbt: default package, services.ratelimit, api pipelines/proposals/patchsets | 165 suites, 1532 passed |
| sbt: api root, http, protocols, auth and the small route packages | 126 suites, 1339 passed |
| sbt: api dashboards, firstrun, folders, panels, sources | 85 suites, 872 passed |
| frontend jest | 1253 suites, 12789 passed |
| lint, format:check, typecheck, check:openspec, check:cloud-run-cpu, frontend build | pass |

Together the three shards are the whole api package (365 suites), ratelimit (9) and the default package (2). Reused from cycle 1, because the diff does not touch them: domain, eval, spark, testkit, testsupport,
infrastructure, the other `services` packages, check:schemas and the Playwright auth specs.

- Overflow: fixed with `Long` on both sides; `red-cr4-overflow.txt` fails on the new test's own assertion.
- Mutation evidence: I compared the ten new mutation files with the saved consoles they name. Every runner line in them is in the console. The only lines left out are sbt start-up and compile lines
  (in two files a little more than the "logback and Flyway" their headers mention); no test line is missing.
- Failures are for the right reason: with `observe` off, the confirmed and ERROR tree tests fail on the missing line; with the WARN removed, `Vector() had size 0`; T9 gives 400 instead of 429; T10 gives 429 instead of 200 and 503,
  each on its own assertion and not on a precondition.
- The deploy guard now checks where the value ends. The route-class comments are now true.

### Phase 3: UI Review — PASS

Re-ran the real-429 flows on the live backend, dark and light, 1440 and 390 px:
- The Google 429 is announced as an alert, and it is cleared when the password form is submitted, so only one message shows.
- The share viewer says "Wait a minute, then try again." and recovers after the window.
- Connector completion works on read and on submit. No horizontal overflow.

### Overall: FAIL

Only documentation is left. No code or test change is needed.

### Change Requests

1. `docs/deployment.md`, post-deploy check:
   - Step 3: a non-429 means the key is a caller-supplied entry, so the count is too HIGH (or the proxy sends no header). Replace "`201`/`400`" with "any other status (normally `401`)".
     Give a true reason for repeating once: a new instance may have started with an empty budget.
   - Step 4: a `429` means everyone shares a proxy's address, so the count is too LOW (a proxy was added).
   - Step 2: replace "normally 20-60" with about 30 on one instance and 50-70 on two.
2. `CLAUDE.md`, `RATE_LIMIT_WINDOW_SECONDS`: replace "so a longer window would sign users out" with the real effect, e.g. "so with a longer window a limited visitor gets the session-check error screen instead of recovering by itself".

### Non-blocking Suggestions

- `ClientIpApiTreeSpec` "report the confirmed line ..., signed in or not" only sends a signed-in request. Add the anonymous one or rename the test.
