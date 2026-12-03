## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 960d504d3a3dd45a27f35ebd69da216ab6fb2567 (worktree clean apart from the untracked change dir).
Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=task/helio-mcp-npm-prepublish-fixes/HEL-1960`.

### What I verified (with evidence)

- **Item 1, licence.** `helio-mcp/package.json:5` is `"SEE LICENSE IN LICENSE"` and root `package.json:82` is `"ISC"`.
  Root `LICENSE` is GPL version 3. `cmp LICENSE helio-mcp/LICENSE` shows they are identical. The GPL-3.0-only ruling
  was relayed to me, not given to me directly. I took it as given because the change only sets SPDX fields and leaves
  the licence texts alone.
- **Item 2, PAT UI.** `AppRoutes.tsx:129` has the `/settings` route, and `SettingsPage.tsx:98` has the
  `Personal access tokens` heading. The app has no "API tokens" label. The premise correction is right.
- **Item 3, links.** `grep '](' README.md` with absolute URLs filtered out finds exactly two relative links that leave
  the package: line 7 (`../docs/agent-native.md`) and line 79 (`../docs/helio-mcp-npm.md`). Both targets exist under
  `docs/`. The README has no reference definitions, `<a>` tags or images. The others are `#anchor` links. Task 1.2's
  "red on the two `../docs/` links" is therefore accurate. `README.md` is 583 lines (`wc -l`), which matches the
  design. The driver's figure of 564 was wrong, as the planner notes say.
- **Item 4, connection error.** The only copies of the "Is it running?" text are `httpAttempt.ts:79` and
  `userinfoRedaction.test.ts:76`. I grepped src, md and mjs outside node_modules and archive. That catch handles only
  failures where `fetchImpl` rejects. Timeouts and cancels come through `abortWith` and keep their own errors
  (lines 58-66 and 94-95). So the premise that a bad PAT cannot cause this error holds, and leaving out a PAT hint is
  correct.
- **Item 5, description.** `helio-mcp/package.json:4` does say "read + workspace context". The design leaves out the
  tool count, which is sound because the count drifts.
- **Item 6, bracket negation.** `check-workflow-tag-namespaces.mjs:44-47` copies the contents of `[...]` into a
  RegExp class as they are, so `[^x]` becomes a negated class. Neither the script nor its selftest uses `[^` or `[!`
  in a pattern today. Every live workflow `tags` filter is a plain `v*` or `helio-mcp-v*`, so rejecting the pattern
  cannot break the live check. A leading-`!` pattern is stripped before `globToRegExp` (line 64), so D3's
  `[`-then-`^`/`!` rule does not collide with the real negation prefix.
- **Item 7, tarball check.** `check-helio-mcp-pack.mjs` already runs `npm run build` and then
  `npm pack --ignore-scripts`. `tsconfig.json` sets `rootDir: src` and `outDir: dist`, so the D1 path mapping
  `dist/<p>.js` → `src/<p>.ts` is valid. `tsconfig.build.json` excludes `contextBudgetFixture*.ts`. `files` is
  `dist` minus maps and tsbuildinfo. The premise holds: `tsc` leaves orphans behind, and `classifyPackPaths` passes
  any non-test `dist/**/*.js`.
- **Contracts and CI.** CI runs both selftests and both checks (`ci.yml:44-47`). The spec delta's MODIFIED
  `Tarball contents` heading matches the existing requirement in
  `openspec/specs/helio-mcp-npm-distribution/spec.md:44` word for word, and the new scenarios are additive. No API or
  schema is affected.
- **AC coverage.** Ticket items 1-7 map to tasks 2.1-2.5, each with a red test from 1.1-1.6. The pack-listing AC is
  task 3.3, and the no-publish AC is a standing constraint. I found no tasks outside the ticket's scope, and no TODO,
  TBD or deferred decisions.

### Verdict: CONFIRM

### Non-blocking notes

1. **Spec and design differ on the orphan source set.** Spec scenario "Packed file with no source" says "no
   `src/<p>.ts` *included in the build*". D1 builds the source list by walking all of `helio-mcp/src`, which includes
   files the build excludes (`contextBudgetFixture.ts`), so `dist/contextBudgetFixture.js` would not count as an
   orphan. The clean step plus the `Fixture` rule in `classifyPackPaths` already covers that case, so the difference
   is harmless in practice. Still, the executor should either align the spec wording with "a `src/<p>.ts` exists" or
   apply the build's excludes, and the evaluator should judge against whichever wording ships.
2. **`rmSync` of `dist` in the main checkout.** The check's default `repoRoot` is the script's own repository. The
   user-level helio MCP server runs `/home/matt/Development/helio/helio-mcp/dist/index.js`. If someone runs
   `npm run check:helio-mcp-pack` in the main checkout and the build then fails, `dist/` is left empty and that MCP
   server stops working. The current check already overwrites dist in place, so the risk only gets slightly wider.
   Suggested fix: a one-line comment in the script, plus a log or error line telling the user to rebuild if the build
   fails after the clean. The check is not in `.husky/` and runs only in CI and in lane worktrees.
3. **D4's "not read-only" assertion.** Its exact form is not specified. Something like asserting that the
   description does not contain `read +` and does contain `build` or `edit` would be enough. The executor should make
   sure the red run fails on the current text for that reason, not only because the `license` field differs.
