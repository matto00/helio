## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD a599a03f36cdb33d48123d53dce8887e3db6c7c9 (change dir untracked). Spawn-cwd guard: READY.

### What I verified (with evidence)

- **Repro env.** `ls <worktree>/node_modules` gives "No such file or directory"; only `frontend/node_modules` exists. The
  wrapper's current `ROOT_JEST` (`scripts/run-jest-suites.cjs:15`, `<ROOT>/node_modules/.bin/jest`) therefore does not
  exist in this worktree. The ticket's ENOENT premise holds.
- **Resolution claim (design Context).** A read-only probe run from the scratch dir,
  `require.resolve("jest/bin/jest", {paths: [<worktree>]})`, returned `/home/matt/Development/helio/node_modules/jest/bin/jest.js`.
  The main checkout's jest `exports["./bin/jest"] = "./bin/jest.js"` and `.bin/jest -> ../jest/bin/jest.js`, both
  confirmed. The resolution walks ancestors starting at ROOT (from `__dirname`), never from cwd, which meets AC2.
- **check:jest-shards exact-once is preserved.** `scripts/check-jest-shards.mjs` `listFiles` spawns `{cmd, args}` plus
  `--listTests --json` with `cwd: root`, and adds `--` only when `cmd === "npm"`. With
  `{cmd: process.execPath, args: [JEST_BIN, "--shard=i/n"]}` it runs `node jest.js --shard=i/n --listTests --json`,
  which is the same jest entry the `.bin` symlink pointed to. `assertShardArgs` uses `c.args.includes(want)`, which is
  unaffected by the JEST_BIN prefix. `main()` calls `buildJestCommands({}, [])` and `buildJestCommands({VAR: ...}, [])`
  with no third argument, so the default resolver keeps that call site unchanged.
- **Selftest.** `check-jest-shards.selftest.mjs:113-119` uses synthetic `{cmd: "jest"}` and `{cmd: "npm"}` lists and
  never imports the wrapper's ROOT_JEST, so it is unaffected.
- **Parity and needs checks.** `check-precommit-ci-parity.mjs` maps `test` to `node scripts/run-jest-suites.cjs`
  (line 23). The plan changes no package.json, hook or ci.yml file, so neither check's inputs change. HEL-2087's e2e
  job is not touched.
- **HEL-1442 caps.** These come from `jest.config.cjs` `localJestCaps(__dirname)`, which jest loads from the spawn
  `cwd: ROOT`, and that cwd is unchanged. Running `process.execPath jest.js` loads the same config as the shebang'd
  symlink did.
- **Base spec consistency.** "Local npm test is unchanged" requires the same arguments, not a `.bin` path, so an ADDED
  requirement is correct. No MODIFIED delta is needed.
- **Red-first test can fail under mutation (Decision 3).** In the fixture the copied wrapper's ROOT is `<tmp>/wt`, which
  has no `node_modules`. Restoring the `.bin/jest` path gives an ENOENT and status 1 where 5 is expected, so the test
  goes red. The argv file is written only by the fake jest, so its presence proves the ancestor jest ran. Exit 5 stops
  the run before the frontend `npm` would run in tmp.
- **Case 3 (resolves nowhere) is hermetic on this host.** `os.tmpdir()` is `/tmp`, and
  `require.resolve("jest/bin/jest", {paths: ["/tmp"]})` gives MODULE_NOT_FOUND. None of the `module.globalPaths`
  (`~/.node_modules`, `~/.node_libraries`, `~/.hermes/node/lib/node`) contains jest, and NODE_PATH is unset.
- **Test pickup.** Root `testMatch` `**/?(*.)+(spec|test).[tj]s?(x)` matches `scripts/run-jest-suites.nested.test.js`,
  and no ignore pattern excludes `scripts/`. The existing `.test.js` already runs under root jest without a transform.
- **AC coverage.** AC1 is covered by 4.4 (npm test and the hook, run green with no root node_modules). AC2 by Decision 1
  and the spec. AC3 by 1.2, 4.1 and 4.3. AC4 by 4.5 and 4.6. I found no placeholders and no contradictions between
  proposal, design, tasks and spec. Scope stays within the ticket.

### Verdict: CONFIRM

### Non-blocking notes

- Decision 3 says "`cwd` set elsewhere". Set the child's cwd to a separate mkdtemp directory with no `node_modules`
  ancestor, not the repo root. A cwd-based resolution mutation then fails visibly instead of finding the real jest.
- Case 3 depends on the host: no jest on `os.tmpdir()` ancestors, in Node's global paths, or on NODE_PATH. Consider
  passing the child an env without `NODE_PATH`. Also, if the gate's TMPDIR is pointed somewhere under a helio checkout,
  case 3 would resolve the checkout's jest.
- `red-precommit.txt` should show the hook reached `npm test`. If an earlier hook step fails in this worktree for an
  unrelated reason, record that rather than presenting it as the ENOENT. AC1 depends on the proposal's claim that the
  other hook steps work in a nested worktree, and only the green hook run in 4.4 verifies it.
- `assertShardArgs` error text will now show the node executable path as `cmd`. This is cosmetic only.
