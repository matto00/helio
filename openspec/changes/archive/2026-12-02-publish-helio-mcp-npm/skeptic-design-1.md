## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 2edeb977fbf5cfaa5ddf4a7882cdc37fd1bdf627. The planning artifacts are untracked, under
`openspec/changes/publish-helio-mcp-npm/`.

### What I verified (with evidence)

- **The ticket matches Linear.** `get_issue HEL-1561` returns the same description and five ACs as `ticket.md`. I could
  not read the owner-rulings comment through the tools I have, so those rulings remain relayed claims (see notes).
- **The current config.** `helio-mcp/src/config.ts:23` has `DEFAULT_BASE_URL = "http://localhost:8080"`.
  `config.test.ts:80,84` assert the localhost default. `httpConfig.ts` requires `HELIO_API_BASE_URL` (deploy-mcp.sh:40
  also requires it). Confirmed.
- **package.json facts.** It has `private: true`, version 0.1.0, `bin.helio-mcp = dist/index.js`, `type: module`, and
  runtime deps under `dependencies`. `tsconfig.json` sets `rootDir: src`, `sourceMap: true` and `declaration: false`, so
  dist emits `.js` and `.js.map` and no `.d.ts`. The D1/D5 exclusions are consistent with this.
- **No runtime reads outside `src/`.** A grep for `readFileSync`, `__dirname`, `../../` and `import.meta.url` in
  non-test src found only the two direct-invocation guards (`index.ts:67`, `http.ts:30`). The package is
  self-contained once built.
- **Spawn sites.** `scripts/verify.ts:44`, `e2e/connector-authoring.ts:195`, `e2e/sleeper-rebuild.ts:179`,
  `oauthConnector.ts:33/218`, `connectMcpBrowser.ts:21/95`, `scripts/isolatedRun.ts:307`, `measureHttpMemory.ts:49` and
  `scripts/landing-captures/lib/mcp.mjs:23` all pass `HELIO_API_BASE_URL` to the child explicitly. None relies on the
  server default today, which matches the design's claim. There is no committed `.mcp.json` or client config.
- **fetch usage.** `httpClient.ts:123` uses `(url, init) => fetch(url, init)`, which resolves the global at call time.
  Both the D4 jest guard (a wrapped `globalThis.fetch`) and the D10 `--import` stub will therefore intercept every
  request.
- **jest wiring.** Root `jest.config.cjs` collects `helio-mcp/src/**` tests and has no `setupFiles`, so the D4 hook
  point is real.
- **`npm pack --dry-run` runs prepack (npm 10.9.8, node 22.23.2).** In a throwaway scratch package, `npm pack --dry-run
  --json` ran `prepack`. The banner goes to stderr, so the stdout JSON still parses, and `"files": ["dist",
  "!dist/**/*.map"]` dropped the `.map`. The D1/D5 premise holds. Consequence: the check builds `dist/` in CI.
- **Provenance is feasible.** `gh repo view` reports matto00/helio as `PUBLIC`, and the origin URL
  `https://github.com/matto00/helio.git` matches the planned `repository.url`.
- **Tag namespaces.** `cd-backend.yml` and `cd-frontend.yml` use `push.tags: ["v*"]`. `ci.yml` is
  `push.branches: [main]` plus PRs. No other workflow uses a push trigger. `v*` cannot match `helio-mcp-v0.1.0`, and
  the reverse also holds.
- **Licence.** Root `LICENSE` is GPLv3 and the root README "## License" points at it. Copying it verbatim with
  `SEE LICENSE IN LICENSE` invents no licence, which is a sound choice.
- **Line counts.** `wc -l` gives README 564, agent-native 418 and deployment 330, matching D9.
- **URL ruling corroboration.** The only in-repo mention is `notes/mobile-pwa-handoff.md:107` plus an archived
  mobile-pwa design. The prod frontend's API origin comes from the `VITE_API_BASE_URL` secret, so the repo cannot confirm
  it. It stays a relayed owner ruling.
- **The bin entry guard does not fire under npx (probe, reproduced).** `src/index.ts:67` runs `main()` only
  `if (import.meta.url === \`file://${process.argv[1]}\`)`. npx launches the package through a symlink,
  `<npx-cache>/node_modules/.bin/helio-mcp -> ../helio-mcp/dist/index.js`. Node gives the main module's
  `import.meta.url` as the resolved real path, while `process.argv[1]` keeps the symlink path. Scratch probe (an ESM file
  invoked through a `bin/helio-mcp` symlink) printed:
  `argv1 .../skeptic-design/bin/helio-mcp`, `url file:///.../skeptic-design/pkg/dist/index.js`, `match false`.
  So `npx -y helio-mcp` imports the module, skips `main()`, and exits 0 silently. That fails AC1, and no part of the
  design, tasks or spec addresses it.

### Verdict: REFUTE

### Change Requests

1. **Plan the fix for the entry-point guard.** Without it AC1 cannot pass. Add a design decision and a task: make
   `src/index.ts`'s direct-invocation check symlink-safe. One way is to compare `import.meta.url` with
   `pathToFileURL(realpathSync(process.argv[1])).href`, guarded for a missing `argv[1]`. That also fixes the
   percent-encoding mismatch for paths that contain spaces. The import-without-run behaviour that `server.ts` and the
   verify harness depend on must be kept. Add red-first test coverage that launches the built entry through a symlink
   (the shape npm's `.bin` uses) and asserts the server answers `initialize`/`tools/list`. This must be red on the
   current guard. Add a spec scenario under "Production default base URL" or a new requirement: "WHEN the server is
   launched via the package's `bin` symlink THEN it starts and reports its targeting line". D10 alone would only
   surface this at execution time, with no planned remedy, and invites a workaround (running `node dist/index.js`) that
   proves nothing about `npx`.
2. **Make the D7 tag-namespace check cover implicit tag triggers.** A `push` trigger with no `branches`, `tags`,
   `branches-ignore` or `tags-ignore` filter fires on every tag. A `tags-ignore`-only filter also matches
   `helio-mcp-v*` unless it excludes it. State that the checker treats both as matching `helio-mcp-v0.1.0`, and add
   one selftest mutation for each (for example, `ci.yml` with a bare `on: push`). Otherwise the check only proves that
   explicit `tags:` lists are disjoint. That is a narrower claim than the spec's "No other workflow SHALL trigger on
   `helio-mcp-v*` tags".
3. **Resolve the conflict between D10 and C4.** D10 requires a scratch dir "outside any git repo". C4 and the lane
   constraints confine scratch to `.concertino/scratch/HEL-1561/`, which is inside the helio checkout. Restate D10 so
   the run uses a dir under the lane scratch path, and prove independence from the clone another way. For example,
   record the real path of the `dist/index.js` that npx actually executed (it must be under the npx cache, not the
   worktree), and that `helio-mcp/dist` in the worktree is absent or unused. That leaves no ambiguity that pushes the
   executor towards `/tmp`.

### Non-blocking notes

- **D6 needs root dependencies.** The publish workflow lists only `npm --prefix helio-mcp ci`. The helio-mcp tests run
  under the root jest/ts-jest config, and `check:helio-mcp-pack` is a root npm script, so the workflow also needs a root
  `npm ci` (helio-mcp has no `test` script). Spell this out so the workflow does not fail on its first real tag.
- **Provenance is set twice.** `publishConfig.provenance: true` and `--provenance` on the CLI both enable it. The
  documented fallback ("owner can drop the flag") must name both places, or the owner drops one and provenance stays
  on.
- **The prod API host is unconfirmed in the repo.** `https://api.helioapp.dev` rests on the relayed owner ruling plus a
  notes file. The prod value lives in a secret, so nothing in the tree confirms it. The PR should say this explicitly so
  the owner confirms the host before the first tag.
- **Optional hardening for D6.** The workflow could verify that the tagged commit is reachable from `main`. Without
  that, a tag pushed on an unmerged branch commit would publish.
