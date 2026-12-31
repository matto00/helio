# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

> **Running in a cloud/containerized session?** See [`docs/cloud-dev-setup.md`](docs/cloud-dev-setup.md) for the one-time environment bootstrap (PostgreSQL, sbt, `.env`).

## Commands

### Frontend (run from `frontend/` or root)

```bash
npm run dev          # Start Vite dev server (proxies /api and /health to localhost:8080)
npm run build        # Production build
npm test             # Run Jest tests
npm run lint         # ESLint (zero-warnings policy)
npm run lint:fix     # Auto-fix lint issues
npm run typecheck    # tsc --noEmit against frontend/tsconfig.json
npm run format       # Format with Prettier
npm run format:check # Check formatting without modifying
```

Run a single test file (from the repo root; from `frontend/` use `npm test -- --testPathPatterns=...`). Root `npm test -- --testPathPatterns=X` does NOT narrow: its script is `node scripts/run-jest-suites.cjs` (root `jest`, then `npm --prefix frontend test`; HEL-2076), so the flag lands on the inner `npm` and the full frontend suite runs:

```bash
npm --prefix frontend test -- --testPathPatterns=dashboardsSlice
```

### Backend (run from `backend/`)

```bash
sbt run    # Start Pekko HTTP server on port 8080
sbt testFull   # Run ScalaTest suite (not bare `sbt test`: sbt 2 caches it, so a repeat run can execute zero tests)
```

The backend loads a `.env` file for environment variables (e.g. `DATABASE_URL`).

#### Production environment variables

Every backend env var (default, when required, gotchas) is documented in [`.claude/skills/helio-env-vars/SKILL.md`](.claude/skills/helio-env-vars/SKILL.md). Read it before reading, adding or changing one, and document new variables there, not here. `COOKIE_SECURE` **must be `true` in production**.

### Pre-commit hooks

Husky runs ESLint, `tsc --noEmit` (frontend type-check), Prettier, schema-drift check, OpenSpec hygiene check, Scala code-quality check, and Jest automatically on commit. Fix all issues before committing.

### Local resource caps (HEL-1442)

With `CI` unset, test and dev entry points are capped at or below CI's worker counts so three concurrent delivery lanes fit in 62 GB (the 2026-10-09 OOM: two hook `npm test` runs x 11 jest workers x ~12 GB each; see `MISTAKES.md`). `CI=true` leaves every value exactly as CI had it. One-off override: set the variable for that one invocation.

| Cap                                | Local default                                                                     | CI                                      | One-off override                                                                                 |
| ---------------------------------- | --------------------------------------------------------------------------------- | --------------------------------------- | ------------------------------------------------------------------------------------------------ |
| jest `maxWorkers`                  | 3 (+ `workerIdleMemoryLimit` 1.5 GB, cache on disk in `.jest-cache/`)             | jest default on a 4-vCPU runner = 3     | `HELIO_JEST_MAX_WORKERS=2 npm test` (or `--maxWorkers=N`)                                        |
| Playwright `workers`               | 2                                                                                 | 2                                       | `HELIO_PLAYWRIGHT_WORKERS=1 npm run e2e` (or `--workers=N`)                                      |
| forked test + `sbt run` JVM `-Xmx` | 3g                                                                                | JVM default (1/4 of the runner's 16 GB) | `HELIO_TEST_JVM_XMX=2g sbt testFull`                                                             |
| forked test-group concurrency      | 1 (serial)                                                                        | 2 (`HEL924_TEST_GROUP_CONCURRENCY`)     | `HEL924_TEST_GROUP_CONCURRENCY=2 sbt testFull` (pre-existing; non-integers are silently ignored) |
| sbt server JVM heap                | 6g from `backend/.sbt-heap.flags` (the official sbt runner sets its own 1g first) | 1g to 6g by job (see `CONTRIBUTING.md`) | `sbt -J-Xmx8g testFull` (`SBT_OPTS` is ignored or not, by runner: see `CONTRIBUTING.md`)         |

An invalid override value throws, naming the variable. Details and measurements: `CONTRIBUTING.md` ("Local resource caps") and `openspec/changes/archive/2026-10-09-cap-local-test-parallelism/measurements.md`.

### Stopping dev servers

Stop a run's servers with `scripts/concertino/stop-servers.sh <WORKTREE_PATH> <DEV_PORT> <BACKEND_PORT>`. Never write a kill loop that also kills a server's parent or grandparent (anything found via `ps -o ppid=`): a detached server's parent is the `systemd --user` manager, and SIGTERM to it logs the whole desktop session out. That happened twice on 2026-10-12.

### Dev database rows a run creates

Record each one as `<database>/<uuid>` (kinds `user`, `dashboard`, `pipeline`, `data-source`) so teardown can delete it: [`docs/dev-data-teardown.md`](docs/dev-data-teardown.md).

## Architecture

Helio is a dashboard builder with a React/Redux frontend and a Scala/Pekko backend.

### Backend (Scala/Pekko)

- **Persona sample-data templates** (`PersonaTemplates`, HEL-1210) are the only bundled sample data: per-user, instantiated on demand via `POST /api/first-run/template` from classpath CSVs in `backend/src/main/resources/templates/`. The boot-time `DemoData` system-user seed was retired (HEL-1210) -- nothing is seeded at startup.

### Frontend (React/Redux/TypeScript)

- Feature state lives in Redux slices (`dashboardsSlice`, `panelsSlice`) with `createAsyncThunk` for all API calls.
- `markDashboardPanelsStale` invalidates the panel cache when a new panel is created so the next dashboard switch refetches.
- `PanelGrid` uses React Grid Layout with four responsive breakpoints (lg/md/sm/xs). A drag/resize stop or undo/redo is staged locally and persisted by the 30s auto-save, Save now, or the desktop grid's unmount flush (`usePanelUpdatesFlush.ts`/`useLayoutSave.ts`); there is no per-change debounce. `noCompactor` is set to prevent automatic layout compression.
- Theme (light/dark) is managed via React Context (`ThemeProvider`), not Redux.

### API Contract

Schemas in `schemas/` (JSON Schema 2020-12) and specs in `openspec/` (OpenAPI) define the contract between frontend and backend. These are the source of truth for request/response shapes.

The endpoint-by-endpoint reference (access rules, status codes, limits) is in [`.claude/skills/helio-api-contract/SKILL.md`](.claude/skills/helio-api-contract/SKILL.md). Read it before changing or calling a route, and document new or changed endpoints there, not here.

### Git conventions

Commit messages are prefixed with the Linear ticket: `HEL-N Description`.

Branch naming picks the test suites CI runs. Choose the narrowest that fits the files you expect to change; CI adds a
suite by itself when the files need it. Full rule: `CONTRIBUTING.md` ("Branch names and test suites").

| Branch                                               | Runs                               |
| ---------------------------------------------------- | ---------------------------------- |
| `[feature\|task\|bug]/frontend/<description>/HEL-N`  | frontend                           |
| `[feature\|task\|bug]/backend/<description>/HEL-N`   | backend                            |
| `[feature\|task\|bug]/<description>/HEL-N`           | both (no browser tests)            |
| `[feature\|task\|bug]/full-test/<description>/HEL-N` | everything, browser tests included |
| `docs/<description>/HEL-N`                           | documentation checks only          |
| `rc/<x.y.z>/HEL-N`                                   | everything; releases only          |

`full-test` is the exception. The PR description must hold the line
`Full-test reason: <which fault only the browser tests can catch>`. To check one area in the browser, use the
`browser:<area>` label instead.

## Slash Commands

**When to use `/concertino-deliver`**: Any time the user references a Linear ticket (e.g. `HEL-5`) or asks to work on a Helio issue end-to-end. This workflow is mandatory for ticket-driven work. It spawns the `concertino-orchestrator`, which drives the `concertino-{executor,evaluator,skeptic}` agents.

### Driving a batch: read the fleet-driver skill first

`/concertino-deliver` delivers **one** ticket. When the ask is a _batch_ — several
tickets, an epic end-to-end, an overnight run, "what should we pick up tonight",
or anything with lanes running concurrently — the session itself becomes the
**driver**, the layer above the orchestrators. That role has its own hard-won
discipline and it lives in a skill:

```
~/Development/concertino/.claude/skills/concertino-fleet-driver/SKILL.md
```

**Read it before dispatching the first lane**, not after the first incident. It
is not in this repo's skill path, so it will **not** be surfaced automatically —
which means it gets skipped exactly when it is most needed. Every rule in it was
written after a specific production incident driving this repo.

Two things that document does _not_ yet cover, learned 2026-09-07/09 and binding
here until they are upstreamed:

- **Dispatch one orchestrator per ticket, never a multi-ticket queue to a single
  orchestrator.** The role is built around single-ticket, single-worktree
  delivery — `run.start`, `.concertino/runs/<TICKET>/`, phase assertions,
  `squash-branch.sh`, `cleanup.sh --phase4` are all keyed to one run. Measured
  cost on this repo: one ticket in a long-lived lane ran to 630k tokens, while a
  fresh single-ticket orchestrator delivered a comparable ticket — including a
  cold resume of a half-finished run — for 154k. A batch lane compacts around
  ticket two or three and loses the accumulated constraints that make the later
  tickets good. **The driver holds the queue and dispatches the next ticket on
  each merge notification.**
- **Anything the driver asserts to a lane is a claim the lane must verify.**
  Over one batch the driver was wrong six times — a misattributed CI race, a
  "one-line fix" that would have shipped a dead focusable button, an amplified
  false rationale, a mutation that exercised the wrong branch, a backwards
  citation mapping, and a premise of "plausibly one token" that was 17 sites
  across 8 stylesheets. Every one was caught by a lane checking rather than
  executing. Brief lanes to treat driver statements as claims, and expect to be
  corrected.

See also `MISTAKES.md` — repo-specific tripping hazards, several of which bite
hardest during unattended batch runs.

## Canonical Standards & Iron Laws

The ticket-delivery agents are **bound to read** these canonical documents at the point of use — the mechanism that keeps autonomous work diligent and self-correcting:

- `CONTRIBUTING.md` — code-quality standard (binding for all code).
- `MISTAKES.md` — repo-specific tripping hazards: things that **look correct and
  are not**, or that fail silently. Not a style guide and not a design standard —
  the list of traps. Read it before trusting a green test suite, a reused dev
  server, a schema inferred from row 0, an RLS check that passed locally, or a
  release that deployed successfully. Every entry cost real time at least once.
- `DESIGN.md` — design-language standard for the frontend (tokens, spacing/type scales, shared components, UI state patterns). Binding for all `frontend/` work.
- `.concertino/laws/` — portable, evidence-gated "Iron Laws" (`systematic-debugging`: no fix without a probe-confirmed root cause; `verification-before-completion`: no completion claim without fresh evidence). See `.concertino/laws/README.md` for the mechanism and superpowers attribution.
- `scripts/concertino/` — canonical procedure scripts (worktree setup, dev-server startup, phase assertions, cleanup) the orchestrator/evaluator/skeptic call instead of recalling steps from prose. Generated by `concertino sync` from `concertino.config.json` (gitignored; copied into each worktree); read their parameters from `scripts/concertino/.concertino.env`.

The orchestration system is provided by **Concertino** (`concertino.config.json` →
`concertino sync` renders the `concertino-*` agents and `/concertino-deliver`).

### Concertino's rendered files are gitignored — do not hand-edit them

Everything `concertino sync` renders is **gitignored, not tracked** (CON-253): every
file under `scripts/concertino/`, `.concertino/laws/` and its workflow-state template,
and the `concertino-*` agents and commands under `.claude/`. `setup-worktree.sh` copies
each rendered path (listed in `scripts/concertino/.instrumentation-manifest.json`)
from the main checkout into a new lane worktree. A lane is pinned to the render that
existed at its setup. `.claude/settings.json` and the project's own commands stay
tracked.

Never edit a rendered file: the next `concertino sync` erases the change (the
CON-133 failure mode). A behavior change goes to the Concertino repo
(`~/Development/concertino`) and reaches this repo when you run `concertino sync`
in the **main checkout**. There is no helio PR, because there is no tracked diff.
**Run `concertino sync` in the main checkout before starting lanes** after any
Concertino change or `concertino.config.json` edit. A stale or missing render makes
`setup-worktree.sh` fail with "run `concertino sync` in the main checkout".

## Development Rules

### Behavior

- Ask clarifying questions before making large assumptions about architecture or requirements.
- **Escalate deliberately.** In an interactive chat session, `AskUserQuestion` is the **default for major decisions** — a product call, a scope change, a naming choice that is expensive to reverse, or permission for something irreversible. The form forces a real answer; the same question in prose reads as commentary and gets scrolled past.
  - Prose questions are still fine for smaller things, and still get answered as they are seen. The rule is about which mechanism is the **default** when the decision is significant — not a ban on asking anything in prose.
  - This is about **chat sessions only**. Concertino runs escalate through their own mechanism (`emit-event.sh escalation`, gated on `tui-attached.sh`) — do not route those through `AskUserQuestion`.
  - Never use it for things that are not questions: status, findings, or a recommendation the user has not been asked to rule on. A form for something you are about to do anyway is friction, not clarity.
  - If a major question goes unanswered, re-ask it via `AskUserQuestion` rather than repeating it in prose. Repeating in prose is how a question gets buried twice.
  - A question you asked a **subagent** is not a question you asked the user. Do not report a pending subagent answer as though it were awaiting the user's input — chase the subagent instead.
- Optimize for performance by default in both frontend and backend code paths.
- Keep code modular and reusable; prefer small composable units.
- Keep changes focused on the requested task; avoid unrelated refactors unless requested.
- Keep schema updates in the same change as related client/server code.

### Follow-ups

Follow-ups follow a binding five-rule policy in `CONTRIBUTING.md` (`## Follow-ups`): fix it now, size in Concertino
rounds, placement ladder, assigned queue first, park the small ones. Readiness and security follow-ups go in the standing
"Helio — Platform Readiness" project.

### Frontend

- Use Redux for shared application state; keep components primarily presentational.
- Move reusable behavior into hooks/selectors/utilities.
- Prefer typed APIs; avoid `any` without clear justification.

### Backend

- Keep Pekko protocols explicit and actor boundaries clear.
- Avoid blocking operations in actor execution paths.
- Separate domain logic from infrastructure integrations.

### Verification before committing

- Respect pre-commit policy: lint, format, and tests are expected to pass.
- If a bypass is used (`git commit -n`), call it out explicitly and follow with a fix commit.
