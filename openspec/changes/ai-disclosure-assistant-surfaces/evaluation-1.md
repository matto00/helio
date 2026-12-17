## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD 38c2c8088c9ee41979549d2186c99a6cdb342477 against live-resolved base 2a037e2bb (origin/main). origin/main has
not moved since the branch point (`git log HEAD..origin/main` is empty after `git fetch`), so no merge from main is
needed yet. Re-check before the final gate.

### Phase 1: Spec Review — FAIL

- AC1 (assistant + Refine say plainly that replies are AI-generated, at least at the start of each conversation): met.
  `ActiveConversationPanel.tsx:184` (empty/new state) and `:231` (before the `role="log"` transcript, outside the live
  region); `RefinementDialog.tsx:111` (top of the dialog body). Shown once, not per message. Verified in jest, in my own
  e2e run, and in the running app (Ctrl+J drawer at 1280 light, /chat at 390 dark).
- AC2 (terms cover AI output): met with no legal edit. I checked `frontend/terms.html:119-127` (section 5 "AI features")
  and `frontend/privacy.html:214` (names Anthropic). design.md quotes the AUP sentence and the date it was read.
- Short labels (Ask answer, insight including the public viewer, both AI step editors): present and from the shared
  constants. No other file hard-codes the wording.
- No scope creep, no backend/schema/API change, no migration.
- **Issue 1 (binding constraint C1 / owner triage 2026-12-14):** `red-jest.txt` is not the verbatim raw red runner output.
  The file says so itself: "'at ...' stack lines filtered", "DOM-hint and code-frame lines condensed", "Unfiltered
  first-run output was seen in the session transcript". The Playwright red run is a hand-written summary ("Each:
  ...") and not the runner's output. workflow-state.md CONSTRAINTS C1 and the driver brief both require the raw
  output to be committed.
- **Issue 2 (planning artifacts disagree with the work):** tasks.md 4.6 is ticked, but the 390 px before/after
  measurement against main was never run. 4.5 says "composer/message area size at 390", but the spec only asserts
  `toBeInViewport()` on the empty state and records the "after" JSON. design.md D6 says "(measured against main
  before/after)". No such measurement exists.

### Phase 2: Code Review — PASS

Gates, all run fresh by me in WORKTREE_PATH after `cd frontend && nice -n 19 npm ci`:
- `npm run lint`: exit 1, with 24 errors. All 24 are in gitignored rendered files under `scripts/concertino/*.cjs`
  (`.gitignore:107`). The main checkout fails with the identical 24 errors in the same 9 files, so the executor's
  claim holds. `npx eslint . --max-warnings=0 --ignore-pattern 'scripts/concertino/**'` gives 0 problems, so no
  tracked file has a lint finding.
- Every other `.husky/pre-commit` step passes when run by hand, each with rc=0: repo-integrity, typecheck, e2e-types,
  helio-mcp-types, format:check, schemas, spec-structure, openspec and its selftest, ci-complete-needs, dependabot,
  cloud-run-cpu, scala-quality, test-temp-dir-hygiene, e2e-evidence-paths, e2e-user-cleanup (all three),
  e2e-guard-boot-wait, prune-orphan-conversations selftest, no-credential-leak, eslint-ts-rules, api-url-guard, tokens,
  and e2e-shard selftest. So the `git commit -n` bypass was for an environmental hook failure only. Both commit bodies
  say so, as CONTRIBUTING.md:400 requires.
- `npm test`: root jest 134/134 suites and 1382 tests passed; frontend 1313/1313 suites and 13278 tests passed.
- `npm --prefix frontend run build`: passes.
- Code quality: `AiNotice.tsx` (24 lines) is small and typed. Its CSS uses only tokens (`--app-text-muted`,
  `--text-sm`/`--text-xs`). The unitless line-heights match `RefinementDialog.css`, and DESIGN.md has no line-height
  token. The new component has a DESIGN.md §6 entry and a barrel export. No dead code and no TODOs.
- Tests: the red stub at bf3f5dbb8 renders `null`, and before it no surface contained the component, so every surface
  test had to fail. Between the red and green commits the tests changed only by Prettier reformatting. Nothing was
  weakened.
- File length: no file this PR creates or grows passes ~400 lines. The largest is ActiveConversationPanel.tsx at 337.
  DESIGN.md is a document, not a source file.
- files-modified.md is accurate for code and tests. It leaves out the planning artifacts, which is acceptable.
  `e2e-evidence/HEL-1875/*` is gitignored (`.gitignore:117 /e2e-evidence/`) and is correctly not committed.

### Phase 3: UI Review — PASS

Servers were started with `start-servers.sh`, with the lane DATABASE_URL (helio_hel1875) in the same command. For the
insight and Ask specs the backend was restarted keyless (`e2e-backend.sh lane-start`, ANTHROPIC_API_KEY empty). Both
servers were stopped with `stop-servers.sh` afterwards.
- `e2e/hel1875-ai-disclosure.spec.ts`: 4/4 passed (light/dark × 1280/390). It covers the assistant's new and loaded
  conversations and Refine with AI.
- Regression check, keyless: hel1744 insight author/public viewer and free-tier upsell, plus all three hel1746 Ask
  specs. 21/21 passed. Their screenshots show the "AI-generated" label on the Ask answer card
  (`e2e-evidence/HEL-1746/ask-answer-{light-phone,dark-desktop}.png`), on the insight in a phone panel
  (`HEL-1744/insight-panel-light-phone.png`) and on the public viewer (`HEL-1744/insight-public-dark-desktop.png`).
  The label is absent from the upsell and not-rendered states.
- Running app (MCP browser, port 7307 only):
  - Ctrl+J drawer at 1280 light: the sentence shows once, above the composer.
  - /chat at 390 dark: the empty state and a new 0-message conversation each show the sentence once.
  - Generate text step editor at 390 light, and Analyze with AI at 1280 dark: the hint ends with "Each row's result is
    AI-generated." once, kept inside the existing cost sentence.
- 390 px size: I measured /chat at 390 dark with the notice shown and then hidden by script, as a stand-in for "before".
  The composer textarea is 57 px tall either way. The notice is 63 px in normal flow and the panel grows by that
  amount. In a loaded conversation the sentence sits in the scrolling page before the log, with no fixed band, so the
  message area does not shrink. The requirement is met in substance, but see Issue 2: this was not measured against
  main, and the executor did not record it.
- Accessibility: plain `<p>`/`<span>` text in reading order, never inside `aria-live`. No `title`, `aria-hidden` or
  sr-only.
- Console errors seen were the 401/502 from an invalid ambient model key on the first server start, the 422 on an AI
  step preview with a keyless backend, and the 404 for a pipeline with no schedule. All come from the environment or
  existed before this change. None is caused by it.
- Refine at 390 light: the sentence wraps "AI-" / "generated" at the hyphen. This is ordinary browser line-breaking,
  it stays readable, and it is non-blocking (a visual judgment for the skeptic).

### Overall: FAIL

### Change Requests
1. **Commit the verbatim red output (C1).** Create a detached scratch worktree at bf3f5dbb8 (`git worktree add --detach
   <scratch>/red-bf3f5db bf3f5dbb8`, run setup and `npm ci` there). Run the same jest command
   (`npx jest --maxWorkers=3 aiNotice AiNotice` from `frontend/`) with no `--silent`, no filtering and no
   pipe/redirect. Also run the Playwright spec there with the lane DATABASE_URL and `--reporter=line`. Save each stdout
   unedited with the Write tool, as `red-jest.txt` (replacing the condensed file) and a new `red-playwright.txt` in the
   change dir. Remove the scratch worktree afterwards. The red commit's stub renders `null`, so the red state reproduces
   exactly.
2. **Make tasks.md 4.5/4.6 and design.md D6 true.** Either (a) measure /chat at 390 px on main (a detached worktree at
   2a037e2bb) and on HEAD, for the composer height, plus the empty-state and loaded-conversation layout in both themes,
   and record the numbers in the change dir; or (b) reword 4.5/4.6 and D6 to what was actually done, and untick
   anything not done. Option (a) is preferred, because the brief explicitly asks for the 390 px comparison.

### Non-blocking Suggestions
- `AiNotice`'s `className` prop has no caller. It could be dropped as YAGNI.
- The "AI-"/"generated" wrap at 390 px could be avoided with a `white-space: nowrap` span around the hyphenated word, if
  the skeptic judges it worth doing. Do not use a non-breaking-hyphen character, because it changes the shared string
  constant.
- Candidate MINOR follow-up, already recorded in design.md: terms.html section 5 does not name "Refine with AI" or
  "Ask about this panel".
