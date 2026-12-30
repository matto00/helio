# E2E

Playwright end-to-end specs. Before you add, extend or remove a test, read
[`CONTRIBUTING.md`, "Test rules"](../CONTRIBUTING.md#test-rules). Many existing
files are named after the ticket that added them; they stay as they are.

**Belongs here:** browser-driven, full-stack test scenarios.
**Does not belong here:** unit/component tests. Frontend unit/component
tests are `*.test.ts(x)` files co-located with the source they test (e.g.
`frontend/src/app/App.test.tsx`). Backend unit tests are ScalaTest suites in
a separate, mirrored tree at `backend/src/test/scala/` (e.g.
`backend/src/test/scala/com/helio/infrastructure/ai/ClaudeClientSpec.scala`) — not
co-located, and not `.test.ts(x)` files.

## HEL-813 mobile touch-target floor guard

`hel813-mobile-touch-target-floor.spec.ts` measures RENDERED geometry
(`getBoundingClientRect()`, never `getComputedStyle`/CSS source text) for
the DESIGN.md 44px mobile tap-target floor, at 430px and 768px, across six
named surfaces (see the file's own comments and `openspec/changes/
mobile-touch-target-guard/design.md` D3). It's the one HEL-813 spec that
runs in CI (`.github/workflows/ci.yml`'s `e2e` job) and as part of a bare
`npm run e2e`. Shared measurement logic lives in `e2e/support/
touchTargetProbe.ts`.

`hel813-mobile-touch-target-floor.regression.spec.ts` is a separate,
**one-shot, NOT-CI-gated** harness that proves the guard is actually
sensitive to the two known-bad shapes that motivated this ticket (HEL-535's
above-base-rule `@media` inert floor, and a height-only floor on a
fixed-width control): it temporarily patches real component source into
each bad shape, re-measures with the SAME shared helper, asserts the guard
goes red, then reverts the file and confirms it goes green again. It is
excluded from both a bare `npm run e2e` and CI by three independent
layers — `playwright.config.ts`'s `testIgnore: ["**/*.regression.spec.ts"]`,
the file's own `test.skip(!process.env.HEL813_REGRESSION, ...)` guard, and
`playwright.regression.config.ts` (the only config that clears that
`testIgnore`, see below) — so any single layer alone is enough to keep it
inert by default. HEL-951 confirmed this three-layer exclusion is
deliberate (it mutates real, tracked component source on disk) and kept it
intact when broadening CI's e2e coverage to a glob.

**HEL-951 note on Case B's anchor.** Case B originally mutated
`.panel-list__add`; that control was removed when the panel-list header bar
was retired ("Add panel" moved to the command bar's
`.actions-menu__trigger`, an expander-mechanism control that cannot exhibit
this failure mode — see design.md D5's P1). HEL-951 searched the finite set
of controls the steady-state guard actually measures at 430px via
`assertFloor`/`sweepSurface`, confirmed by RUNTIME measurement (not string
search) against all four D5 preconditions, and found one surviving
replacement: `.mobile-nav-sheet__item` (`MobileNavSheet.css`) — a full-width
sheet row whose mobile-only `min-height: 44px` floor is declared on its own
rule, with no width floor (width is driven entirely by the sheet's own
width). See
`openspec/changes/wire-orphaned-e2e-specs/caseb-search-and-mutation-proof.md`
for the full search and the per-assertion mutation proof.

**HEL-951 note on Case A's marker.** Case A's base-rule anchor used to key
on the `/* Close button */` comment immediately above `.toast__close {` in
`toast.css`; an unrelated later comment sweep (HEL-851) deleted that
comment, which silently broke the marker (it just stopped matching — no
loud failure). The anchor is now keyed on the RULE itself
(`"\n.toast__close {"`, disambiguated from the mobile media block's own
indented copy by the leading newline plus zero indentation), with a runtime
uniqueness assertion that throws a clear "source drifted" error if that
count is ever not exactly 1 — so the next comment sweep (or any other
drift) fails loudly instead of silently mutating the wrong rule. See
`openspec/changes/wire-orphaned-e2e-specs/casea-marker-repair-and-mutation-proof.md`.

To re-run it on demand (e.g. after touching `touchTargetProbe.ts` or either
mutated file), from the repo root with dev servers up:

```bash
HEL813_REGRESSION=1 npx playwright test --config=playwright.regression.config.ts \
  e2e/hel813-mobile-touch-target-floor.regression.spec.ts
```

`playwright.regression.config.ts` is a thin override that clears
`testIgnore` for this one invocation only — `playwright.config.ts`'s
`testIgnore` excludes matching files from Playwright's test discovery
entirely (including explicit file arguments, not just glob auto-discovery),
so the harness cannot be reached through the default config at all. Nothing
else references `playwright.regression.config.ts`.

Always confirm `git status --short` is clean after a run — each case wraps
its mutation in `try/finally` so the revert runs even if an assertion
fails mid-case, but this is the final belt-and-suspenders check.

## Production-build latency tests: `@prod-build` (HEL-1691)

A test that asserts a latency budget opts in to a production build with `test(title, { tag: "@prod-build" }, ...)`; no
flag or config entry is needed (a new test also carries its label, see "Test rules"). `HELIO_E2E_PROD_BUILD` picks the projects (`playwright.config.ts`): unset, the only project is `dev` (every
untagged test, against the Vite dev server); set to `1`, the only projects are `prod-build-guard` (`prod-build.guard.ts`,
fails closed unless `baseURL` serves a production build, not the dev server) and `prod-build` (only the tagged tests, service
workers blocked). In CI the tagged tests run in the dedicated `e2e-prod-build` job (build, `vite preview`, same backend setup),
not in a shard leg. HEL-1859: `vite preview` sends every response header `frontend/firebase.json` configures (the policy's API origin is swapped for `http://localhost:$BACKEND_PORT`), so `hel1859-security-headers*.spec.ts` run the production build under the content policy and fail on any `securitypolicyviolation`; the dev server sends only a Referrer-Policy. `npm run check:e2e-prod-build-projects` keeps the partition honest; locally run `npm run e2e:prod-build`.
Current users: the burst test in `hel1631-draft-mode-burst-discard-save.spec.ts`, `hel1632-live-output-baseline-burst-and-stale.spec.ts`, and all three tests in
`hel1683-regex-main-thread-*.spec.ts` (HEL-1816: the 100 ms long-task bound is asserted on the production build, not the dev server).

**Running it inside a concertino lane (HEL-1699).** The preview must serve on the lane's `DEV_PORT` (so the backend's CORS
origin `http://localhost:$DEV_PORT` matches), and the lane's dev server holds that port, so stop the lane's servers first.
`stop-servers.sh` stops the backend too, and `e2e-backend.sh lane-start` starts it alone with the lane's ports. From the
worktree root, with `WORKTREE_PATH`, `DEV_PORT` and `BACKEND_PORT` set to the lane's values:

```bash
scripts/concertino/stop-servers.sh "$WORKTREE_PATH" "$DEV_PORT" "$BACKEND_PORT"
DEV_PORT="$DEV_PORT" BACKEND_PORT="$BACKEND_PORT" scripts/e2e-backend.sh lane-start
DEV_PORT="$DEV_PORT" BACKEND_PORT="$BACKEND_PORT" npm run e2e:prod-build
scripts/concertino/stop-servers.sh "$WORKTREE_PATH" "$DEV_PORT" "$BACKEND_PORT"
scripts/concertino/start-servers.sh "$WORKTREE_PATH" "$DEV_PORT" "$BACKEND_PORT"   # resume ordinary lane work
```

`lane-start` health-waits (failing fast with the log), records the backend's process group in the worktree's git admin dir
(`concertino-servers/backend.pid`, the record `stop-servers.sh` reads) and refuses when that record names a live process or
`BACKEND_PORT` already answers. If `lane-start` fails (unhealthy, or refused), clean up with `stop-servers.sh` as in step 1 before retrying. The `e2e-backend.sh start`/`wait` subcommands are the unchanged CI path. Playwright runs
under the lane's e2e lock/worker caps as usual.
See CONTRIBUTING.md.

## Resetting the per-user rate window instead of sleeping it out (HEL-2093)

A spec that makes more than 120 `/api` requests as one user inside 60 s hits the general rate limit (`429`, and the app signs the
user out on a `429` from `/api/auth/me`). Such specs used to `waitForTimeout(62_000)` for the window to roll over. Call
`resetRateWindow(page)` (`e2e/support/rateWindowReset.ts`) instead: it posts to `POST /api/test-hooks/rate-limit/reset` through
`page.request`, which empties the CALLING session user's bucket of the general limiter only (no other user, no other limiter:
source-fetch, draft-preview, product-events and insight-refresh keep their budgets, so a spec that spends one of those keeps the wait
that drains it). The route exists only on a backend started by `scripts/e2e-backend.sh start` or `lane-start`
(`HELIO_E2E_TEST_HOOKS=true`) and is never mounted on Cloud Run or for any other flag value; `npm run check:no-e2e-test-hooks-in-deploy`
fails CI if a deploy file names the flag. Under CI a `404` from the route fails the test; a lane whose backend came from
`start-servers.sh` has no hook, so the helper falls back to the original 62 s wait there. Keep any part of a wait that is not the rate
window (`hel1392-remount-request-burst` keeps a 31 s dwell: the card must stay on screen past the 30 s remount grace).

## Local web fonts (HEL-1757)

Every e2e browser gets the app's Google Fonts (Fraunces, Schibsted Grotesk, JetBrains Mono) from a committed local copy,
so a stalled `fonts.googleapis.com` / `fonts.gstatic.com` request can never hold a `page.goto` (`load`) open, and
font-measuring specs still measure the real web faces. `playwright.config.ts` adds Chromium `--host-rules` (both hosts to
a local HTTPS server it starts as a `webServer`) and an SPKI pin for the committed test-only certificate to every launch;
there is no route, so no request interception. Port: `HELIO_E2E_WEB_FONTS_PORT`, else `DEV_PORT + 20000`. An unknown
fonts URL, a dead server or a foreign listener fails the run (fonts global setup/teardown), and
`hel1757-web-fonts-local.spec.ts` guards the copy against drift from `frontend/app.html` / `frontend/index.html`.
`HELIO_E2E_WEB_FONTS_LOCAL=0` disables the whole mechanism (diagnostic only: it reproduces the hang). Concurrent
Playwright runs in one worktree are unsupported. The committed private key is test-only, pinned by SPKI. Refresh the copy
with `node e2e/fixtures/web-fonts/refresh.mjs`. Details: `e2e/fixtures/web-fonts/README.md`.

## CI runtime: sharding and parallel-mode files (HEL-1288)

Not every pull request runs the whole suite ([`docs/ci-suites.md`](../docs/ci-suites.md), HEL-2334): a `full-test` or
`rc/` pull request and the nightly run do, in the `e2e` job; other pull requests run a part in `e2e-part` (the files they
touch and their areas, or a `browser:<area>` label), and a push to `main` runs no browser test. A new spec file needs
its row in `e2e/areas.tsv`.

The CI `e2e` job runs `node scripts/e2e-shard.mjs run <i> <N>` (the legs run only `--project=dev`; `@prod-build` tests run in `e2e-prod-build`) on a matrix of runners (`strategy.job-total` is N,
so the matrix is the single source). Discovery is still Playwright's own (HEL-951): the script calls
`playwright test --list` over this config's glob + `testIgnore`, then partitions the discovered **spec files** with a
deterministic longest-processing-time-first assignment weighted by `e2e/shard-weights.tsv` (seconds per file, taken
from CI Playwright JSON reports; HEL-1361). A spec with no row gets the 75th percentile (nearest rank) of the rows for
currently discovered files and is printed as `defaulted`; rows for files no longer discovered are ignored (reported as stale). Every leg
recomputes all legs, fails naming files unless each discovered spec is in exactly one leg, re-lists the exact
selection it will run and fails unless it equals the assignment, and refuses to run (never falls back to the whole
suite) on an empty leg. Inspect an assignment without running tests with `DEV_PORT=<port> node scripts/e2e-shard.mjs plan` (default: the `e2e` job's matrix in `.github/workflows/ci.yml`).
Regenerate the table from fresh CI artifacts (never a local run, never by hand): download the `playwright-json-shard-*`
artifacts of several recent green runs that ran the whole suite (the nightly `e2e-slow.yml` runs, or `full-test` and
`rc/` runs of `ci.yml`; an `e2e-part` run has too few legs and is refused) into one
directory per run (`gh run download <runId> -p
'playwright-json-shard-*' -D <dir>/<runId>`), then `node scripts/e2e-shard.mjs weights <dir>/<runId>... >
e2e/shard-weights.tsv` (per file: durations summed across all of a run's shard reports, median across runs). When specs were split or moved since those runs, add `--list <list.json>` (`npx playwright test --list --reporter=json --project=dev > <list.json>` on the tree being weighted): each result is then weighted to the file that now contains its test, matched by title path (describe chain plus title, no file and no project), so a split file is weighted from CI evidence instead of defaulting; every result moved away from the file the report names is listed on stderr, an ambiguous move fails naming the test, and a test is dropped and named only when its file is deleted too: a result whose title is gone stays on the file that still exists (HEL-1778). Acceptance bar for any change to shard assignment (e2e-ci-sharding spec, SHALL; HEL-1361 itself measured 20.5 s, meeting the before-25 line but missing <= 15 s and the same-window control, and the owner accepted the partial result on 2026-10-08 with the remaining drift in HEL-1368): from >= 5 sequential counting CI runs (all legs green, one JSON report per leg present; for runs from before the current leg count pass `--legs <n>` to `weights`), the balance line is on the PLAN (HEL-2093 owner ruling, 2026-12-12): the largest minus the smallest per-leg weighted seconds printed by `node scripts/e2e-shard.mjs plan <legs>` for the checked-in weight table must be <= 15 s. The measured imbalance (the slowest leg's median `Run e2e` step minus the mean of the legs' medians) is reported next to the before value, with a per-CPU-class leg-time table, but is not bounded, because it follows which CPU class each leg drew (`openspec/changes/archive/2026-10-08-weighted-e2e-shard-assignment/profile.md` has the earlier method). Each shard
has its own Postgres, backend and Vite, so shards share no state; `ci-complete` still gates on every leg (a matrix
job's result is `failure` if any leg fails). `workers` is pinned to 2 on CI (the leg count is set only by the `e2e` job's `strategy` block in `.github/workflows/ci.yml`, whose comment holds the history), and CI
additionally writes `test-results/results.json` (uploaded per shard as `playwright-json-shard-<i>`); `node
scripts/e2e-profile.mjs json|list|steps ...` ranks specs/steps from those CI artefacts. A bare local run is unchanged.

A run of `main` has no browser reports. Where the acceptance bar above asks for counting runs, nightly, `full-test` and
`rc/` runs count.

Within a leg, Playwright schedules by test group, and a default-mode file is ONE group, so a file only spreads
across that leg's workers if its tests are independent (a file is never split across legs by the weighted assignment). Files that are, declare
`test.describe.configure({ mode: "parallel" })` — scoped to that file, never `fullyParallel: true` globally. The
rule for adding it: every test registers its own user and seeds its own data, and the file has **no
`beforeAll`/`afterAll`** (Playwright re-chunks a parallel file with those hooks back into per-worker groups). The two
contrast/focus guards (`state-surface-contrast-guard`, `focus-presence-guard`) are one test per theme x view cell for
the same reason; the per-view `[HEL-866 guard] view ...` / `[HEL-520 focus-presence guard] view ...` log lines are the
population contract (compare them to a green main run when touching a guard).

## CI: the backend's compile cache in browser test groups (HEL-2312)

Each group (`e2e`, `e2e-prod-build`, `e2e-slow`) starts its own backend. Before it does, `.github/actions/e2e-setup`
restores the newest `backend-compile-v3-` entry that a push to `main` saved (`backend/target/out` and `~/.cache/sbt`),
and sbt compiles only the sources whose content differs. No group saves an entry.

The limit (`scripts/ci-e2e-compile-cache.sh decide`): nothing is restored when the change under test (`HEAD^1..HEAD`)
touches more than 15 files under `backend/src/main`, or `backend/build.sbt`, `backend/project/*.scala`,
`backend/project/*.sbt` or `backend/project/build.properties`. A wide change costs zinc as much as a full compile, so
the restore time would be lost. The checkout needs `fetch-depth: 2`; without the parent commit nothing is restored.

How to read a group's log:

- `ci-e2e-compile-cache: restore=true|false -- <reason>`: whether the restore runs, and why.
- `ci-e2e-compile-cache: restored <key>` / `nothing arrived`: what the restore delivered.
- `::warning::ci-e2e-compile-cache: incomplete restore: ...`: a partial restore was deleted; the group compiled everything.
- `e2e-backend: main source files compiled: N`: what sbt still had to compile (printed once the backend is healthy).
  A small `N` is expected after a restore. A number near the whole tree on a group that restored means the cache no
  longer helps (a new JDK patch on one runner image, or a changed path list). `unknown` means the log lacked the sbt
  lines the count reads, not that nothing compiled.

The restored entry is the newest on `main`, which can be ahead of or behind the pull request's base, so compare the
restored key before reading a non-zero `N` as a fault.

## Auth and live-page isolation helpers (HEL-1300 / HEL-1330 / HEL-2300)

**The race.** After a UI login the page stays live on `/`: it fetches dashboards, auto-selects the newest one and
runs its mount effects (layout repair, recent-visit recorder, SSE, and for a user with no dashboard the
onboarding fetch). A spec that then seeds data through the API races those effects, so it can pass or fail for
reasons unrelated to what it asserts (HEL-1289).

**`isolateLivePage(page)`** (`support/isolateLivePage.ts`) idles the page on `about:blank` so the spec's own next
`page.goto(<app route>)` is the first app load that can see the seed. Call it after login and before seeding.
Hazard: never `page.reload()`, `page.evaluate` or touch localStorage between it and the next app-origin
`page.goto` (a blank page has no app origin).

**`signInWithCookie(page, creds)`** (`support/cookieSignIn.ts`) signs the page's context in through the real
`POST /api/auth/login`, without opening the form, and leaves the page on `about:blank`. It throws unless the API
answers 200 for that user and the cookie jar took the session cookie the answer set. This is the default for a test
that opens its own page next; `loginThenIsolate(page, creds)` calls it. The form (`uiLogin`) loads `/home` and
leaves things behind that the cookie does not: the `helio.signedIn` marker that `/` needs, a recent visit, and warm
browser caches. **Keep the form** for tests about sign-in, sign-up, sessions or sign-out, and wherever the test uses
the open page or those leftovers.

**`support/auth.ts`** is the one shared register/login helper (it replaced ~32 local copies):

- `registerUser(request, { prefix, displayName, label?, domain? })` registers over the API (asserts 201, logs the
  throwaway email as `[HEL-1300 e2e] throwaway user: <email>`, returns `{ email, password }`).
- `registerAndLogin(page, request, { ...registerUser opts, waitForShell?, isolate?, form? })` registers and signs
  in: by cookie with `isolate` or `waitForShell`, through the form with neither or with `form: true`. It then
  optionally opens `/dashboards` and waits for the "Add dashboard" button, then optionally isolates. Declare
  `const AUTH = { prefix: "hel123", displayName: "HEL-123", isolate: true }` once per file and call
  `registerAndLogin(page, request, { ...AUTH, label })`. Use `isolate: true` whenever the test opens its own page
  next. `uniqueEmail(prefix, label?, domain?)` builds the email.

**Guard ordering.** The two guard specs register with `registerUser` and never use the form; which audit rows the
user then has is part of what `/settings` shows and the guards measure. `focus-presence-guard` hands the register
session's cookie to the page (one row, "Registered account") and runs: register -> cookie -> `/dashboards` ->
`isolateLivePage` -> seed -> `goto("/dashboards")` -> theme `evaluate` -> `goto(route)`.
`state-surface-contrast-guard` seeds over `request`, signs the page in with `signInWithCookie` once, before its first
`goto` (two rows, as after a form sign-in), and sets the theme with `addInitScript` (there is no live app page to
`evaluate` on).

## How the e2e helpers pick their database (HEL-2049)

Every e2e helper that talks to the database (`support/db.cjs`: the seeds `homeSeed.ts`, `historySeed.ts`,
`insightSeed.ts`, the specs that call `psql` directly, the run teardown) takes its connection from the
**Playwright process environment only**:

- the URL is `E2E_DATABASE_URL` when set, otherwise `DATABASE_URL` (a `jdbc:` prefix is stripped), and the credentials
  are `DB_USER` / `DB_PASSWORD`. Export the **same** values the backend under test was started with (CI sets
  `DATABASE_URL` and `DB_USER` at job level, so the backend and Playwright already agree). `E2E_DATABASE_URL` is an
  optional explicit override for the helpers alone.
- **No database value is read from `backend/.env`.** That file names the shared dev database, so a fallback silently
  seeds a database the backend under test does not use (HEL-2030). With no URL set every helper call throws, before
  `psql` is spawned, naming the variables to export. Only the uploads root (`HELIO_UPLOADS_ROOT`/`HELIO_UPLOADS_DIR`)
  is still read from that file, for the teardown's conversation-folder removal.
- **Every test-scoped call is anchored to a user the backend registered.** The call passes that user's id
  (`currentUserId(request)` or the register response, never a lookup on the helper's own connection), and `psql`
  checks in the same session, before the caller's SQL, that this user exists in the connected database; otherwise it
  throws a fixed message and the SQL never runs. That catches a URL that is set but names another database. A call
  that is not test-scoped (the run teardown, the prune script, the selftests) declares `unanchored: "<reason>"`; the
  teardown's own exact-id-and-email check already refuses a foreign database.
- A refusal never contains the URL, user, password or host.

For a lane whose servers run on a private database, export the lane's values for every Playwright run, for the
cleanup, and for hook-run tests that touch the database:

```bash
export DATABASE_URL=jdbc:postgresql://localhost:5432/<lane database> DB_USER=$USER
```

`npm run check:e2e-db-guard:selftest` proves the refusals (database-backed cases run only with `DATABASE_URL` exported).
`e2e/support/dbGuardProbe.mjs <db.cjs path> <old|new> <backend db name> <other db name>` is the live red/green probe: with a backend on one database and a
second database present, it shows an unset URL and a foreign URL refusing and a matching URL writing. It requires an
explicit `BACKEND_PORT` (the port of the backend serving the backend db); with none it exits 2 naming the variable, before
touching any database. There is no default port. `DB_USER` (default `$USER`) is the role its `db.cjs` writes connect as.

What the probe creates, and removes afterwards (on success and on failure): an `e2e_guard_probe` table in both
databases, a `users` table in the other database only when it has none, and one user registered through the backend (in
the backend database, deleted by exact id). A table that already existed is kept: a pre-existing `users` is never
dropped, and a pre-existing `e2e_guard_probe` is emptied, not dropped. Only run it against throwaway lane databases.
`E2E_PROBE_BACKEND_DB=<backend db> E2E_PROBE_OTHER_DB=<other db> [BACKEND_PORT=<backend serving the first db>] node e2e/support/dbGuardProbe.selftest.mjs`
(also run by `npm run check:e2e-db-guard:selftest`; it skips when the two names are unset) lists the public tables of both
databases before and after a probe run with no port (case 0), a failing one and a succeeding one, and fails if any table
was added or removed; the success case runs only with `BACKEND_PORT` exported to a backend serving `E2E_PROBE_BACKEND_DB`.

Strict mode: `E2E_DB_GUARD_SELFTEST_STRICT=1` makes both self-tests turn every skip (no `DATABASE_URL`, empty `users`, no
probe databases, no backend for case 3) into a failure with its reason; unset keeps skips as skips, any other value
(including empty) is exit 2. Both print `N passed, M failed, K skipped`. CI runs them strictly in the `e2e-prod-build`
job (step "e2e DB guard self-tests (strict)") through `scripts/ci-e2e-db-guard-selftest.sh`, which uses the job's
backend and database, creates and drops a throwaway second database, and also fails on any "skip" in the output. Run it
locally with `BACKEND_PORT`, `PGUSER` and `DATABASE_URL` exported to a lane backend.

## Throwaway-user cleanup (HEL-1301)

Every e2e run deletes the users it registered, by exact recorded id. There is no product-side
delete route for this: it is a test-harness database path only (`psql`, connection resolved from the
environment exactly like `support/historySeed.ts`, see the section above; nothing about it is ever printed).

- `playwright.config.ts` wires a `globalSetup` that creates a fresh gitignored registry directory
  `.e2e-user-registry/<runId>/` and exports its path in `E2E_USER_REGISTRY_DIR`, and a `globalTeardown`
  that deletes the recorded users. `playwright.regression.config.ts` inherits both.
- Every registration records the created user's `{id, email}` (from the 201 response body) with
  `recordRegisteredUser(response)` / `recordCreatedUser(...)` from `support/userCleanup.ts`. The shared
  `registerUser`/`registerAndLogin` helper does it for you; a spec that posts to `/api/auth/register`
  itself, or drives the signup form, must call it right after the 201. `npm run check:e2e-user-cleanup`
  fails (naming file and line) when one does not, and recording with no registry set throws.
- Teardown runs one transaction (`support/userCleanupCore.cjs`): it aborts, deleting nothing, unless every
  recorded id exists with exactly its recorded email (and an e2e throwaway domain, never the owner or system
  user); it then deletes the rows the users own that would block the delete and the users themselves, and
  asserts the deleted count. It never uses a pattern, name or time-window predicate and reads only its own
  run directory. `npm run check:e2e-user-cleanup-core:selftest` proves the refusals.
- Once the delete has committed, teardown also removes the users' conversation folders from the uploads root
  (`support/userCleanupRun.cjs`). A folder that cannot be removed is counted, never thrown mid-way: the registry
  directory is removed anyway (it would otherwise name users that no longer exist, and a re-run's exact-match
  check would refuse it) and teardown then fails with a count-only message (no id, no path). The recovery for a
  leftover folder is `scripts/prune-orphan-conversation-folders.mjs` (dry run by default), which finds folders
  whose user is in no database; it reads `DB_USER`/`DB_PASSWORD` from the environment like the e2e helpers. A
  delete that did not commit keeps the registry directory, as before.
- A run that is killed before teardown (SIGKILL, CI timeout) leaves its `.e2e-user-registry/<runId>/*.jsonl`
  on disk: the exact ids to delete by hand with the same builder. Do not sweep other runs' directories
  automatically - a concurrently running run in the same worktree owns its own. Residue from before this
  change is not covered; it goes through the exact-id dev-DB residue procedure.

## Slow lane (HEL-1667, HEL-2306)

Pull requests run one theme and one size where they can. The other copies, and the slow phone sweeps, run nightly in
`.github/workflows/e2e-slow.yml`: every test tagged `@nightly`, with `HELIO_E2E_SLOW=1`. In a loop,
`cells(usual, wide)` or `cellsWhere(all, onPr)` (`support/nightly.ts`) picks the cells; tag the test or `describe`
`@nightly`, and never tag one that would skip itself. The run fails if a selected test was skipped or none ran. An
`rc/` pull request runs these copies too (the `e2e-sweep` job).
Locally: `HELIO_E2E_SLOW=1 npx playwright test --grep @nightly`. Schedule and tickets:
[`docs/nightly-browser-checks.md`](../docs/nightly-browser-checks.md).

## Device-plan runner: Android Chrome emulation (HEL-450)

`e2e/device-plans/*.devplan.ts` run the Android Chrome equivalent of `docs/mobile-pwa-handoff.md` section 6 in Pixel 7
emulation (touch, Android UA, portrait and landscape, light and dark) against a production build. The `.devplan.ts`
suffix is outside Playwright's default match, so CI and a bare `npm run e2e` never list or run them; they have their own
root config, `playwright.devplan.config.ts` (one `android-chrome` project, 1 worker, list and JSON reporters). One test
per plan step; a failed assertion is the defect record. Every test carries a `status` annotation (`EMULATED`,
`OBSERVED`, `JUDGMENT` or `NEEDS-REAL-DEVICE`) and its measurements as `measurement:*` annotations, so the JSON report
is the record. An EMULATED pass is desktop headless Chromium with the Pixel 7 descriptor, not Android Chrome.

```bash
# the lane's own backend and database first (see "How the e2e helpers pick their database"), then:
DEV_PORT=<dev> BACKEND_PORT=<backend> DATABASE_URL=<lane db> DB_USER=$USER \
  HEL450_REPORT=<abs path>.json npm run e2e:prod-build -- --config playwright.devplan.config.ts
```

The runner paces itself under the backend's 120 requests per user per minute (every test signs in as one seeded user);
without that, back-to-back tests 429 each other and the app sits on "Still checking your session". Results and the
owner's real-device checklist: `openspec/changes/android-chrome-emulation-test-run/results.md` (until archived).
