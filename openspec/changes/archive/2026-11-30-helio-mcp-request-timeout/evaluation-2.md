## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD: ad36c835b5bb82aa82fb6b04239afadb700ecc94 (base e9969629ae50210b261f3af1202f6ef19dc6a4d8, resolved live).
New since cycle 1: ad36c835b (httpApp.timeout.test.ts, single default, inner abort check dropped, red evidence regenerated).

### Phase 1: Spec Review — PASS

Unchanged from evaluation-1 (all three ACs, C1-C5 honoured). Cycle-2 diff adds no scope. No added helio-mcp line
contains "credential"; the backend-unreachable template is untouched by this commit.

### Phase 2: Code Review — PASS

Gates (fresh, in WORKTREE_PATH): `npx jest --maxWorkers=3 helio-mcp` 87 suites / 908 tests passed (cycle 1: 86 / 907;
+1 is the new httpApp.timeout.test.ts); `eslint helio-mcp --max-warnings=0` clean; prettier check on helio-mcp and the
change dir clean; helio-mcp `typecheck` and `build` clean. No frontend/backend files changed.

Cycle-1 change requests:
- CR1 (pin HTTP-mode wiring): addressed. `helio-mcp/src/httpApp.timeout.test.ts` wraps the real `HelioHttpClient`
  with `jest.fn` + `Reflect.construct`, starts the app with `HELIO_API_TIMEOUT_SECONDS=77`, and asserts the
  per-request client was built with `requestTimeoutSeconds: 77`. I deleted httpApp.ts's
  `requestTimeoutSeconds: config.apiTimeoutSeconds,` in a throwaway worktree at ad36c835b: exactly that test goes red
  (1 failed / 206). It runs a real local backend and MCP server (harness, ~5 s) but waits on no timeout.
- CR2 (red evidence): addressed. I reproduced red-run.txt independently (committed tests, the five source files at
  e9969629a, the same 12 spec files): `Test Suites: 5 failed, 7 passed, 12 total`, `Tests: 2 failed, 122 passed,
  124 total`, the same five failing suites — matches red-run.txt L95-96 exactly.

Other cycle-2 changes:
- Single default: httpClient.ts now imports `DEFAULT_API_TIMEOUT_SECONDS` from config.ts; no stale
  `DEFAULT_REQUEST_TIMEOUT_SECONDS` reference remains. Changing the fallback to 31 turns "defaults to 30 seconds when
  the config sets none" red.
- Inner `if (abortError) throw abortError;` dropped: behaviour preserved. Removing the remaining (outer) check turns
  5 tests red, so the outer catch is the one load-bearing mapping and it is guarded.
- Sample re-run: M1 (timer fires nothing) still 5 red, same set as mutation-results.txt.

### Phase 3: UI Review — N/A

helio-mcp only; no UI-trigger paths changed. No servers started.

### Overall: PASS

### Non-blocking Suggestions

- `red-run-note.txt` lists `httpApp.timeout.test.ts` under "compile-time red" and attributes the "2 failed tests in
  total" to httpClient.test.ts. red-run.txt (L58-82) shows httpApp.timeout.test.ts compiled and failed
  behaviourally (`requestTimeoutSeconds` missing from the constructor args); the two failed tests are the HEL-1381
  rewrite and that one. The committed red-run.txt itself is accurate; only the note's classification is off by one
  suite. Worth a one-line fix when the change is archived.
- httpClient.ts is about 555 lines (soft budget ~250, CONTRIBUTING.md L24): propose a split in the PR description.
- A non-abort failure while reading a 2xx body still escapes untyped (pre-existing; possible follow-up).
