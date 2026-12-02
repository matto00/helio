## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed commit: 8dfe0d8779d50db8b3e71c80c615fbaee90196c9 (branch bug/refuse-split-empty-userinfo/hel-1935)
Diff base (live-resolved, resolve-review-base.sh): 0bccee9cfa419ead7e47b946b10c4c1803070108
Scratch evidence: /home/matt/Development/helio/.concertino/scratch/HEL-1935/eval-*.txt

### Phase 1: Spec Review — PASS
Issues: none

- AC1 (strip `[\t\n\r]` before the raw `@` scan): `helio-mcp/src/config.ts:57`
  `const parsedText = raw.trim().replace(/[\t\n\r]/g, "");` feeds `rawAuthority`. The strip lives in the shared
  `validateApiBaseUrl`, so `loadConfig` (config.ts:87) and `loadHttpConfig` (httpConfig.ts:80) both get it.
- AC2 (three ticket forms refused, both modes, fixed message): rows added to `USERINFO_CASES` in
  `config.test.ts:21-23` and `httpConfig.test.ts:23-25`. The existing table assertions check the variable name,
  the word "userinfo", the needles and that the value is not echoed.
- AC3 (red first): re-derived independently. I put main's config.ts into the worktree temporarily, ran both spec
  files, then restored it with `git checkout HEAD -- helio-mcp/src/config.ts` and confirmed the tree was clean.
  Result: 12 failed, 80 passed, 92 total. The failing-test list is byte-identical to the 12 `●` lines in the
  committed `red-run.txt` (checked with `diff`). The red run being committed with the fix, not before it, follows
  the ticket's "or kept as evidence if the pre-commit hook refuses it" clause.
- AC4 (`https://h/a@b` still loads): the existing GUARD test passes, and the fuzz (below) found 0 false refusals.
- AC5 (no new "credential"): the added lines under helio-mcp/src contain no match (grep exit 1).
- Driver addition 1 (a mutation removing the strip goes red): re-run, see Phase 2.
- Driver addition 2 (other WHATWG normalizations): design.md Decision 2 lists each one with probes
  (`probes.txt`). Leading and trailing C0 controls are pinned by GUARD rows, backslash with tab by
  `"https:\\\t\\@h"`, and CR and CRLF by rows of their own. `%40` and fullwidth `@` throw in host parsing, so they
  are refused as not absolute. I checked this further with an oracle fuzz against the real `validateApiBaseUrl`.
  71,015 distinct trimmed inputs: 8 templates (`https://@h`, `http:@h`, `https:@h/p`, `https://@h:80/x`,
  `https://h/a@b`, `HTTP://@h`, backslash and triple-slash forms), each with 1–2 insertions from tab, LF, CR,
  U+0001, U+001F, VT, FF, space, `\`, `/`, NBSP, U+FEFF, `:` and `@` at every position. The oracle inserts a marker
  before the `@` and asks `new URL` whether the marker landed in username or password.
  At HEAD: 0 misses (parser sees userinfo but the value was not refused) and 0 false refusals.
  Main's config.ts (copied to scratch) on the same corpus: 1,572 misses, all tab/newline/CR placements. So the
  oracle catches the bug, and the fix closes every case in the corpus.
  (eval-fuzz-out.txt, eval-fuzz-main-out.txt)
- Tasks 1.1–3.1 are all checked and match the diff. Scope: only the three allowed files plus the change directory
  (C15 honoured). The spec delta MODIFIES the full "API base URL is validated at configuration load" requirement
  and keeps every existing scenario (diffed against `openspec/specs/mcp-request-path-safety/spec.md`).
- CONSTRAINTS C1–C5 and C12–C16: honoured. No env files touched, no servers, no DB, jest capped at 3 workers.

### Phase 2: Code Review — PASS
Issues: none

Gates were run fresh by me in WORKTREE_PATH. No frontend/** or backend/** files changed, so I ran the helio-mcp
equivalents:
- Full helio-mcp jest (repo root, `--maxWorkers=3`, nice 19): 87 suites, 977 tests, all passed.
- config + httpConfig specs at HEAD: 92 of 92 passed.
- helio-mcp `npm run typecheck`: exit 0. eslint `--max-warnings=0` on the three source files: exit 0.
  `prettier --check` on every changed file: clean. `check-openspec-hygiene.mjs`: clean.

Mutations (re-run by me; each mutant was reverted with `git checkout HEAD -- helio-mcp/src/config.ts`, and the
tree was clean afterwards):
- (a) strip removed (`raw.trim()`): 12 failed. All six new tab/newline/CR rows fail in both files.
- (b) strip only `\t`: 6 failed. The `\n`, `\r` and `\r\n` rows fail in both files.
- (c) extra, mine: strip `[\t\n]` only, with no `\r`: 4 failed. The `\r` and `\r\n` rows fail, so CR is pinned
  separately.

Code quality: a minimal one-line change. The `rawAuthority` doc comment now states its precondition. Naming is
clear and there are no magic values. The regex is exactly the WHATWG tab-or-newline set. No dead code, no
over-engineering, and the error text and returned value are unchanged.

### Phase 3: UI Review — N/A
helio-mcp-only change (helio-mcp/src/config.ts and two test files, plus openspec/changes/**). None of the Phase 3
triggers match (frontend/**, ApiRoutes.scala, schemas/**, openspec/specs/**: the spec delta is under
openspec/changes/, not openspec/specs/). No dev servers were started.

### Overall: PASS

### Change Requests
none

### Non-blocking Suggestions
- `config.test.ts:28-29` and `httpConfig.test.ts:30-31`: the two leading/trailing-C0 GUARD rows run under the
  table's shared "RED-FIRST rejects userinfo …" title, although they already pass on main. Only the comment above
  them says GUARD. If the RED-FIRST/GUARD naming is meant to be machine-readable, a separate `it.each` titled
  GUARD would label them truthfully.
