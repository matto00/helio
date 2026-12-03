## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `dba6e41945be4651aa4db4a32d3c8a3a1e07ce44`. Review base resolved live with `resolve-review-base.sh`
(main/origin): `960d504d3`. Main has moved to `64a64faed` since then, but none of its changes touch `helio-mcp/**`,
`scripts/check-helio-mcp-pack*`, `scripts/check-workflow-tag-namespaces*` or the root `package.json`. I checked that with
`git diff 960d504d3 64a64faed --name-only`, which matched none of those paths. No UI changes, so I did not start any
servers.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` returned `READY ambient=/home/matt/Development/helio branch=task/helio-mcp-npm-prepublish-fixes/HEL-1960`.
- **1. Licence (owner ruling).** `helio-mcp/package.json` and the root `package.json` both read `"license": "GPL-3.0-only"`
  (in the diff). `git diff --stat` shows no change to `LICENSE` or `helio-mcp/LICENSE`, so the ruling is applied as
  stated. `licenseFile.test.ts` asserts both fields.
- **2. Creating a PAT.** The README (lines 25-26) now leads with "open **Settings** and create a token under **Personal
  access tokens**". I checked this against the real UI:
  - The rail entry is `aria-label="Settings"` and goes to `/settings` (`AppRail.tsx:98-103`).
  - The section heading is `<h2>Personal access tokens</h2>` (`SettingsPage.tsx:98`). That section is not tier-gated.
  - The create button reads "Create token" (`ApiTokensSection.tsx:118`).

  The local curl commands are kept and marked as being for a local development backend. The README is still 583
  lines, the same as on base, so it has not grown.
- **3. Links.** Every `](...)` target is now one of three things: an in-page anchor, `https://modelcontextprotocol.io`,
  or one of the two absolute GitHub URLs (`blob/main/docs/agent-native.md`, `blob/main/docs/helio-mcp-npm.md`). Both
  files exist (`ls`), and the origin remote is `github.com/matto00/helio`. `readmeLinks.test.ts` checks that no
  relative link leaves the package, and that every absolute link resolves to a file in the repo. Its "flags the two
  failure shapes" case proves the guard can fail.
- **4. Connection error.** `httpAttempt.ts:79` now names the URL, `HELIO_API_BASE_URL`, the network, and "for a local
  backend, check that it is running". It does not mention the PAT, which matches the premise validation.
  `connectionFailureMessage.test.ts` asserts the wording and the absence of PAT/token. `userinfoRedaction.test.ts` was
  updated to the exact new string.
- **5. Description.** The new text, "tools to read, build and edit dashboards, panels, pipelines, data sources and
  Outputs", is asserted by the test.
- **6. Bracket negation fails closed.** `globToRegExp` throws on `[^` and `[!`. I called `checkNamespaces` directly with
  a non-publish workflow using `v[^h]*` in `tags` and another using `[!h]*` in `tags-ignore`. It returned two error
  strings (`x.yml: pattern "v[^h]*": bracket negation ... is not GitHub filter syntax`, and the same for `y.yml`), so
  `main()` would exit 1. The publish workflow's own `try/catch` (lines 122-141) also converts a throw into an error.
  The real check on the repo still passes: `check-workflow-tag-namespaces: OK`, rc=0.
- **7. Stale dist, red then green, reproduced by me.**
  - **Red:** I extracted the base `check-helio-mcp-pack.mjs` to scratch, planted `helio-mcp/dist/zzSkepticOrphan.js`
    in the worktree, and ran the old check with the worktree as repoRoot. It printed `OK` with rc=0 and the orphan
    survived. The hole was real.
  - **Green:** The new check printed `OK` with rc=0, and the orphan was gone, because dist is rebuilt from empty.
  - **Second layer:** I ran a scratch copy of the new check with only the `rmSync` line removed. It returned rc=1 with
    `packed file has no source under helio-mcp/src: dist/zzSkepticOrphan.js`, so the orphan detector can fail on its
    own.
  - **Deletion scope:** `rmSync(join(cwd, "dist"))` with `cwd = join(repoRoot, "helio-mcp")` touches exactly
    `<repoRoot>/helio-mcp/dist`. A code comment warns against running it in the main checkout.
  - I ran this only against the worktree and removed my planted file afterwards. `git status` is clean apart from the
    evaluator's untracked `evaluation-2.md`.
- **Tarball allow-list.** `npm pack --dry-run --json --ignore-scripts` in the worktree lists 106 files. The only
  non-`dist/**/*.js` paths are `LICENSE`, `README.md` and `package.json`.
- **Gates (fresh runs):**
  - `npx jest --maxWorkers=3 helio-mcp/src`: 116 suites and 1173 tests passed.
  - `npm --prefix helio-mcp run typecheck`: clean.
  - Both selftests printed OK with rc=0.
  - `prettier --check` on the changed files: clean. `eslint --max-warnings=0` on the changed ts/mjs files: no output.
- **Red evidence honesty.** `evidence/red-run.txt` landed in the same commit as the fix, so git history alone does not
  prove the red. I judge it adequately proven anyway:
  - I reproduced the most important red myself (the stale dist, above).
  - The remaining reds follow deterministically from base content I read in the diff. The base message is "Is it
    running?" with no `HELIO_API_BASE_URL`. The base licence is `SEE LICENSE IN LICENSE`. The base README links are
    `../docs/...`. The base description contains "read +". Base `globToRegExp` has no negation branch, and
    `orphanDistPaths` did not exist on base.

  Each new assertion therefore fails on base by construction.
- **File size.** No file created or grown by this PR is over about 400 lines: the pack check is 112 lines, the
  namespace check 171, and `readmeLinks.test.ts` 48. The README did not grow.
- **No publish, tag or token.** The diff contains none.

### Verdict: CONFIRM

### Non-blocking notes

- README line 373 still mentions `docs/agent-native.md` as plain code text, not as a link. It is harmless on npm but
  could become a link later.
- The namespace selftest covers rejection through `globToRegExp` and `tagFilterMatches`, but it has no
  `checkNamespaces`-level case for negation. Fail-closed behaviour was confirmed by a direct probe, not by a committed
  test.
