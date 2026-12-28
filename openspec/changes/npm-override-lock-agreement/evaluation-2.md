## Evaluation Report — EVAL_CYCLES=0 (evaluation-2.md)

Reviewed commit 5d3eb8fdf99433aa97325ff591d80c27ce07454a: the delta from 2579d6c2a, and whether the PASS in
`evaluation-1.md` still holds for the whole change (base 6240aa146). Trials ran on scratch copies with npm 10.9.9.

### Phase 1: Spec Review — PASS

Issues: none.

- The delta takes up suggestions 1 to 3 of `evaluation-1.md` and nothing else. `package.json` and `ci.yml` are the same as
  in the reviewed commit, and still no lock file changes, so the earlier findings on the cause, the advisories and the
  bundle install stand.
- `design.md` decision 2 names the two new flags. `changed-files.md` lists the new evidence file.

### Phase 2: Code Review — PASS

Issues: none blocking.

**Gates.** Reused for this code (`gate-run.sh check`): `check:npm-lock`, `check:npm-lock:selftest`. The commit hook log for
this commit shows lint, typecheck, format and jest passing (1425 suites, 14223 tests). Run by me: ESLint on the two
scripts, Prettier on the changed doc and scripts, `check:openspec`. All pass.

**New flags.** On main's tree with the override, the check now fails with `depth=0` and with `link=true`, where it passed
before. It also still fails under `NODE_ENV=production`, `omit=dev`, `global`, `workspaces`, `json=false`, `all=false`,
`package-lock-only=false`, `include=prod`. The real trees still pass with `depth=0` and `link=true` set.

**New self-test case.** It guards both flags: with only `--depth=Infinity` removed it goes red, and with only `--no-link`
removed it goes red, each time because the check exits 0. `evidence/red-selftest-npm-config.txt` shows the same red.

**Allowlist sentences against the three files:**

| Claim in the doc                               | Found                                                                                                       |
| ---------------------------------------------- | ----------------------------------------------------------------------------------------------------------- |
| All three are `"moderate": true`               | true                                                                                                        |
| Accepted advisories are in each `allowlist`    | true: root 1 advisory, `frontend/` 2, `helio-mcp/` none                                                     |
| Path-scoped                                    | true; the bare `parse5` entry covers the direct dependency only, as its comment says                        |
| Each with its ticket and reason                | true: HEL-1751 (picomatch) and HEL-2220 (parse5)                                                            |

No sentence in the page still says that an allowlist is empty or counts its entries.

**`npm update` line.** `npm --prefix frontend update <package>` followed literally moved an older nested entry to the patched
version inside its parent's range, and left the root lock and `frontend/package.json` alone.

### Phase 3: UI Review — N/A

No UI, backend or schema file changed.

### Overall: PASS

### Change Requests

None.

### Non-blocking Suggestions

1. `docs/dependency-management.md`, runbook step 2: "Otherwise add one to the top-level `overrides`" now follows the sentence
   on directories, so "Otherwise" no longer sits next to its condition. "If no patched release is inside that range, add an
   override to ..." reads clearly.
2. Outside this ticket: the picomatch entries in `.audit-ci.jsonc` and `frontend/.audit-ci.jsonc` say "Review-by
   2026-12-17", which has passed.
