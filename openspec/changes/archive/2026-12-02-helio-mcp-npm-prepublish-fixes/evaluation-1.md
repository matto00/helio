## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD 939509d6027e3ea59ea1979af1fcf62872cbf495. The diff base was resolved live to 960d504d3
(`resolve-review-base.sh`). Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=task/helio-mcp-npm-prepublish-fixes/HEL-1960`.
Main has since moved on to 64a64faed (HEL-1946). That commit touches none of this change's files, so the two do not overlap.

### Phase 1: Spec Review — PASS

All seven ticket items are done, and none was reinterpreted:

1. **Licence.** Both `helio-mcp/package.json` and the root `package.json` now say `GPL-3.0-only`. Neither LICENSE text changed, and the existing byte-identity test still passes.
2. **Creating a PAT.** The README section now opens with the web app: **Settings**, then **Personal access tokens**, with the token shown once. Each label matches the real frontend:
   - The `/settings` route is at `frontend/src/app/AppRoutes.tsx:129`.
   - The nav rail item is labelled "Settings" (`AppRail.tsx:100`, `aria-label`/`title`).
   - The section heading is "Personal access tokens" (`SettingsPage.tsx:98`).
   - The create button reads "Create token" (`ApiTokensSection.tsx:118`).

   The curl commands are still there, introduced as "For a local development backend".
3. **Links.** Both `../docs/` links are now absolute `https://github.com/matto00/helio/blob/main/...` URLs, and both targets exist. No relative link that leaves the package is left (grep `](../` returns 0 hits).
4. **Connection error.** The new message names the masked URL, `HELIO_API_BASE_URL` and the network. It mentions the "running" check only for a local backend. It does not mention a PAT or token, which matches the ticket's premise correction. No other copy of "Is it running" exists in `helio-mcp/` or `docs/`.
5. **Description.** It now says read, build and edit, and covers dashboards, panels, pipelines, data sources and Outputs. It gives no tool count and keeps `npx -y helio-mcp`.
6. **Tag-namespace check.** A `[^` or `[!` bracket now throws, and `checkNamespaces` already turns a throw into a failure, so the check fails closed. A leading-`!` filter whose body contains `[^` also throws, and the selftest covers that case.
7. **Tarball check.** The check now runs `rmSync` on exactly `<repoRoot>/helio-mcp/dist` before the build. It also runs `orphanDistPaths` as a second line of defence. A failed build after the clean prints a hint to rebuild, which addresses the skeptic's note 2.

Other Phase 1 checks:
- The tarball allow-list acceptance criterion holds. Outside `dist/**/*.js`, my own `npm pack --dry-run --json --ignore-scripts` lists only LICENSE, README.md and package.json.
- All tasks are marked done and match the implementation. There is no scope creep and no regression in the full helio-mcp suite.
- The spec delta matches what shipped. The MODIFIED "Tarball contents" wording ("no `src/<p>.ts` file in the package source tree") matches walking all of `src/`, which resolves the skeptic's note 1.
- Constraints:
  - **C1:** the README is 583 lines on both main and HEAD.
  - **C2:** nothing was published and no tag or token was involved.
  - **C3:** red evidence is committed under `evidence/`. I re-ran it myself (see Phase 2).

Issues: none.

### Phase 2: Code Review — PASS

Gates I ran myself in WORKTREE_PATH. No frontend or backend files changed, so I ran the gates that cover what did change:
- `npx jest --maxWorkers=3 helio-mcp/` (nice 19): 119 suites and 1195 tests passed.
- `npm run check:helio-mcp-types`: exit 0.
- `npm run lint` (eslint, `--max-warnings=0`): exit 0.
- `npm run format:check`: all files clean.
- `check-helio-mcp-pack.selftest`, `check-workflow-tag-namespaces.selftest` and `check-workflow-tag-namespaces`: all OK.
- `check:spec-structure`: 0 issues. `check:openspec`: clean.
- `node scripts/check-helio-mcp-pack.mjs <WORKTREE_PATH>`, with the worktree passed explicitly as repoRoot, after I planted `helio-mcp/dist/zzEvalOrphan.js`: OK, and the clean step removed the plant. The main checkout was never touched.

I re-checked the red evidence independently instead of trusting `evidence/red-run.txt`. I made a scratch `git worktree add --detach` at the parent commit 960d504d3, with `node_modules` symlinked from the main checkout and used read-only. Into it I checked out only the six new or changed test files from 939509d60, leaving the implementation unfixed:
- **jest:** 6 tests failed for the right reasons.
  - Two README relative links were reported.
  - The licence received `"SEE LICENSE IN LICENSE"`.
  - The description failed on `not "read +"`, not only on the licence, which addresses the skeptic's note 3.
  - The connection message received the old "Is it running?" text.
  - The verbatim `userinfoRedaction` assertions also failed.
- **tag selftest:** `AssertionError: Missing expected exception`.
- **pack selftest:** `SyntaxError: no export named 'orphanDistPaths'`.
- **Old pack check with a planted orphan:** printed OK with exit 0, and the pack listing contained `dist/zzEvalOrphan.js`. The red is genuine.
- **Fixed pack check, same plant:** OK, and the orphan was removed.
- **Mutation, with the `rmSync` clean deleted and the orphan planted:** "packed file has no source under helio-mcp/src: dist/zzEvalOrphan.js", exit 1. The detector catches the orphan on its own.

I removed the scratch worktree afterwards; `git worktree list` shows no straggler.

Code quality:
- The helper is small and pure, and the selftest exercises it rather than `main()`.
- `rmSync` targets a fixed path and never a glob.
- I found no `any` or other escape hatches beyond `as never` on the fetch stub in tests, which is existing practice.
- All touched files are under 200 lines, and the README did not grow.
- I found no dead code and no TODO.

Issues: none blocking.

### Phase 3: UI Review — N/A

Nothing changed under `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**`. The README is not app UI, and I checked its claims about the PAT UI against the frontend source above.

### Overall: PASS

### Change Requests

None.

### Non-blocking Suggestions

- `helio-mcp/README.md:35` still has the comment `# 2. Mint a PAT`, but step 1's comment (`# 1. Get a session token`) was removed. On the npm page this reads as an orphaned step number. Changing it to `# Mint a PAT`, or restoring a `# 1.` comment in place of another line, keeps the line count at 583 or below.
- `helio-mcp/src/readmeLinks.test.ts:18` exports `linkProblem` from a test file. Nothing imports it, so the `export` can be dropped.
