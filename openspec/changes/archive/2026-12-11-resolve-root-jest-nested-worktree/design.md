## Context

See proposal.md - Why. `scripts/run-jest-suites.cjs` (HEL-2076) exports `parseShardEnv`, `buildJestCommands` and
`runSuites`; `scripts/check-jest-shards.mjs` imports `buildJestCommands`, spawns each `{cmd, args}` with
`--listTests --json` appended (special-casing only `cmd === "npm"`), and `assertShardArgs` checks
`args.includes("--shard=i/n")`. `scripts/run-jest-suites.test.js` pins `cmd: <ROOT>/node_modules/.bin/jest`.
Lane worktrees sit at `<main>/.claude/worktrees/<type>/<desc>/<ticket>`; the main checkout has
`node_modules/jest` (30.2.0, `exports["./bin/jest"] = "./bin/jest.js"`, `.bin/jest -> ../jest/bin/jest.js`). Verified:
`require.resolve("jest/bin/jest", {paths: [<worktree>]})` returns `<main>/node_modules/jest/bin/jest.js`.

## Goals / Non-Goals

**Goals:** `npm test` and the hook run in a nested worktree with no root `node_modules`; red-first nested-layout test.
**Non-Goals:** any CI/workflow/package.json/hook change; the frontend command; other hook steps.

## Decisions

1. **Resolve with `require.resolve("jest/bin/jest", { paths: [ROOT] })`, run with `process.execPath`.** `ROOT` stays
   `path.resolve(__dirname, "..")`, so resolution starts at the repo root and walks ancestors exactly like Node
   (and like the PATH npm built before HEL-2076), never from cwd. The root command becomes
   `{cmd: process.execPath, args: [JEST_BIN, ...jestArgs]}`. Running the `.js` entry through node avoids relying on
   the `.bin` shim's existence or executable bit. Alternative rejected: spawn bare `"jest"` and rely on npm's PATH:
   it depends on being launched by npm (a direct `node scripts/run-jest-suites.cjs` or `check:jest-shards` would
   lose it) and makes the resolved binary implicit. Alternative rejected: walk directories by hand for `.bin/jest`:
   reimplements Node resolution.
2. **Resolve lazily and injectably.** `buildJestCommands(env, extraArgs, resolveJest = defaultResolveJest)` calls the
   resolver only when building commands (not at module load), so requiring the module never throws. `runSuites`
   accepts the same optional `resolveJest`, and turns a resolver failure into one logged message naming jest and a
   return of 1 before spawning anything (fits the existing "spawns nothing, non-zero" shape). `check:jest-shards`
   keeps calling `buildJestCommands(env, [])` unchanged; its `assertShardArgs` still sees `--shard=i/n` in args, and
   `listFiles` spawns node with the jest path + `--listTests --json`, equivalent to before.
3. **Red-first test runs the real wrapper as a child process in a nested fixture.** A new
   `scripts/run-jest-suites.nested.test.js` (keeps the existing test file under ~400 lines) builds, under a fresh
   `fs.mkdtempSync(os.tmpdir())` directory removed in `afterAll`: `<tmp>/node_modules/jest/{package.json (with the
   same exports), bin/jest.js}` where the fake jest writes its argv to a file and exits 5, and
   `<tmp>/wt/scripts/run-jest-suites.cjs` (a copy of the real script; no `<tmp>/wt/node_modules`). It runs
   `node <tmp>/wt/scripts/run-jest-suites.cjs` with `cwd` set elsewhere (proves cwd independence) and
   `HELIO_JEST_SHARD` unset, and asserts exit status 5 (the fake jest ran and its status stopped the run before the
   frontend npm), no `ENOENT` in stderr, and the recorded argv is empty; a second case with `HELIO_JEST_SHARD=2/3`
   asserts argv `["--shard=2/3"]`; a third case with no fake jest anywhere asserts non-zero, a message naming jest,
   and no spawn. On today's code case 1 returns 1 with `spawnSync ... ENOENT`: red. Mutation: restoring the
   `.bin/jest` path turns case 1 red again.
4. **Existing unit test** updates its expected root command to `{cmd: process.execPath, args: [<resolved jest>,
   ...]}` via an injected fake resolver, plus a case that a throwing resolver makes `runSuites` return non-zero with
   zero spawns.

## Risks / Trade-offs

- [The worktree uses the ancestor checkout's jest version, not its own lockfile's] -> identical to pre-HEL-2076
  behaviour (npm's PATH walk); CI and a checkout with its own `node_modules` resolve their own first.
- [Concertino's test-gate-in-isolation.sh skips `.cjs`/`.js` script tests (CON-289)] -> the executor runs the new
  test file directly with root jest and saves the transcript; reviewers must not accept an empty isolation run.
- [A temp fixture leaks] -> `afterAll` removes it with `fs.rmSync(dir, {recursive: true, force: true})`.

## Planner Notes

- Self-approved: new test file instead of growing `run-jest-suites.test.js`; no spec change to "Local npm test is
  unchanged" (arguments unchanged), only an ADDED requirement.
- Red evidence (`npm test` and `.husky/pre-commit` in this worktree before any root install) is committed as `.txt`
  under the change dir before implementation. Never `npm ci` at the worktree root.

## Gate-Chain Implications Checklist

`scripts/run-jest-suites.cjs` is the hook's `npm test`, so this change touches the commit-gate chain.

- **What does it execute?** Root jest as `process.execPath <jest/bin/jest.js>`, the path resolved by
  `require.resolve("jest/bin/jest", {paths: [ROOT]})` from the repo root upward, then `npm --prefix frontend test`.
  It runs no git command. Before this change the first command was `<ROOT>/node_modules/.bin/jest`, a link to the
  same file whenever it exists.
- **What environment does it inherit, and from where?** The hook's own `process.env` (from git/husky, including any
  GIT_DIR/GIT_INDEX_FILE git sets), passed unchanged to both children with `cwd` forced to `ROOT` (from
  `__dirname`), exactly as HEL-2076 shipped. The new nested test gives its child process an env without NODE_PATH and
  HELIO_JEST_SHARD.
- **Does it write anything outside its own sandbox?** The wrapper writes nothing. Jest keeps its HEL-1442 cache in
  `<ROOT>/.jest-cache/` (unchanged). The new nested test makes `mkdtemp` fixtures under `os.tmpdir()`, refuses to run
  when that dir sits below a directory with `node_modules/jest`, and removes them in `afterAll`.
- **Does it behave differently from a linked worktree than from a main checkout?** Yes, and that difference is the
  fix. In a nested linked worktree with no root `node_modules`, jest now resolves from the nearest ancestor checkout's
  `node_modules` (where it used to fail with ENOENT), so the jest version can be the ancestor's rather than the
  worktree lockfile's, as it was before HEL-2076. In a main checkout and in CI it resolves `ROOT/node_modules/jest`.
- **What happens on its first run?** It keeps no state of its own. A cold jest/ts-jest cache makes the first run
  slower. If jest resolves nowhere, it prints one message naming jest and exits 1 before running either suite.
