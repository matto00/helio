## Context

- `CONTRIBUTING.md` (415 lines) has no test rules. Two texts contradict them: its `@prod-build` section ("with the tag
  and nothing else") and `e2e/README.md` ("one file per scenario", "Consistent naming is not enforced").
- 351 of 361 browser files carry a ticket number, and 206 spec files have a theme or size loop. A check of the whole
  tree would be red on day one, so the check must judge the change, not the tree.
- CI's `frontend` job checks out at depth 1 and can't read a diff. HEL-2298 (lands first) reads `git diff HEAD^1 HEAD`
  at depth 2 in another job, and makes the hook an allow-list of `npm run <name>` lines.
- `typescript` is a root devDependency, already used by `scripts/check-node-root-encoding.ts.mjs`.

## Goals / Non-Goals

**Goals:** the owner's six rules in one place; four checks that judge only what a change adds or removes; under 10 s in
total with the self-test; every false alarm answerable in one line; no silent pass. **Non-Goals:** the time limits, the
nightly run, existing tests, judging truth.

## Decisions

**D1. The rules text.** One section `## Test rules` in `CONTRIBUTING.md`, before `## E2E latency tests`. It holds, in
the owner's words shortened, exactly these six rules. Each gets one example.

1. Use the cheapest test that can catch the fault. A new browser test carries a label that says why it needs a browser:
   `@flow` (several pages through the real backend), `@layout` (real sizes), `@colour`, `@focus`, `@browser` (storage,
   timing, network).
2. One theme and one size, except for colour tests (both themes) and width limits (just either side of the limit). The
   second theme and the extra sizes run nightly.
3. A ticket adds at most 45 seconds of browser test time, and a whole CI run stays under 350 runner minutes.
4. Extend an existing test before adding a file. Name browser files by feature, not by ticket.
5. A fix's proof becomes a permanent test only if the fault could come back. Other proof is saved with the ticket.
6. Any ticket may remove a test if the PR names the test that still catches the fault and shows it failing on a
   deliberate fault. Tests for sign-in, permissions, row-level security, secrets, billing and data loss need the owner's
   yes. (Added by the owner's later decision: the `behaviour removed: <what>` note, D8.) Below the rules, marked as notes and not as rules: what counts as new, how to answer each failure, what the
   check can't see (D8), and the status of two parts that aren't built (the nightly run, HEL-2306; the check of the two
   limits, HEL-2307).

**D2. One settings file, `test-rules.json` at the root.** `browserSecondsPerTicket: 45`, `ciRunnerMinutes: 350`, and
`browserTestLabels` as name to meaning. Nothing else. The check fails if the file is missing, unreadable, or has a
non-positive number or an empty label list, and if the `## Test rules` section doesn't state both numbers with their
units and every label. So the text and the file can't drift, and both numbers have a reader before HEL-2307.

**D3. Which change is judged.** `trees.mjs` returns two trees (base and head) or throws; a throw exits 1 with the fix.

- _CI_ (`GITHUB_ACTIONS` is `true`): `HEAD^1` against `HEAD`. `frontend` gets `fetch-depth: 2`. On a pull request
  (`GITHUB_EVENT_NAME` is `pull_request`) the checkout is the merge commit, so HEAD must have two parents and `HEAD^1`
  is the base tip: the diff is the PR's net change, also for a batch PR. On main `HEAD^1` is the previous squash commit.
  No parent readable means failure.
- _Local_: the index (so the hook judges exactly what is committed, also with `commit -a`, through git's own
  `GIT_INDEX_FILE`) against the merge base with `origin/main`. During a merge the candidates are
  `merge-base(origin/main, HEAD)` and `merge-base(origin/main, MERGE_HEAD)`; the later one wins, so merging main never
  blames the lane for main's files. No `origin/main` or no merge base means failure, with `git fetch origin main` as
  fix. Unstaged or untracked test files are named in a note, since they were not read.
- _By hand_: `--base <ref> --head <ref>` compares two commits. Used for the replays in D9. The output always states the
  mode, both commits and how many test files were compared. An empty diff between two readable trees passes and says so.
  Files are read with one `git cat-file --batch`.

**D4. New and removed tests.** Three kinds: browser (`e2e/**/*.ts`), jest (`*.test.*` and `*.spec.*` with a
`.ts/.tsx/.js/.jsx/.mjs/.cjs` ending outside `e2e/`, as `jest.config.cjs` matches both), backend
(`backend/src/test/scala/**/*.scala`). For each kind, collect the tests of every changed file at base and at head. Two
tests are the same if they have the same title in the same file, then the same title and body in another changed file of
that kind, then the same title there, then the same body (whitespace ignored). Pairs in different files whose bodies
differ are printed as a note, so a reviewer can see a chance match. What is left at head is _new_; what is left at base
is _removed_. So a moved, split or reworded test is neither. A test that changes kind (browser to jest) is a removal.


**D4, last round (added before evaluation, driver): retitled and edited in place.** Tests left over after the rounds
above pair when they are in the same file (or its renamed path), of the same kind, and clearly the same test, edited.
Measure: the share of body lines in common (twice the common lines over both line counts; a line counts when it holds a
letter or digit and isn't a comment; a TypeScript function's own header isn't a body line) and the share of title words
in common. A pair needs `lines >= 0.85`, or `lines >= 0.5` and `title >= 0.8`. A body of three lines or fewer only takes
the second form. All candidates are sorted by line share, then title share, and taken closest first, one to one. A null
body (`(whole file)`) never pairs. Every pair made here is printed as a note with both titles. The thresholds were set on
the replay data (`evidence/replay.md`): retitles sit at 0.5 to 0.93 lines with titles of 0.82 or more, replaced checks
below 0.85 lines with titles under 0.8. They are fitted to that sample. Risk: a test replaced by a very similar one is
paired, so no entry is asked; the note is the only trace, and CONTRIBUTING.md lists it under what the check can't see.

**D4, after evaluation 5 of HEL-2281: a test extended and retitled.** The shared-line measure divides by both
versions, so a test that kept all 24 of its lines and gained 15 scored 0.76 and read as one removed and one new, although
CONTRIBUTING.md said keeping 85% of its lines is enough. A pair is now also made when `kept >= 0.85`, `kept` being the
share of the old test's lines that are still there, again only when the shorter body has more than three lines. The other
two conditions, every number and the closest-first order (shared lines, then title) are unchanged. The note prints both
figures: `N% of the old lines kept, M% alike`.

_A small removed test inside a big new one._ Such a new test pairs with the removed one when it holds 85% of its lines,
so no survivor is asked, and the new test counts as old: no label is asked for it either. Pairing is one to one, so one
big test hides at most one removal, and a closer candidate is taken first. The note shows it (all lines kept, a low
`alike`). That is accepted as enough: the check already can't judge whether a paired test still catches the fault, and
reviewers read the notes. A tighter limit (ask `lines >= 0.5` too on the `kept` path, so the new body is at most about
three times the old) is not built.


**D4, after evaluation 1.** Browser files are `e2e/**/*.ts` and, for test names, every ending Playwright runs
(`.spec.|.test.` with `[cm]?[jt]sx?`). A Scala body runs over every bracket group that follows it and everything else on
the same line (a `.`, `with`, `catch` or `finally` carries it on from a new line too; `;`, `,` or a closing bracket ends
it), so `in withServer(x) { fake => ... }`, `in withServer(x).run { ... }`, `in new Fixture with Other { ... }` and
`in try { ... } finally { ... }` are read to the end of the block. A pair that shares
neither file nor title is printed as a note. A head file that can't be parsed fails and says so; a base file that can't
be parsed, which the change can't fix, is read as holding no test, with a warning note (so deleting it still asks for a
`(whole file)` survivor, and its tests at head count as new).

- TypeScript and JavaScript use the `typescript` parser: calls to `test`/`it` (and names bound to `*.extend(...)`),
  including `.only`, `.skip`, `.fixme`, `.fail`, `.each`, with a title and a function. A template title is compared by
  its source text.
- Scala uses `"title" in` (also `s"..."`, `"""..."""`, `taggedAs`, `ignore`), `name in {` with the name's source text as
  title (`PipelineSchedulerServiceMaintenanceHooksSpec.scala:41`), and `test("title")` (`DevEnvSpec.scala`), outside
  comments, with brace matching for the body.
- A deleted file with a test name (`*Spec.scala`, `*.test.*`, `*.spec.*`) in which the reader finds no test counts as
  one removed test titled `(whole file)`, so a form the reader doesn't know can't disappear silently. A changed file
  like that is named in a note.
- A head file that can't be parsed fails the check and is named.

**D5. Labels.** A new browser test needs at least one tag from `browserTestLabels`, as a string literal in its own `tag`
or in the `tag` of a `describe` around it: `test("...", { tag: "@layout" }, ...)`. Playwright tags are native, can be
selected with `--grep`, and don't change which project runs (`playwright.config.ts` looks only for `@prod-build`).
Alternative: a comment. Rejected: Playwright and HEL-2306 couldn't select on it.

**D5, after evaluation 1.** An added (not renamed) e2e file with a test name in which no test is read, such as a call to
a shared suite, fails as `label` unless a `describe` in it carries a listed label. It is left alone when it was moved or
split off: every line of it, imports aside, was in a browser file the change touches, and at least one of them left that
file. So is a file of calls to suites a touched file already calls, whose list arguments hold only entries that left
that file (HEL-2283 moved one modal case into a new group this way). Each entry that left excuses one new entry: one
taken into an existing file is used up, and a file moved line for line needs one for each entry it lists too (the
lines of a list over several lines look the same in two new files). A copy beside an unchanged original,
or a call with another argument, is new.

**D6. File names.** Any added path under `e2e/` (spec or helper) whose file or folder name holds `hel` + digits, with or
without a dash, fails. A rename or a split part is a new name too: that is the moment to name it by feature.

**D7. Loops.** A finding is a pair (loop, test) that is not at base: a new test in an old loop, a new loop around or
inside an old test, or a changed loop header. A loop in a helper is paired with its named function.

- Loops seen: `for...of`, `for...in`, `for(;;)`, `.forEach`, and `.map`/`.flatMap` whose callback declares or awaits.
- A loop is about _themes_ if its variable or list names `theme` or holds `"light"` or `"dark"`; about _sizes_ if it
  names `viewport`, `width`, `breakpoint`, `size(s)` or `vp`, or lists two or more numbers from 320 to 2560. A list held
  in a `const` of the same file is looked up. A literal list with one entry is not a loop over anything. `x.size` is
  ignored.
- Answers: a theme loop is fine for a test labelled `@colour`. Anything else needs `// sweep: <reason>` on the loop's
  line or the comment line above it, with a reason of at least three words that isn't the message's own `<...>`.

**D8. Removed tests.** The PR adds `removed-tests.json` in its change folder, `openspec/changes/<name>/`. A PR without
an OpenSpec change uses `openspec/changes/archive/<date>-<name>/removed-tests.json`, because `check:openspec` refuses an
open change folder without tasks. The message and CONTRIBUTING.md print both paths. The file is a list of
`{ "removed": [{file, title}], "survivor": {file, title}, "fault": "what was broken on purpose, and where the red run is" }`.
The check reads every such file that the change adds or edits, so the file moves with the archive, needs no cleanup,
never conflicts between lanes, and works in the hook, on a PR and on main. The survivor is judged by what exists at
head (a second test with a removed one's title can survive) and must not be skipped, fixme'd or ignored.

A second kind of entry answers a removal that no test can survive (a feature deleted or a change reverted; owner,
2026-12-27): `{ "removed": [{file, title}], "behaviour removed": "<what>" }`. It is the smallest shape beside the first:
the same `removed` list, and one string key that replaces `survivor` and `fault` (no survivor, so there is no fault to
show). `<what>` must not be empty or the message's own placeholder; text of invisible characters only counts as empty,
for `<what>` and for a survivor's `fault`. An entry
has exactly one of the two shapes; both, neither or any other key fails, and the removed test then still has no answer.
Each accepted note is printed, also when the check passes, as
`behaviour removed (check that it is true): "<title>" in <file>: <what> [<list file>]`, with `<what>` on one line. The
check does not judge whether it is true or whether the test is for a protected subject: reviewers do.

The failure message prints both entries ready to fill in and reminds that the protected subjects need the owner's yes,
with either answer. Entries are read by one function per kind of entry. An entry of either kind for a test that the
change doesn't remove (an old file that moves) is a note, not a failure, and is not printed as accepted. Two entries for
one test are each judged. Alternatives: the PR body or a commit trailer (not readable in the hook or on main), one tracked list
(conflicts, grows for ever). The rules text and the output list what no check here sees: whether a label, reason,
survivor or note is true; a protected subject; a removed case in a `*.selftest.*` script; a test emptied, skipped or excluded by
`testIgnore`; a list that got shorter; the same check written out twice instead of looped; a list imported from another
file under a neutral name; a title that moved to an unrelated test.

**D9. Proof.** Self-test cases with throwaway git repositories (`gitChildEnv`), at least one red and one green for each
finding and each failure mode of D3. Planted faults: one per check, by mutating the module and showing the self-test
red. Replays with `--base/--head`: the branches of HEL-2299 (once it has commits), HEL-542 (which holds HEL-2288's
files), HEL-2288 and HEL-2298 (deletes 17 backend test files, the best real sample of removals), and the last 60 commits
of main, with every finding read and sorted into right or false. Watch for number lists that aren't sizes, such as
`[400, 404, 500]`. A false alarm that one line can't answer is fixed before hand-back.

**D10. Files and wiring.** `scripts/check-test-rules.mjs` (command line) and `scripts/check-test-rules/*.mjs` (settings,
trees, TypeScript tests, Scala tests, matching, the four rules); the self-test the same way under
`scripts/check-test-rules.selftest.mjs` and `scripts/check-test-rules-selftest/`. Every file under 400 lines, aim
at 250. Two hook lines and two `frontend` steps by npm script name, so `check:precommit-ci-parity` covers them. The hook
line of the check stands right after `check:repo-integrity`, at the top; the self-test line stands with the other
self-tests. The check reads `openspec/changes/`, so by HEL-2298's rule it must stay above the report-only exit and join
`ALWAYS_RUN` in `scripts/check-precommit-ci-parity.mjs`. That list isn't on main yet: task 3.5 does it in the merge from
main, and the merge isn't done without it. On main under result reuse (HEL-2294) `frontend` is skipped: the PR run
judged the same tree.

## Gate-Chain Implications Checklist

- **What does it execute?** `node scripts/check-test-rules.mjs` and its self-test. They read git objects and run no code
  from the tree. The self-test runs `git` in temporary repositories.
- **What environment does it inherit, and from where?** The check inherits the hook's `GIT_DIR` and `GIT_INDEX_FILE` on
  purpose (it must read the index being committed). It picks its mode from `GITHUB_ACTIONS` and `GITHUB_EVENT_NAME` and
  reads no other variable. The self-test inherits none of these: every child gets `gitChildEnv` (an allow-list, so no
  `GIT_*` and no `GITHUB_*`) plus the two mode variables that its case sets. One case runs the self-test's local cases
  with `GITHUB_ACTIONS=true` in the parent.
- **Does it write anything outside its own sandbox?** The check writes nothing. The self-test writes only under
  `mkdtemp(os.tmpdir())` and removes it.
- **Does it behave differently from a linked worktree than from a main checkout?** No. `MERGE_HEAD` is found with
  `git rev-parse --git-path`, and a self-test case runs the check in a linked worktree.
- **What happens on its first run?** It judges this PR: no e2e or test file is removed, so it passes. Existing files are
  not flagged. A checkout that never fetched `origin/main` fails with the command to run.

## Risks / Trade-offs

- [A test rewritten into a similar one is paired, or a retitled one rewritten heavily is not] -> the first prints a
  note with both titles (D4, last round); the second is one entry that names the new title.
- [A false `behaviour removed` note lets a test go with nothing in its place] -> the owner allowed the note on
  2026-12-27; the check prints every accepted one, and reviewers must check it (D8).
- [Lanes in flight add files named after tickets] -> D9 replays them; HEL-542 and HEL-2288 land first, and the driver
  gets the list.

## Planner Notes

- Self-approved: jest and backend removals are covered too, because the ticket says "a removed test" and most tests for
  the protected subjects are backend tests. Labels, names and loops stay browser-only, as the rules say.
- Self-approved: `e2e/README.md` is corrected, not checked, and so is the comment at `playwright.config.ts:34`. The PR
  template stays as it is.
