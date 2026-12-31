# Contributing to Helio

Thanks for your interest in contributing. This document covers how to get set up, the standards we hold code to, and what to expect from the review process.

## Getting Started

See the [README](README.md) for prerequisites and instructions on running the frontend and backend locally.

Before starting work on anything non-trivial, open an issue or comment on an existing one so we can align on approach before you invest time in implementation.

## Workflow

1. Fork the repo and create a branch (see **Branch names and test suites** below)
2. Make your changes, keeping commits focused and descriptive
3. Ensure all pre-commit checks pass (see below)
4. Open a pull request against `main` and fill out the PR template

## Branch names and test suites

The branch name picks which tests CI runs on your pull request (HEL-2334).

| Branch name                                          | CI runs                                             |
| ---------------------------------------------------- | --------------------------------------------------- |
| `[feature\|task\|bug]/frontend/<description>/HEL-N`  | frontend checks and jest                            |
| `[feature\|task\|bug]/backend/<description>/HEL-N`   | backend compile, tests and image build              |
| `[feature\|task\|bug]/<description>/HEL-N`           | frontend and backend                                |
| `[feature\|task\|bug]/full-test/<description>/HEL-N` | everything, the browser tests included              |
| `docs/<description>/HEL-N`                           | documentation checks only; other files fail the run |
| `rc/<x.y.z>/HEL-N`                                   | everything; this is how a release is made           |

Security checks run on every branch, and the repository-wide checks on every branch but `docs/`. An unknown suite (a
typo, for example) fails with the list of valid forms. The full table of jobs is in
[`docs/ci-suites.md`](docs/ci-suites.md).

### How to choose

- Choose from the files you expect to change. If in doubt between two, take the **narrower** one: CI adds a suite by
  itself when the changed files need it, so a narrow choice is safe.
- `full-test` is the exception, not the careful default. Use it only when there is a risk that only the browser tests can
  catch: a change to the CI or test setup, to sign-in or routing, or to what the server ships with (a removed or replaced
  library). "To be safe" is not a reason.
- A `full-test` pull request must say why, in one line of its description. CI fails without it:

  ```
  Full-test reason: <which fault only the browser tests can catch>
  ```

- To check one area in the browser, ask for that part instead of `full-test`.
- A reviewer who asks for more coverage names the fault the narrower run would miss.

### Browser tests on a pull request

A pull request that is not `full-test` or `rc/` runs browser tests only in part:

- the browser tests it adds or changes, with the rest of their area;
- the tests that use a helper it changes;
- the area of each `browser:<area>` label. The areas are listed in [`docs/ci-suites.md`](docs/ci-suites.md#areas).

Set the label when you open the pull request. A label added later starts nothing by itself: use "Re-run all jobs", or
push again.

A **new browser test file needs a row** in `e2e/areas.tsv` (`<file>`, a tab, `<area>`, sorted by file name). CI fails
without it.

## Code Standards

### General

- Optimize for readability and performance — they're usually not in conflict
- Keep changes focused; avoid unrelated refactors in the same PR
- Prefer small, composable units over large files or functions. Soft budgets: **~250 lines per source file**, **~80 lines for an aggregator/index file**. A change that pushes a source file past ~400 lines splits it in the same PR, as does a change that grows a source file already over the limit (see **Follow-ups**, rule 1); over-limit files a PR does not grow are the file-length cleanup epic's backlog
- Never commit secrets, credentials, or `.env` files

### Comments

A comment costs a reader's attention every time they pass it, and it is the one
part of the file the compiler never checks. Write the ones that carry something
the code cannot, and leave the rest out.

- **The test before you write one: could a competent reader derive this from the code itself?** If yes, delete it — the code is the better version of that sentence. A comment that restates the line below it is not neutral; it is a second thing to keep in sync
- **Write, in rough order of worth:** _hazards_ (ordering traps, precedence, "this must be mounted before X"), _contracts_ (an invariant a caller depends on that the signature does not express), and _why_ (the reason, the tradeoff, the alternative you rejected). The `HEL-364` route-mounting note in `ApiRoutes.scala` is the model: it explains a shadowing hazard that no amount of reading the routes reveals
- **Don't write:** a restatement of the next line; a short label naming the thing beneath it (`// Clear the input`, `// Past should be unchanged`); commented-out code — git remembers it for you
- **Prefer explaining _why_ a value or ordering is what it is over restating _what_ it is.** The explanation survives a change; the restatement silently stops being true

**Ticket references.** Prefixing a comment with `HEL-N` is worth doing — it is
how a future reader finds the discussion behind a decision. But **the id must
never carry the payload**: state the decision inline as well. Nothing downstream
resolves it for you, and a reader who cannot reach Linear (or reads this in a
diff, a PR review, or a code-search result) gets nothing from a bare pointer.

```scala
// Good — the reason survives without leaving the file
// HEL-364: mounted ahead of PanelRoutes so the literal "/panels/bound" path is
// never shadowed by PanelRoutes' `path(PanelIdSegment)`.

// Bad — the reader has to go somewhere else to learn anything
// See HEL-364.
```

**Section dividers** (`// ── Foo ─────`) are justified only in genuinely large
files — roughly 1,000 lines and up — where they measurably cut the cost of
finding a section. In a normal-sized file they are noise; if you feel you need
them to navigate, the file wants splitting instead (see the size budgets above).

**Tests are held to a stricter line than production code.**

- The test name carries the intent. If you need a comment to say what a test does, rename the test
- No step narration (`// Clear the input`, `// Restore original name`) and no restating an assertion in prose
- What _is_ worth a comment in a test: why a fixture has this particular shape, why an ordering matters, or why an assertion is deliberately loose

**Scaladoc / JSDoc** on exported and public surface is encouraged and exempt from
the brevity pressure above — it documents a contract for callers who will never
read the implementation.

### Imports & Qualifiers

- **Always import at the top of the file; never inline a fully-qualified name when an `import` would do.** Inline FQNs (`com.helio.domain.PanelId(...)`, `spray.json.JsObject`, `java.util.UUID.randomUUID()`) make code noisier and harder to grep
- Prefer wildcard imports for tight, cohesive packages (`spray.json._`, `com.helio.domain._`); use explicit imports for everything else
- A single-use import scoped inside a companion object or function is the only place an "inline-ish" qualifier is acceptable — and only when widening the file's top-level import scope would cause real coupling

### Frontend (React / TypeScript / Redux)

- Use Redux for shared app state; keep components primarily presentational
- Move reusable behavior into hooks, selectors, or utilities
- Avoid `any` — use proper types or `unknown` with narrowing
- Write Jest tests for components, hooks, selectors, and reducers
- Test behavior, not implementation details

### Backend (Scala / Pekko HTTP)

- Keep actor and service boundaries explicit
- Never block actor threads with synchronous I/O
- Isolate infrastructure concerns behind reusable interfaces
- Write ScalaTest coverage for domain and service logic
- Wrap path-extracted IDs into value-class types (`DashboardId`, `PanelId`, etc.) at the **route boundary** via `PathMatcher1[T]` segments; repositories and services accept value-class IDs only — never raw `String`
- Per-domain JSON formatters live under `com.helio.api.protocols`; the aggregator `JsonProtocols` only mixes them in. Don't add new formatters to the aggregator directly

#### ACL triad for repository reads

Every repository that exposes a per-id read MUST choose one of three flavors explicitly:

| Method                    | SQL shape                                                           | When to use                                                                                                                                                                     |
| ------------------------- | ------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `findById(id, callerOpt)` | `WHERE id = ? AND (owner_id = ? OR EXISTS(resource_permissions …))` | Routes that honor sharing grants (dashboard + panel reads)                                                                                                                      |
| `findByIdOwned(id, user)` | `WHERE id = ? AND owner_id = ?`                                     | Mutation paths (delete, update, refresh) and any route where shared access is semantically wrong                                                                                |
| `findByIdInternal(id)`    | `WHERE id = ?` — no ACL                                             | Privileged internal callers only: `ResourceTypeRegistry` owner-resolvers, background pipeline steps. Every callsite MUST have a comment explaining why it is safe to bypass ACL |

**Existence-not-leaked semantics**: `findByIdOwned` (and `findById` for no-grant callers) returns `None` for a cross-user ID. Services map `None → 404 Not Found`, never `403 Forbidden`. This hides resource existence from unauthorized callers. The 403 status is reserved for cases where the resource is visible (the caller has a sharing grant) but the requested operation is not permitted for their role (e.g., a viewer-grant user attempting a mutation).

#### Database transactions & RLS context

All database access goes through `DbContext` — **never call `db.run(...)` directly in a repository**. `DbContext` wraps every action in an explicit transaction and sets the `app.current_user_id` Postgres session variable before running the action:

- `ctx.withUserContext(userId)(action)` — sets the variable to the caller's user id. Use for user-visible reads and writes where RLS policies should apply.
- `ctx.withSystemContext(action)` — sets the variable to `"system"`. Use for internal/privileged actions that must bypass user-scoped RLS, background jobs, and any call site where no `AuthenticatedUser` is available.

**Why `SET LOCAL` (not `SET SESSION`)**: `set_config('app.current_user_id', value, true)` is transaction-scoped. When HikariCP recycles a connection back to the pool the variable is automatically cleared, preventing user-id leakage across requests.

**Nested transactions are safe**: Slick's `.transactionally` on an action that is already inside a `withUserContext`/`withSystemContext` call becomes a Postgres savepoint; the outer transaction — and its `SET LOCAL` — remain in effect.

#### Role split: helio_app vs helio_privileged (HEL-272)

`DbContext` manages two physically separate HikariCP connection pools:

| Pool            | PostgreSQL role                | RLS behavior                              | Used by             |
| --------------- | ------------------------------ | ----------------------------------------- | ------------------- |
| App pool        | `DB_USER` (non-BYPASSRLS)      | RLS policies are evaluated on every query | `withUserContext`   |
| Privileged pool | `helio_privileged` (BYPASSRLS) | RLS policies are skipped entirely         | `withSystemContext` |

`helio_privileged` is created by Flyway migration V34 with `BYPASSRLS` and
granted to `DB_USER` so that `SET ROLE helio_privileged` works from the
app's login credentials. **Never call `db.run` on the privileged pool directly**
— always go through `withSystemContext`.

**FORCE ROW LEVEL SECURITY**: All nine ACL'd tables use `FORCE ROW LEVEL
SECURITY` (V35 + V36), which means the table owner cannot bypass policies
on the app pool. The only way to bypass is to hold the `helio_privileged` role
(which requires `BYPASSRLS`). This prevents the common RLS footgun where the
table owner silently sees all rows even on the non-privileged connection.

**Adding a new ACL'd table**: Any new table that holds user-owned data must:

1. Add `ENABLE ROW LEVEL SECURITY` + `FORCE ROW LEVEL SECURITY` in its
   migration.
2. Add policies covering at minimum SELECT and INSERT (and UPDATE/DELETE if
   applicable).
3. Add the table name to the `rlsTables` allowlist in `RlsPolicyGuardSpec` —
   the guard spec will fail CI if this step is missed.
4. Add `idx_<table>_owner_id` if the policy predicate references `owner_id`
   directly (see V37 for the pattern).
5. If a column of the table references `users`, add a seed row for it in
   `everything()` in `scripts/dev-data/selftest/seeds.mjs` (not needed for a
   reference declared `ON DELETE SET NULL`). Without one the dev-data teardown
   self-test (`npm run selftest:dev-data`) fails CI's `hygiene` job.

### API Contracts

- Define request/response shapes in `schemas/` (JSON Schema 2020-12)
- Keep schema changes in the same PR as the code that uses them
- Validate all inputs at service boundaries

### Documentation

Docs are read by operators tuning the thing they describe, so a wrong number there is a wrong decision later.

- Ground every factual claim about deployed or runtime configuration in the file that **sets** it — `.github/workflows/cd-*.yml`, `infra/deploy-backend.sh`, `application.conf` — and name that file in the text so the next reader can re-verify it
- **Separate what a ticket _describes_ from what it _asks for_.** A ticket's requirements are authoritative — that is the whole point of a ticket, and a value it tells you to set is the work, not an error to correct. But a value it states in passing as background is only what someone believed when they wrote it, and carries no more authority than any other prose. Repeating a described value into a doc without checking it against the repo is how a wrong number gets laundered into an authoritative-looking place
- If a described value and the repo disagree, that is a **question, not a verdict**: either the doc is stale, the repo drifted, or the ticket means to change it. Say which, and if you cannot tell, ask rather than silently picking one
- When a value moves, update every place that asserts it in the same change — `grep` for the old value, don't assume you know where it appears
- Prefer describing _why_ a value is what it is over restating the value. `max-instances` is capped because the privileged DB pool exhausts the instance's connection budget; that explanation stays true across a retune, the bare number does not

### Dependency & CVE hygiene

Dependabot cadence, the CI CVE gate (osv-scanner backend / audit-ci frontend),
the auto-merge policy, how to add a justified suppression, the SLA for new
alerts, and the manual triage runbook all live in
[`docs/dependency-management.md`](docs/dependency-management.md) — see that
doc rather than reading the workflow YAML directly.

### Feature flags (HEL-2216)

To turn a feature on or off for a group of users (a tier), or to add a flag, see
[`docs/feature-flags.md`](docs/feature-flags.md). The backend decides and refuses; the frontend only checks a boolean.

### Credential handling in delivery evidence (HEL-846)

Delivery agents legitimately mint real credentials to drive live end-to-end
verification — that realism is why those runs catch defects green test
suites miss. Two obligations follow, both mandatory:

1. **Redact before committing.** Any credential, token or secret minted for
   a live verification run is redacted from the transcript **before** that
   transcript is committed — never after.
2. **Revoke when the run ends.** The same credential is revoked once the
   verification run is finished, regardless of whether it was redacted
   correctly. Prefer a short-lived or narrowly-scoped credential for
   verification runs where the API allows it, so a leak's blast radius is
   smaller by construction.

**The mechanical backstop for the first half:** `check:no-credential-leak`
(`scripts/check-no-credential-in-agent-surface.mjs`) scans every file under
`openspec/` and `docs/` — the trees delivery agents actually write
evidence into — for a vendor-prefixed credential shape (`helio_pat_`/
`sk-ant-` + ≥20 token characters) or a high-entropy value assigned to an
identifier ending `KEY`/`SECRET`/`TOKEN`/`PASSWORD` (≥32 base64/hex-alphabet
characters). It runs in `.github/workflows/ci.yml` (merge-blocking, cannot be
bypassed with `git commit -n`) in addition to `.husky/pre-commit`.

**The standing convention — make a fake secret look fake.** A file that must
quote a credential-shaped value (a fixture, a redacted transcript excerpt, an
illustrative example) satisfies the gate one of two ways:

- Carry one of the documented synthetic markers, case-insensitively, with
  `_` normalized to `-` first: `not-a-real`, `should-never`, `should-not`,
  `dummy`, `placeholder`, `fake`, `example`, `redacted`, `replace-with`,
  `synthetic`, `xxxx` — or be the empty string or all zeros.
- Or elide the value entirely (e.g. "planted `helio_pat_` + 64 hex-shaped
  characters (elided)").

**This is a standing, repo-wide constraint from HEL-846 onward, not just
guidance for this one ticket:** every file under `openspec/` or `docs/` —
including every future evidence file, review report and archived
transcript — that quotes a credential-shaped value must either carry one of
the markers above or elide the value. This is what makes it true that no
future evidence file will ever need an entry added to the gate itself: the
gate's exemption path is a convention an author follows, never an allowlist
someone edits.

This rule lives here, in `CONTRIBUTING.md`, deliberately — **not** in
`.concertino/` or `scripts/concertino/`. Those directories are Concertino
render targets: `concertino sync` regenerates them from the upstream
Concertino repo, and a local edit there is silently erased by the next sync
(see this repo's own `CLAUDE.md`, "`scripts/concertino/` is a render
target"). `CONTRIBUTING.md` is tracked, durable, and already named in
`CLAUDE.md` as a canonical standard delivery agents are bound to read.

## Pre-Commit Policy

Husky runs the following automatically on every commit — fix failures before pushing:

```bash
npm run lint               # ESLint (zero-warnings)
npm run typecheck          # tsc --noEmit against frontend/tsconfig.json
npm run format:check       # Prettier
npm run check:schemas      # JSON Schema ↔ Scala protocol parity
npm run check:openspec     # OpenSpec hygiene
npm run check:scala-quality # No inline FQNs; file-size soft budgets
npm run check:no-credential-leak # Credential-shaped strings in agent/delivery surfaces (HEL-846)
npm run check:test-rules   # New and removed tests against the Test rules (HEL-2305)
npm test                   # Frontend Jest suite
```

**Jest doesn't check types (HEL-2302).** Separate checks do, in the hook and in CI: `npm run typecheck` (`frontend/src`
and the Vite configs), `npm run check:helio-mcp-types` (`helio-mcp`) and `npm run check:e2e-types` (`e2e`, `scripts/`
and the Playwright configs). `scripts/type-check-coverage.test.js` fails when a tracked TypeScript file is in none of
them.

**Report-only commits (HEL-2298).** When every path that differs from HEAD is a report file under `openspec/changes/`
(`.md .txt .json .jsonl .yaml .yml .csv .tsv .log .png .diff .patch`), the hook runs five checks and stops:
`check:test-rules`, `check:openspec` and `check:no-credential-leak`, which read those files, and `check:repo-integrity` and
`check:spec-structure`, which do not (they are cheap checks of the repository and the specs that always run).
`scripts/precommit-scope.mjs` decides; any other file, a rename into or out of the folder, a merge in progress or any
error runs everything, and CI always runs everything. It compares with HEAD, so a report amended onto a code commit
skips the code checks too (`npm run selftest:precommit-scope` tests the decision). A new hook check that reads
`openspec/changes/` goes above the exit and into `ALWAYS_RUN` in `scripts/check-precommit-ci-parity.mjs`. That guard
allows the hook only these lines, comments aside: `set -e` before the first check, `npm run <name>` or `npm test`, and
the one report-only block. A condition, `|| true` or any other line fails it.

**sbt hang-diagnostics selftest (HEL-2298).** CI runs `selftest:ci-sbt` in `backend-compile`: on every push to `main`,
and on a pull request (which runs the backend suite) only when it changes a file listed in
`scripts/ci-sbt-selftest-needed.mjs` (`COVERED`). A new
script that the selftest starts or sources must be added there.

The `check:scala-quality` script enforces the **Imports & Qualifiers** rule mechanically — any inline `com.helio.X`, `spray.json.X`, `java.sql.X`, `java.time.X`, `java.util.X` (e.g. `java.util.UUID`), any `scala.X` (e.g. `scala.util.Try`, `scala.collection.mutable.X`), `org.apache.pekko.X`, etc. that isn't a top-of-file `import` or a `package` declaration will fail the commit. The file-size warnings (~250 lines per source, ~80 for aggregators) are informational for the script, not for you: the ~400-line limit still binds (see **Follow-ups**, rule 1).

Backend tests are not in the Husky chain by default — run them yourself before pushing backend changes:

```bash
cd backend && sbt testFull
```

Use `testFull`, not bare `sbt test`: sbt 2 caches `test` results, so a repeat run with no source change can run zero tests and still exit 0 (see MISTAKES.md).

**Embedded-postgres test groups (HEL-924).** About 380 backend test files start embedded Postgres, and a full run starts about 960 servers (one per test class, sometimes one per test; measured in HEL-2301). `build.sbt` splits `Test / definedTests` into several forked-JVM groups (`hel924-group-N`) and caps how many run concurrently via `Global / concurrentRestrictions += Tags.limit(Tags.ForkedTestGroup, ...)`, so at most a handful of embedded Postgres instances start at once instead of one per suite in parallel — the earlier behavior could launch 100+ concurrently and produce spurious timeouts/failures unrelated to any code change (a different suite failing on every otherwise-identical re-run). Tune for a different machine via env vars before invoking `sbt testFull`:

```bash
HEL924_TEST_GROUP_COUNT=8 HEL924_TEST_GROUP_CONCURRENCY=4 sbt testFull   # count default 8; concurrency unset = serial locally, CI sets 2
```

If `sbt testFull` still produces a failure that a second, immediate, unchanged re-run does not reproduce, that is environmental flakiness, not a regression — re-run before trusting a red result, and consider lowering `HEL924_TEST_GROUP_CONCURRENCY` on a busier machine (e.g. several concurrent delivery worktrees).

**Start embedded Postgres only via `VerifiedEmbeddedPostgres.start` (HEL-1445, HEL-1474).** A backend spec must never call the zonky builder's `start()` (or the static `EmbeddedPostgres.start()`) itself: wrap the builder as `VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder()...)`, which verifies the instance reached its own cluster after a port collision. `EmbeddedPostgresStartGuardSpec` enforces this by scanning every test source and fails naming each offending file, so a direct start fails the suite.

**Each class gets a copy of a migrated database (HEL-2301).** `start` does not run `initdb`: each test process migrates one cluster on first use, stops it cleanly, and copies that data folder for every start (`PreparedCluster`). The class still has its own server, roles, settings and rows, and its own `migrate()` call applies nothing. The prepared folder is never reused by another process, so a changed migration is always picked up; a folder whose server did not shut down cleanly is never copied; each copy is deleted on `close()`.

- **Use `start`** (the default) when the first thing done to the database is a complete migration of database `postgres` by user `postgres`.
- **Use `startEmpty`** when the test migrates to a chosen version first, migrates as another role or into another database, needs a server without Helio's schema (Postgres as an external SQL source), or needs its own `initdb` settings. Add the file and its reason to `EmptyClusterList`.
- **The trap:** on a copy, a staged migration (`target(...)`) does nothing, so its test passes without testing anything. The same goes for anything a test does "before the migration", such as creating a role with other attributes. `EmptyClusterGuardSpec` fails on an unlisted or stale `startEmpty` and on `target` without it; it cannot see every case, such as a partial migration from a filtered set of files.
- `PreparedClusterEqualitySpec` compares a copy with a database migrated from empty, `PreparedClusterIsolationSpec` checks that nothing passes from one class to the next, and `PreparedClusterSpec` plants build faults.

**Route-test request timeout (HEL-1228).** Pekko's route testkit fails any request slower than its 1-second default `RouteTestTimeout` ("Request was neither completed nor rejected within 1 second"), which a cold JVM or a loaded runner reaches on correct code. Every backend spec therefore obtains the testkit by mixing in `com.helio.testkit.HelioRouteTest` (never `ScalatestRouteTest`/`RouteTest` directly), which supplies one explicit 15-second `RouteTestTimeout`; `RouteTestBaseGuardSpec` fails `sbt testFull` naming any spec that bypasses it. The 15s bounds _harness_ latency only. It is not a performance check, so a spec that asserts latency must measure it itself (`System.nanoTime`) with its own bound, and a spec that needs a different harness bound overrides `routeTestTimeout`.

`git commit -n` (skip hooks) is available for emergencies only. Any bypassed checks must be fixed in the next commit.

## Local resource caps (HEL-1442)

Several delivery lanes share one dev machine, and every default below scales with core count or RAM. On 2026-10-09
two husky pre-commit `npm test` runs (jest's default of cores-1 = 11 workers each, ~12 GB each, measured) plus a build
on a 12-thread / 62 GB box OOM-killed the desktop session. **CI's worker counts are the hard cap for local runs**,
sized so three lanes fit comfortably. The caps apply only when the `CI` environment variable is unset or empty (any other value, including `CI=false`, counts as CI and leaves the shell uncapped); with `CI` set the
effective jest, Playwright and sbt configuration is byte-identical to before (one exception to the first rule, the sbt
JVM's cap, is described below the table; it changes no CI value). Production artefacts (Dockerfile,
Cloud Run flags, the assembled jar, the frontend build) are not touched.

| Entry point                                                    | Local default                                                                                         | CI value                                                           | One-off override                                                                                                                          |
| -------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------ | ----------------------------------------------------------------------------------------------------------------------------------------- |
| jest (root + `frontend/`, so the pre-commit hook's `npm test`) | `maxWorkers` 3, `workerIdleMemoryLimit` 1.5GB, `cacheDirectory` `<checkout>/.jest-cache` (gitignored) | jest default (cores - 1 = 3 on the 4-vCPU runner), cache in `/tmp` | `HELIO_JEST_MAX_WORKERS=<n>`; a CLI `--maxWorkers=<n>` also wins                                                                          |
| Playwright (`npm run e2e`)                                     | `workers` 2                                                                                           | 2                                                                  | `HELIO_PLAYWRIGHT_WORKERS=<n>`; a CLI `--workers=<n>` also wins                                                                           |
| forked `sbt testFull` JVMs and the forked `sbt run` JVM        | `-Xmx3g`                                                                                              | none (JVM default, 1/4 of the runner's RAM)                        | `HELIO_TEST_JVM_XMX=<N>m` or `<N>g`                                                                                                       |
| forked test-group concurrency                                  | 1 (serial)                                                                                            | 2                                                                  | `HEL924_TEST_GROUP_CONCURRENCY=<n>` (the existing override; predates this change, so unlike the others it silently ignores a non-integer) |
| sbt server JVM                                                 | 6g from `backend/.sbt-heap.flags`; the official runner passes its own 1g, which wins                  | `security` 1g, `backend-compile` 6g, legs 3g, e2e 2g, image 4g     | `sbt -J-Xmx<size> …` or `JAVA_TOOL_OPTIONS=-Xmx<size>`                                                                                    |

**The sbt JVM** loads the build and runs the compiler. Its cap is a JVM flags file, `backend/.sbt-heap.flags`
(`MaxHeapSize=6g`), named in `backend/.sbtopts` (HEL-2337). It is the one cap with no `CI` test: every CI job and the
image build pass their own value or get the runner's (`security`: 1g), and that wins. 6g is the heap only; a clean compile
of everything reached about 7.1 GB resident. The JVM reads the file before `JAVA_TOOL_OPTIONS` and the command line, so
any `-Xmx` wins (`MaxRAMPercentage` does not override the file). Keep `-Xmx` and `MaxRAM` out of `.sbtopts`: the official
runner would drop its own 1g, which changes the `security` job. `SbtHeapCapSpec` guards this.

To override it:

- `sbt -J-Xmx<size> …` works with every runner. `JAVA_TOOL_OPTIONS=-Xmx<size>` does too, for a command you cannot add an
  argument to.
- `SBT_OPTS`: sbt-extras ignores it in `backend/`. The official runner uses it, but only as `SBT_OPTS=-Xmx3g`. The form
  `-J-Xmx3g` there stops the JVM (`Unrecognized option`).
- The official runner applies its own 1g when it finds no memory setting.
- With the official runner a plain `sbt` leaves a server running, which keeps the heap it started with. Run `sbt shutdown`
  first, or pass `--server`, so the override is used.

Rules for these settings: an invalid override value (`HELIO_JEST_MAX_WORKERS=abc`) throws and names the variable; it is never
silently ignored or uncapped. A one-off override only affects that invocation. Expect the pre-commit hook to be about 8-11 s
slower than uncapped (the frontend jest step: ~40 s -> ~49 s measured), in exchange for ~60% less peak memory per run
(11.4-12.0 GB -> 4.1-4.9 GB). If you add a new local test/dev entry point that spawns workers or a JVM, cap it the same
way (gate on `CI`, omit the key rather than set it to CI's value, and add the override row here).

## Dev proxy and streamed responses (HEL-1643)

`npm run dev` and `vite preview` (so `e2e:prod-build` too: it is not a proxy-free path) forward `/api` and `/health`
through Vite's proxy (`frontend/vite.config.ts`). Two behaviours matter when live run status looks broken locally:

- **A `502` from `/api/pipelines/:id/run-events` with no backend log line is Vite's own answer**, not a server defect.
  http-proxy answers `502` itself whenever the upstream request errors before response headers were sent: a backend
  restart (ECONNREFUSED while the run-status fanout retries with 1 s, 2 s, 4 s, ... backoff), or an idle stream the server
  closed (headers are only flushed with the first body byte). The backend sends an SSE comment frame when a subscription opens
  (so the proxy flushes headers at once) and every 15 s after, below Pekko's 60 s idle-timeout.
- **An upstream drop after headers used to hang the browser's stream** (no end, no error): the proxy never ended the
  browser-side response. `frontend/src/devProxy/abortOnUpstreamDrop.ts` destroys it when the upstream closes incomplete, so
  the drop is a network error the run-status clients already retry. To see it, run
  `node frontend/scripts/dev-proxy-drop-probe.mjs [destroy|end-socket]` (loads the real proxy config against a fake upstream
  on free ports; exit 0 when the client observed the drop, 1 on a hang).

## Frontend CI jest timing capture (HEL-1601)

Each leg of the CI `frontend-jest` job (HEL-2076: jest runs as 3 shards, `HELIO_JEST_SHARD=<i>/3`) records per-test timing and 1 Hz runner load around its `npm test` step, to locate an
intermittent ~1 s main-thread stall (the HEL-1596 flake) after the fact. The capture changes no test, worker count,
retry, timeout or `CI=true` value: the jest configs only gain a reporter when `HELIO_JEST_TIMING_DIR` is set, and only
the workflow sets it. It is uploaded as one artifact per leg, `jest-timing-shard-<1|2|3>-<run attempt>`, on every run, passing or failing,
with `retention-days: 14`. The same table is appended to each leg's step summary. A stall is in the one leg whose
shard held that test; download all three to compare.

Read it:

```bash
gh run download <run-id> -n jest-timing-shard-1-1 -D /tmp/jest-timing   # one leg; add -R matto00/helio outside the checkout
node scripts/jest-timing-report.cjs /tmp/jest-timing --top 20    # --markdown for the step-summary form
```

The reader prints the slowest test cases (duration, start offset from the first record, suite label, file, name,
status) and, under each, the load samples overlapping that test: peak `steal`, `iowait` and user+system CPU, and the
lowest available memory. A stall shows as a test whose duration is far above its normal baseline (compare against a
passing run's artifact) with high CPU or steal, or low memory, in its window.

Files in the artifact (all newline-delimited JSON, timestamps are epoch milliseconds on one clock):

- `jest-timing-root.ndjson`, `jest-timing-frontend.ndjson`: a `run` header, one `case` record per test (`file`,
  `name`, `status`, `duration`, `start`, `end`; `approx: true` when jest gave no start time), one `file` record per
  test file (`start`, `end`, `runtime`, `setupFilesEnd` - time outside any test case, such as module load, shows here)
  and a `done` record.
- `load.ndjson`: one line per second with `t`, CPU percentages since the previous sample (`user`, `system`, `iowait`,
  `steal`, `idle`), `procsRunning`, `load1`, `memAvailableMb` and `swapUsedMb`.
- `sampler.log`: the sampler's own stderr.

The sampler (`scripts/ci-load-sampler.cjs`) stops itself after 540 s (9 min, under the leg's 10 min timeout), so for
a hung run the load data ends there. To try it locally (this keeps the local caps in force):
`HELIO_JEST_TIMING_DIR=/tmp/jest-timing npm --prefix frontend test -- --testPathPatterns=<file>`; opting in swaps an
agent session's `agent` reporter for `default`.

## Test rules

The owner's six rules (2026-12-27). They are stated only here.

1. **Use the cheapest test that can catch the fault.** A new browser test carries a label that says why it needs a
   browser: `@flow`, `@layout`, `@colour`, `@focus` or `@browser`.

   _Example:_ a helper that adds up a total wrongly is caught by a jest test. A card that overflows its column needs a
   browser: `test("card stays in its column", { tag: "@layout" }, async ({ page }) => { ... })`.

2. **One theme and one size, except for colour tests and width limits.** The second theme and the extra sizes run
   nightly.

   _Example:_ a sidebar test runs in one theme at one width. A chart colour test checks light and dark. A layout that
   changes at 768px is checked at 767px and 768px.

3. **A ticket adds at most 45 seconds of browser test time, and a whole CI run stays under 350 runner minutes.**

   _Example:_ two new browser tests of about half a minute each are over the ticket's limit, so one of them has to
   become a jest test.

4. **Extend an existing test before adding a file. Name browser files by feature, not by ticket.**

   _Example:_ a new sort order gets a step in the list page's existing spec. A new file is `e2e/pipeline-sorting.spec.ts`,
   not `e2e/hel1234-sorting.spec.ts`.

5. **A fix's proof becomes a permanent test only if the fault could come back.**

   _Example:_ a probe that showed a one-off data repair worked can't fail again, so no test is kept for it.

6. **Any ticket may remove a test if the PR names the test that still catches the fault and shows it failing on a
   deliberate fault. Tests for sign-in, permissions, row-level security, secrets, billing and data loss need the owner's
   yes.**

   When no test can survive (a feature deleted or a change reverted), the PR says `behaviour removed: <what>`
   instead. Reviewers must check that it is true. Tests of the six protected subjects still
   need the owner's yes. The check can't judge a note or reliably spot a protected subject.

   _Example:_ a browser test of a required form field is removed. The PR names the jest test of that field and links its
   red run with the validation taken out.

### Notes on the check (not rules)

`npm run check:test-rules` runs in the commit hook and in CI's `hygiene` job (`docs-checks` on a `docs/` branch). It
judges only what a change adds or removes: locally the staged files against the merge base with `origin/main`, in CI the
commit against its first parent. Existing files are left alone. To compare two commits:
`node scripts/check-test-rules.mjs --base <ref> --head <ref>`.
The numbers and labels are in `test-rules.json`, and the check fails if this section states others.

- A test is **new** or **removed** only if it can't be paired with one on the other side, so a moved, split or reworded
  test is neither. Changing a browser test into a jest test removes the browser test.
- A test retitled and edited in the same file is paired too, when 85% of the lines of both versions are shared, or half
  are shared and either 85% of the old lines are kept or the title is nearly the same (80% of the words; a body of three
  lines or fewer pairs only this last way). Each such pair is printed as a note with both titles: read it and check that
  the same fault is still caught.
- The labels: `@flow` several pages through the real backend, `@layout` real sizes, `@colour` colour, `@focus` focus,
  `@browser` storage, timing or network.
- Proof that doesn't become a test (rule 5) is saved with the ticket.
- The nightly run of rule 2 is `e2e-slow.yml` (`docs/nightly-browser-checks.md`; an `rc/` pull request runs the same
  copies): use `cells` or `cellsWhere` from
  `e2e/support/nightly.ts` and tag the test `@nightly`. No check of the two time limits is built yet (HEL-2307).

**Answering a finding**

- **label:** add the tag to the test or to a `describe` around it. With `@prod-build`: `{ tag: ["@prod-build", "@browser"] }`.
  A new spec file that only calls a shared suite holds no test the check reads: put the call in
  `test.describe("...", { tag: "@layout" }, () => { ... })`. A moved or split file is usually left alone; a
  split into a new shared suite, or one that puts a list entry that left one file into two places, asks for one label.
- **name:** rename the added file or folder under `e2e/` after the feature. A renamed or split file is a new name too.
- **loop:** run one theme and one size, or write `// sweep: <at least three words>` on the loop's line or in the comment
  above it. A loop over themes alone needs no comment on a `@colour` test.
- **removal:** name the survivor in `openspec/changes/<name>/removed-tests.json`. A PR without an OpenSpec change uses
  `openspec/changes/archive/<date>-<name>/removed-tests.json`. The survivor must exist after the change. A deleted test
  file in which the check reads no test is one removed test titled `(whole file)`.
  A survivor must be a test the check can read, so a case registered through a helper call or living in a
  `*.selftest.*` script can't be named.
  A skipped, `fixme` or ignored test can't be named either.
  Under rule 6's note, the entry is `{ "removed": [...], "behaviour removed": "<what>" }`, with no `survivor` or
  `fault`. The check prints every note it accepts.
- **parse:** fix the named file. A file that can't be read on the base side, which your change can't fix, only gets
  a warning: it counts as holding no test.

```json
[
  {
    "removed": [{ "file": "e2e/form.spec.ts", "title": "a required field blocks submit" }],
    "survivor": {
      "file": "frontend/src/features/forms/Form.test.tsx",
      "title": "blocks submit when empty"
    },
    "fault": "removed the required check; red run in openspec/changes/form-tests/evidence/red.txt"
  }
]
```

Don't name a survivor that isn't one.

**What the check can't see** (reviewers do):

- whether a label, a reason, a survivor or a `behaviour removed` note is true, or whether a test is for one of rule 6's
  protected subjects;
- tests registered through a helper call (`family("...") {`, `rejected(...)`, `behave like ...`), and removed cases in a
  `*.selftest.*` script;
- a test emptied, skipped or excluded by `testIgnore`; a list of cases that got shorter;
- the same check written out twice instead of looped; a list imported from another file under a neutral name;
- a title that moved to an unrelated test;
- a test replaced by a very similar one (one assertion changed or dropped, or a new case copied from a removed one):
  the two are paired as one test, so nothing asks for a survivor. Only the note shows it;
- a new test that calls an existing helper with a theme or size loop in it, and a new call to a shared suite in a
  file that already exists;
- a `while` loop, and a `.map` whose callback isn't written in place or has no `await`
  (`Promise.all(THEMES.map((t) => check(page, t)))`);
- an existing test that loses its label;
- a test file that isn't TypeScript, JavaScript or Scala (`backend/project/test_gen_test_suite_weights.py`).

## E2E latency tests: the `@prod-build` tag (HEL-1691)

The e2e suite runs against the Vite **development** build, whose React runtime alone costs about 60% of a draft edit on a CI
runner. A test that asserts a latency budget opts in to a **production build** with the `@prod-build` tag; no flag or
config entry is needed. A new one also carries its label from **Test rules**:

```ts
test("...", { tag: ["@prod-build", "@browser"] }, async ({ page }) => { ... });
```

`HELIO_E2E_PROD_BUILD` picks the projects, never a flag: unset, the only project is `dev` (every test except the tagged ones);
set to `1`, the only projects are `prod-build-guard` (fails closed unless the server serves a production build) and `prod-build`
(only the tagged tests, service workers blocked). In CI the tagged tests run in the dedicated `e2e-prod-build` job, not in a shard
leg. `npm run check:e2e-prod-build-projects` (and its `:selftest`) fails when a tagged test would run on the dev server or an
untagged test in the prod-build job. The first user is the burst test in `e2e/hel1631-draft-mode-burst-discard-save.spec.ts` (cited by its title,
"a burst of client-evaluable edits sends no request ..."); `e2e/hel1632-live-output-baseline-burst-and-stale.spec.ts` and the three main-thread
probes in `e2e/hel1683-regex-main-thread-*.spec.ts` (HEL-1816) use it too; budgets are never relaxed by moving a test to the tag.

Locally, `npm run e2e` runs the dev-server suite and `npm run e2e:prod-build` builds the frontend, serves it with `vite preview`
on `DEV_PORT`, runs the tagged tests and stops its own preview server on every exit path. The port must be free: in a lane stop
the dev server first with `scripts/concertino/stop-servers.sh <WORKTREE_PATH> <DEV_PORT> <BACKEND_PORT>` (which also stops the
backend, so start it again) or set `DEV_PORT` to a free port. The full local suite is both commands.

## Follow-ups

A follow-up is a gap, defect or idea found while working a ticket that the ticket's own acceptance criteria do not
cover. These five rules (owner, 2026-12-02; rule 5 replaced 2026-12-21) say where it goes. They are binding for every
agent and are stated only here.

1. **Fix it now.** Lint errors, scan findings and file-length issues are fixed in the current PR, never filed as
   follow-ups. A change that pushes a file past the line limit gets split in the same PR. Files already too long are
   covered by the file-length cleanup epic. The limit applies to source files; Markdown docs are not source files. A file
   already over the limit that the PR does not grow is the epic's. One the PR grows is split in the PR.
2. **Size in Concertino rounds.** A round is one executor fix plus evaluator re-check cycle. 1 or 2 rounds goes in the
   current PR (especially on the same code). More than 2 becomes a follow-up linked to the ticket that found it: the
   `Follow-up` label and a `relatedTo` link to that ticket (see `.claude/commands/linear-create-ticket.md`).
3. **Placement ladder** (stop at the first fit): blocks the current release goal, so the current version; polishes or
   fixes something shipped, so the next minor; new capability or bigger rework, so a later major; unclear, so the plain
   backlog with no project, skimmed weekly. Readiness and security follow-ups (hardening, scans, release hygiene) go in
   the standing Readiness project, "Helio — Platform Readiness". The ladder is for follow-ups that are not parked (rule 5).
4. **Assigned queue first.** Follow-ups that are not parked are picked up right behind the assigned queue. Only a
   follow-up that blocks a release goal can jump ahead.
5. **Park the small ones.** A follow-up with Low or no priority gets both labels, `Follow-up` and `parked`. It is a
   standalone ticket with no parent. A bug, or a follow-up at Medium or above, gets `Follow-up` only and is placed by
   rule 3. Agents never pick up a parked ticket and never remove the label. The owner reviews the parked tickets once a
   month (`concertino report parked` lists them), and either takes the label off one to have it worked, or closes it.
   No follow-up is closed for age alone. `ticketProvider.followUpPolicy` in `concertino.config.json` holds the label
   rules, and Concertino refuses to start a parked ticket.

## Pull Request Expectations

- Keep PRs reasonably scoped — one concern per PR
- Describe what changed and how you tested it (the PR template will prompt you)
- Flag anything security-sensitive or performance-sensitive explicitly
- Expect review feedback within a few days; address comments or push back with reasoning

## Reporting Issues

Use the GitHub issue templates for bugs and feature requests. For security vulnerabilities, see [SECURITY.md](SECURITY.md).

## AI Collaborators

The same standards apply to AI agents (Claude Code, Copilot, etc.) contributing to this repository. Agents must:

- Read this document before making non-trivial edits
- Follow the **Imports & Qualifiers** rule strictly — agents often inline fully-qualified names by reflex; don't
- Honor the file-size soft budgets; prefer proactive decomposition over letting a file grow
- Keep refactors **behavior-preserving**: a structural change is not the place to also fix bugs, add features, or "improve" defaults. Size a latent issue by the **Follow-ups** policy (rule 2): 1-2 rounds is fixed in the same PR as its own clearly labelled commit, so the refactor commit itself stays behavior-preserving; more than 2 becomes a follow-up
- Verify config/topology facts against the repo before writing them into a doc, even when a ticket states them plainly. A claim inherited from a ticket has not been checked by anyone — see **Documentation**
- Never use `--no-verify` to bypass a real gate failure. The only acceptable use is an environmental hook breakage (e.g., Husky cannot resolve `.git` in a worktree), and even then the situation must be called out explicitly in the commit body

## Code of Conduct

This project follows the [Contributor Covenant](CODE_OF_CONDUCT.md). Please read it before participating.
