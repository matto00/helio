## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: 5a51b69662a4134a752f4a7055c2c502565c2c1d (single commit `HEL-1917 Reject userinfo in HELIO_API_BASE_URL at config load`).
Diff base (resolved live with resolve-review-base.sh): 512c130597fde6e2f87c695b6a89fb3623fe0c51. origin/main is now at 28216fe87 (HEL-1912); `git merge-tree --write-tree origin/main HEAD` merges cleanly (the README edits avoid the HEL-1912 timeout row).

### Phase 1: Spec Review — PASS
- AC1 (config load refuses a base URL with userinfo; message does not echo it; red on main): met. `validateApiBaseUrl` (helio-mcp/src/config.ts:54-58) is the single rule shared by `loadConfig` and `loadHttpConfig`. The fixed message interpolates only `${expected}`. The tests cover user only, user:password, `%40` in the password, `:pw`, empty `@`, `:@`, `http:@h`, `HTTPS://@h` and the triple-slash form in both entry points (config.test.ts, httpConfig.test.ts), plus a path-`@` guard. red-run.txt shows 22 failures on unchanged config.ts: 9 cases x 2 entry points + 4 startup cases. The path guard passes on main, as it should.
- AC2 (HEL-1904 masking stays): met. requestUrl.ts, httpClient.ts and index.ts are untouched. userinfoStartupLine.test.ts is adapted, not deleted (design Decision 4).
- No AC was reinterpreted. The decision to refuse empty userinfo is documented as breaking (proposal.md, design.md Decision 1a).
- All task items are [x] and match the diff. Mutation (c) is honestly recorded as belt-and-braces: mut-c.txt shows 81/81 green.
- No scope creep. No API or schema surface is affected. The spec delta matches the behaviour.
- CONSTRAINTS honoured: C15 (httpClient.ts not in the diff; README changes are two sentences below the tables, with no row re-padded; 0 added lines matching "credential" under helio-mcp/src). C12 (red run committed with the implementation because the hook refused a red-only commit; the executor disclosed this in files-modified.md, and the constraint text allows it). C13 (mutation outputs are in main .concertino/scratch/HEL-1917).

### Phase 2: Code Review — PASS
I ran these gates myself in WORKTREE_PATH. Outputs are in /home/matt/Development/helio/.concertino/scratch/HEL-1917/eval-*.txt.
- `npm run lint`: exit 0
- `npm run format:check`: exit 0
- `npm run check:helio-mcp-types`: exit 0
- `nice -n 19 npx jest --maxWorkers=3 helio-mcp/src` (repo root): 82 suites, 923 tests, all passed
- `npm run check:openspec`: exit 0. `npm run check:no-credential-leak`: exit 0
- No frontend/** or backend/** files changed, so the frontend build and sbt gates do not apply.

Independent mutation (a), run by me and then reverted (tree confirmed clean): appending `(${raw})` to the userinfo message turns 21 tests red (eval-mut-a.txt). This matches the executor's mut-a.txt. The executor's mut-b.txt shows the raw-`@` check removed turning 9 tests red, as expected for the empty-userinfo forms.

Code quality: `rawAuthority` is small, documented and pure. The check order follows Decision 2 (after the scheme check, before query/fragment). The existing `ftp://` test still reports the scheme. No `any`, no dead code, no inline FQNs.

### Phase 3: UI Review — N/A
Only helio-mcp/** and openspec/changes/** changed. No trigger path matched, so no servers were started.

### Overall: PASS

### Change Requests
none

### Non-blocking Suggestions
- specs/mcp-request-path-safety/spec.md: the scenario is still titled "Startup line masks userinfo", but its body now describes a refusal with no targeting line. Consider renaming it to "Startup refuses a userinfo base URL without echoing it".
- helio-mcp/src/userinfoStartupLine.test.ts:3: the rewritten doc-comment line is long (Prettier does not wrap comments). Consider wrapping it. The `describe("startup line (HEL-1904)")` title could also name HEL-1917.
- Exotic input: WHATWG strips ASCII tab/newline anywhere, so a value like `https:/<TAB>/@h` parses as empty userinfo. `rawAuthority` stops at the second `/` and misses it. This is harmless (the empty form works at request time, and nothing secret is leaked). If wanted, strip `[\t\n\r]` from the raw value before `rawAuthority`.
