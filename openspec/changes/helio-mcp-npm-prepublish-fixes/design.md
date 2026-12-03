## Context

See proposal.md for motivation and `ticket.md` "Premise validation" for what was re-verified on main 960d504d3.
Relevant current state:

- `scripts/check-helio-mcp-pack.mjs` already runs `npm run build` (`tsc -p tsconfig.build.json`) before
  `npm pack --dry-run --json --ignore-scripts`. `tsc` never deletes outputs whose source was removed or excluded, so an
  orphaned `dist/foo.js` survives a build and passes `classifyPackPaths` (it is a plain `dist/**/*.js`). The main
  checkout's `helio-mcp/dist/` holds `contextBudgetFixture.js` today (excluded by `tsconfig.build.json`; that one is
  rejected only because its name contains `Fixture`).
- `globToRegExp` in `scripts/check-workflow-tag-namespaces.mjs` copies `[...]` content into a RegExp class, so
  `[^x]` silently becomes a negated class.
- helio-mcp tests are jest tests under `helio-mcp/src/*.test.ts`, run by the root `jest` (e.g. `licenseFile.test.ts`
  already reads `../../LICENSE`). Root `*.selftest.mjs` scripts run in CI (`ci.yml` lines 44-47).
- The PAT UI is route `/settings` (`frontend/src/app/AppRoutes.tsx`), heading "Personal access tokens"
  (`SettingsPage.tsx`), create form in `ApiTokensSection.tsx`. There is no "API tokens" label.
- The network-failure text lives in `helio-mcp/src/httpAttempt.ts` (~line 79) and is asserted verbatim in
  `helio-mcp/src/userinfoRedaction.test.ts` (~line 76).
- `helio-mcp/README.md` is 583 lines (over the ~400 limit before this change).

## Goals / Non-Goals

**Goals:** the seven ticket items, each with the cheap test named in the spec, red first.

**Non-Goals:** changing the `build`/`prepack` scripts (the publish workflow builds on a fresh checkout, so the
check, not the build, is the guard the ticket names); splitting the README; any workflow edit.

## Decisions

1. **Stale dist: clean, then also detect.** `main()` removes exactly `join(repoRoot, "helio-mcp", "dist")` with
   `fs.rmSync(..., { recursive: true, force: true })` before `npm run build` (exact path, never a glob). Defence in
   depth: a new pure export `orphanDistPaths(packedPaths, sourcePaths)` returns every packed `dist/<p>.js` with no
   `src/<p>.ts` in the source list; `main()` gathers the source list by walking `helio-mcp/src` and fails on any
   orphan. The pure function is what the selftest exercises (no build in the selftest). Alternative considered:
   fail-only (no clean) — rejected, a developer's local check would then fail for a reason unrelated to the package.
   Clean-only — rejected, it gives the selftest nothing to prove. Source-mapping is by path only; exclusion rules
   stay with `classifyPackPaths`.
2. **Red/green proof for item 7** (C12): before the fix, plant `helio-mcp/dist/zzOrphan.js` in the worktree, run the
   OLD `node scripts/check-helio-mcp-pack.mjs` and record that it prints OK while the `npm pack` listing contains
   `dist/zzOrphan.js` (red: stale build accepted). After the fix the same plant yields a listing without it and OK,
   and the selftest proves `orphanDistPaths` rejects it. Commit both transcripts as `.txt` in the change dir
   (`evidence/`).
3. **Bracket negation: reject.** In `globToRegExp`, a `[` whose next character is `^` or `!` throws
   `pattern "<glob>": bracket negation ([^...] / [!...]) is not GitHub filter syntax`. `checkNamespaces` already
   turns a throw into a failure (fail closed). Handling it as a literal was rejected: silently guessing semantics is
   the original defect.
4. **Licence + description tests** go in `helio-mcp/src/licenseFile.test.ts` (renamed scope: "package metadata"),
   reading both `package.json` files. Description wording (executor may refine, keeping both assertions true):
   `"Model Context Protocol server for Helio: tools to read, build and edit dashboards, panels, pipelines, data
   sources and Outputs. Run with: npx -y helio-mcp (needs HELIO_PAT)."` No tool count (it drifts).
5. **README link test**: new `helio-mcp/src/readmeLinks.test.ts` parses markdown inline links `](target)` and
   reference definitions; a relative target that resolves outside `helio-mcp/` fails; an absolute
   `https://github.com/matto00/helio/(blob|tree)/main/<path>` target must exist on disk at the repo root (strip
   `#anchor`). Other absolute URLs and `#anchors` pass. Relative links inside the package are allowed by the test but
   none are expected.
6. **PAT section**: lead with "In the Helio web app, open **Settings** and use **Personal access tokens** to create a
   token; copy it (shown once)". Keep the curl block under a "Local development backend" lead-in. Net README line
   count must be <= 583 (compensate by tightening this section).
7. **Connection error** text: `Could not reach the Helio API at ${displayBaseUrl}. Check HELIO_API_BASE_URL and
   your network connection; for a local backend, check that it is running. (${cause})`. Update the verbatim
   assertion in `userinfoRedaction.test.ts` and add a test asserting the new parts and absence of a PAT hint. Grep
   `helio-mcp/` (src, README, docs/agent-native.md) for other copies of "Is it running".

## Risks / Trade-offs

- [rmSync on a wrong path] → path built from `repoRoot` arg + fixed segments; the selftest never calls `main()`.
- [A source in a nested dir maps differently] → mapping mirrors `tsconfig` rootDir; executor verifies `rootDir` is
  `src` and outDir `dist` in `helio-mcp/tsconfig.json` before relying on it.
- [Changing error wording breaks other assertions] → grep all tests for the old string.

## Planner Notes

- Self-approved: reject (not handle) bracket negation; clean-and-detect for dist; no tool count in description.
- Driver claimed README is 564 lines; it is 583. Driver's "Settings -> API tokens" is "Personal access tokens".
- Item 4's "PAT" hint is deliberately omitted for network failures (see ticket.md premise note); say so in the PR.
