## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 6c2a8d73f (plan files staged, not committed). Branch `task/faster-self-tests/HEL-2298` (81747a7f8) was read through git objects.

### What I verified (with evidence)

- **Prior reports:** `prior-reports.sh` printed `READY count=1`. I read `skeptic-design-1.md` in full.
- **AC coverage:** each "Done when" point has a decision and a task: the text (D1, 2.1, 2.2), the numbers file (D2, 1.2), the four failures (D5-D8, 1.5), and the self-tests with the 10 s limit (D9, 3.1, 3.3). No task goes beyond the ticket. The strict reading of removals follows the driver note in `ticket.md`, so I did not judge it.
- **Validity:** `openspec validate test-rules-and-checks --strict` says valid. `check-spec-structure.mjs` reports 0 issues.
- **CI base:** `ci.yml` triggers only on a push to main and on a pull request to main. The `frontend` job checks out with no `fetch-depth`, so depth 1, and runs root `npm ci`. HEL-2298 does not touch that checkout; it uses depth 2 in `backend-compile`. So D3's `HEAD^1` works for both events.
- **HEL-2298's hook shape:** `checkHookShape` accepts only `npm run <name>` lines and requires every `ALWAYS_RUN` name before the exit. A line right after `check:repo-integrity` stands above the exit, as D10 says.
- **Child environment:** `gitChildEnv` in `scripts/lib/git-child-env.mjs` is an allow-list of six names. No `GIT_*` or `GITHUB_*` name is on it, so the checklist's answer is true.
- **Gate-Chain Implications Checklist:** all five questions are there in the required wording, with concrete answers that match the design. `test-gate-in-isolation.sh` treats the script's own exit code as informational, so a check that refuses a fixture without `origin/main` does not break task 3.3.
- **Test readers against the tree:** 1,294 classes extend `AnyWordSpec`. The two bare `name in {` titles and the two `AnyFunSuite` files are the forms D4 now names. Local helpers called `it(...)` in `e2e/hel1835-*` and `hel1023-*` take no title and function, so D4 ignores them.
- **Lanes in flight:** HEL-2288 adds `e2e/hel2288-*.spec.ts` and `e2e/support/hel2288.ts`. HEL-542 holds both and adds `e2e/hel542-*.spec.ts`. HEL-2299 has one commit, its plan. This matches D9 and the risk list.

### Stated selection criterion

"A check of the whole tree would be red on day one, so the check must judge the change, not the tree."
Goals line: "the owner's six rules in one place; four checks that judge only what a change adds or removes; under 10 s in total with the self-test; every false alarm answerable in one line; no silent pass."

### Prior change requests

- skeptic-design-1.md #1: "**D10 and task 1.6: say where the hook lines go, and add the check to `ALWAYS_RUN`.**" (required: "`check:test-rules` above the exit and in `ALWAYS_RUN`; the self-test line below the exit; and a task to do this on top of HEL-2298, with the parity self-test re-run") — RESOLVED. D10 places the check right after `check:repo-integrity`, puts the self-test "with the other self-tests", and adds it to `ALWAYS_RUN`. Task 3.5 does it in the merge from main, with a self-test case and a re-run of the parity check and self-test. The "before and after HEL-2298's allow-list" claim is gone.
- skeptic-design-1.md #2: "**D4: the jest pattern misses `.spec` files.**" (required: "cover both suffixes outside `e2e/`, with a self-test case for a removed `.spec.ts` jest test") — RESOLVED. D4 now covers `*.test.*` and `*.spec.*` with all six endings outside `e2e/`. The self-test case is covered by D9's "at least one red and one green for each finding", but not by name; see the notes.
- skeptic-design-1.md #3: "**D4: the Scala reader misses two forms that exist today, so their removal passes silently (against C2).**" Three arguments:
  - "read `test("...")`" — RESOLVED (D4, Scala bullet, cites `DevEnvSpec.scala`).
  - "For titles that are not literals, either read them by source text ... or list them in D8" — RESOLVED (D4: "`name in {` with the name's source text as title").
  - "a fail-closed rule for a changed or deleted `*Spec.scala` or jest file in which the reader finds no test, or a D8 line saying why not" — RESOLVED. A deleted file counts as one removed test titled `(whole file)`; a changed one is named in a note. The spec has a scenario for the deletion.
- skeptic-design-1.md #4: "**D3, D9 and the checklist: name the variables that choose the mode, and isolate the self-test from them.**" (required: "name the variable (for example `GITHUB_EVENT_NAME`), list both in the checklist, and state that every self-test child sets or clears them itself") — RESOLVED. D3 names `GITHUB_ACTIONS` and `GITHUB_EVENT_NAME`. The checklist lists both and gives every child `gitChildEnv` plus the two mode variables. One case runs with `GITHUB_ACTIONS=true` in the parent.
- skeptic-design-1.md #5: "**D8: "in its own folder under `openspec/changes/`" does not work for a PR without an OpenSpec change.**" (required: "state the path for a PR with no change folder, and have the failure message and the CONTRIBUTING text print it") — RESOLVED. D8 gives the `archive/<date>-<name>/` path and says that the message and CONTRIBUTING.md print both. `check-openspec-hygiene.mjs` confirms why: it reports `no-tasks` for open changes, and for archived folders looks only for `files-modified.md`.
- skeptic-design-1.md #6: "**D1 rule 2: keep the reviewer sentence out of the owner's rule.**" (required: "move it to the text below the rules, worded as a note ... or drop it. The same goes for "until that run exists (HEL-2306), leave them out"") — RESOLVED. The reviewer sentence is gone. The status of HEL-2306 and HEL-2307 is in the text "marked as notes and not as rules".

### Criterion drift

Unchanged. The criterion sentence is word for word the one round 1 recorded. The Goals line only gained "the owner's six rules in one place".

### Verdict: CONFIRM

The revised plan answers all six requests with real changes, and I found no new fault that blocks execution.

### Non-blocking notes

- **Tests registered through a helper call are not in D8's list of what the check can't see. Please add them.** `WideSchemaReadCountsSpec.scala` registers its tests with `family("GET /api/data-sources (list)") { ... }`. `DraftSaveApiSpec.scala` uses `rejected("...") { ... }`, `ConnectorBrandRoutesSpec.scala` uses `refused(...)`, and `WebhookSigningSecretBodySpec.scala` uses `behave like refused(...)`. Removing one such call removes a test and nothing is reported. The first file at least gets the "no test found" note; the others don't. One phrase in the list keeps the text and the output honest.
- **A moved file without recognised tests:** pair it by content before counting `(whole file)`, or moving `WideSchemaReadCountsSpec.scala` raises the false alarm the ticket rules out. A self-test case would settle it.
- **Titles built from several strings:** about 72 backend titles are joined with `+` over two or more lines. The reader should take the whole expression as the title, not only the last piece before `in`.
- **Rule 5's second sentence:** "Other proof is saved with the ticket" comes from plan.md, not from the six rules in the ticket. By C1 it fits better among the notes below the rules.
- **D1's layout:** the paragraph that starts "Below the rules, marked as notes" is glued to item 6. Read it as a separate paragraph when writing CONTRIBUTING.md.
- **Self-test case:** write one for a removed `.spec.ts` jest test by name, since that was the gap in round 1.
- **Task 3.5:** HEL-2298's hook comment says "Of the four checks above" and the comment on `ALWAYS_RUN` names which checks read the report files. Update both in the same merge.
- **Two tests with one title in one file:** entries are `{file, title}`, so removing one of them and naming the other as survivor would be refused as "in a `removed` list". Judge the survivor by what still exists at head.
