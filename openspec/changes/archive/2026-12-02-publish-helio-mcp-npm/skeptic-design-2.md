## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 2edeb977fbf5cfaa5ddf4a7882cdc37fd1bdf627. The planning artifacts are untracked under
`openspec/changes/publish-helio-mcp-npm/`. `git status --short` shows only that directory.

### What I verified (with evidence)

- **Spawn-cwd guard.** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/publish-helio-mcp-npm/HEL-1561`.
- **Round-1 CR1 (entry guard) is addressed.** D11, task 1.4, task 4.5 and the new spec requirement "Launch through the
  package bin" all exist. Against the live tree:
  - `helio-mcp/src/index.ts:67` is still `if (import.meta.url === \`file://${process.argv[1]}\`)`.
  - `src/http.ts:30` has the identical shape, so D11's "if it shares the shape" condition is true. The http fix must
    also be applied.
  - `helio-mcp/Dockerfile:23` runs `node dist/http.js` directly. The realpath-based comparison is the identity for a
    non-symlinked path, so the hosted connector's launch is unaffected.
  - Task 4.5 requires the new test to be red on the current guard. That is the right acceptance signal.
- **Round-1 CR2 (implicit tag triggers) is addressed.** D7 now states:
  - A bare `on: push` / `on: [push]` counts as matching.
  - A `tags-ignore`-only filter counts as matching unless one of its patterns excludes the publish tag.
  - A `branches`-only filter matches no tag.

  Two new selftest mutations cover these cases: bare `on: push` in `ci.yml`, and `tags-ignore: ["v*"]` only. The
  spec's tag-driven requirement now says "an unfiltered `push` trigger counts as triggering". js-yaml is a root
  dependency (`package.json:115`) and is already used by `scripts/check-ci-complete-needs.mjs`, so "the same YAML
  approach" is real.
- **Round-1 CR3 (D10 vs C4 scratch conflict) is addressed.** D10 now runs under
  `<main checkout>/.concertino/scratch/HEL-1561/npx-proof/` and forbids `/tmp`. It proves independence from the clone by
  recording the real path of the executed `dist/index.js` and the absence of the worktree's `helio-mcp/dist`. Task 4.6
  matches. The pack happens before the removal, so the order is consistent.
- **The round-1 non-blocking notes were all taken.**
  - D6 lists root `npm ci` as well as `npm --prefix helio-mcp ci`.
  - Provenance is now set in one place only (the `--provenance` flag). `publishConfig` is `{access: "public"}`, and
    the Risks section names that single flag as the fallback.
  - The unconfirmed `api.helioapp.dev` host is in Risks, and the PR asks the owner to confirm it.
  - The main-reachability check was added to D6, task 2.2 and a spec scenario.
- **CI wiring is feasible.**
  - `ci.yml:37` already runs `npm --prefix helio-mcp ci` in the lint job, so the pack check (whose `prepack` runs
    `tsc`) has its dependencies.
  - `check-precommit-ci-parity.mjs` enforces hook ⊆ CI, not CI ⊆ hook, so CI-only checks (task 2.4) do not trip it.
- **Startup does no I/O before `tools/list`.** In `index.ts` `main()`, `loadConfig` → client construction → the
  targeting line → `connect`, with no fetch. `initialize`/`tools/list` therefore need no network, so D10's
  refuse-every-fetch stub does not block the AC1 proof. npm's own registry downloads use npm's internal HTTP stack, not
  the global `fetch`, so the `--import` stub does not break `npx` either.
- **Internal consistency.**
  - Proposal, design, tasks and spec agree on the package name, URL, tag namespace, `files` allow-list, license
    approach, docs-no-growth rule and non-goals.
  - Every AC maps to tasks:
    - AC1 → 1.1/1.4/4.5/4.6
    - AC2 → 1.3/2.1/4.4
    - AC3 → 4.1/4.6
    - AC4 → 3.1–3.3, with the landing snippet out of scope per the ruling
    - AC5 → 2.2/3.4/D8
  - No placeholders or TBDs. The one deferred detail (exact `files` exclusions "follow what tsc emits") is
    bounded by D5's allow-list check, so it fails closed.

### Verdict: CONFIRM

### Non-blocking notes

- **Task 4.5 mechanics.** No existing helio-mcp test spawns a built `dist/` entry, and CI's `npm test` does not build
  helio-mcp. The executor must make the test self-sufficient: build in `beforeAll` into a temp out-dir under the
  test's control, or launch through a mechanism that provably reproduces the realpath/argv divergence. It must show the
  red run. The child process is outside D4's in-process fetch guard, so the test should set `HELIO_API_BASE_URL` to a
  non-prod value in the child's env. The spec's "Tests never reach production" requirement covers this.
- **The "SHALL NOT start when merely imported" half of the new spec requirement has no explicit task.** The existing
  `server.ts` split keeps imports safe, but a cheap assertion would be better. One option is a helper such as
  `isDirectInvocation(metaUrl, argv1)`, unit-tested for the symlink, plain-path, missing-`argv[1]` and different-module
  cases. Both guards could share it instead of duplicating the logic.
- **Same treatment for `http.ts`.** Task 1.4 says "if same shape". The shape is confirmed identical, so the executor
  should treat the `http.ts` fix as required, not optional.
