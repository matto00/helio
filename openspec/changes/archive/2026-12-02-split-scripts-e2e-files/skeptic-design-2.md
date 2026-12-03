## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 7ac718671905ce190b3d61a332ab05d5da144f84. The planning artifacts are untracked in the change dir.

### What I verified (with evidence)

- Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=task/split-scripts-e2e-files/HEL-1946`.
- Round-1 CR2 (schema-drift pin) is resolved. `scripts/check-schema-drift.selftest.mjs:157` reads only the entry. D2
  now prescribes repointing that read to the entry plus every module, proving it red with a planted `=== "form"`, and
  running the CI-only selftest explicitly.
- Round-1 CR5 (fixture exclusion) is resolved. `scripts/check-e2e-prod-build-projects.selftest.mjs:49-63` uses
  `hel1631-draft-mode.spec.ts` as data. `.github/dependabot.yml:65` is a comment.
- Round-1 CR6 (uncovered AC) is resolved well enough, given the driver ruling: task 6.1 now records the search and
  escalates.
- Round-1 CR7 (env variables) is resolved. `playwright.config.ts:40` reads `HELIO_E2E_PROD_BUILD`.
  `e2e/support/hel1582Phone.ts:417-420` is the `HELIO_E2E_SLOW` runtime skip. `e2e/support/db.cjs:42-46` reads
  `process.env.DATABASE_URL` and strips `^jdbc:`, so C14 holds.
- Round-1 CR3 (credential-guard constraints and feasibility) is NOT resolved. I re-measured it; see CR1 below.
  - `runMutatedScript` (selftest :276-287) needs each find string exactly once in the entry. The find strings are at
    :563, 580, 597, 619, 865, 883, 980, 1005, 1033, 1059, 1078, 1095, 1113 and 1208.
  - The normalisation find string `const normalized = value.toLowerCase().replaceAll("_", "-");` is at guard line
    396, inside `isSyntheticSecretLiteral` (:393-398). It is NOT in `checkDeliverySecrets` (:584), which is where
    D2 places it.
  - `isSyntheticSecretLiteral` is called by `checkSecretLiterals` (:550, :562) and `checkDeliverySecrets` (:589,
    :602). Under D2's own rule (no new module value-imports the entry, no re-signature), both callers stay in the
    entry. `computeDriftErrors` (:857) calls `classifyTopLevelDirs` (which stays) and so must stay too.
  - Must-stay line ranges, measured with doc comments and the header excluded:

    | Lines    | Count | Code                                     |
    | -------- | ----- | ---------------------------------------- |
    | 205-242  | 38    | imports, roots, SURFACES                 |
    | 393-398  | 6     | `isSyntheticSecretLiteral`               |
    | 480-511  | 32    | `assertSurfacesValid`                    |
    | 541-570  | 30    | `checkSecretLiterals`                    |
    | 572-620  | 49    | `checkDeliverySecrets`                   |
    | 718-758  | 41    | `runChecksForSurface`                    |
    | 760-775  | 16    | `IGNORED_TOP_LEVEL`                      |
    | 807-847  | 41    | `classifyTopLevelDirs`                   |
    | 849-870  | 22    | `computeDriftErrors`                     |
    | 872-1024 | 153   | `main` plus the entry guard and backstop |

    The total is **428 lines before** the import block for the roughly 12 moved names (`KNOWN_CHECKS`, the three
    secret regexes, `SYNTHETIC_SECRET_MARKERS`, `collectFiles`, `readSurfaceFiles`, `findBannedImport`,
    `checkTextPatterns`, `checkFixtureFile`, `PARTIAL_COVERAGE`, `ACKNOWLEDGED_UNSCANNED`). Prettier wraps that
    import block onto about 15 lines. Even D2's own, shorter must-stay list (without `isSyntheticSecretLiteral`,
    `checkSecretLiterals` and `computeDriftErrors`) comes to about 370 lines plus imports. The planning estimate of
    "340-370" is wrong, and moving the header to the README does not bring the entry to 400 or fewer.
- D5(e) applied to the actual file shapes (see CR2):
  - 23 of the 36 specs have exactly one top-level `test.describe(` and no top-level `test(` (grep `^test\.describe(`
    / `^test(`). For example, `e2e/hel1794-viewer-read-only.spec.ts:342` wraps a size loop and two tests in one
    describe.
  - `scripts/check-no-credential-in-agent-surface.selftest.mjs` runs every case inside one top-level
    `try { ... } finally` (:372-1263).
  - `scripts/e2e-shard.selftest.mjs` and `e2e/support/userCleanup.selftest.mjs` are long runs of top-level
    `test(`/`record(` calls.
- `selfPath` (credential selftest :37) is used by the forced-skip cases at :1145 and :1171. D2 keeps it resolving to
  the selftest entry, which is correct.
- The credential guard counts files on disk, not tracked files (`collectFiles` uses `readdirSync`). This change dir
  is currently untracked (`git status`: `?? openspec/changes/split-scripts-e2e-files/`). See CR3.

### Verdict: REFUTE

Five of the seven round-1 requests are genuinely resolved. CR3 is not. The feasibility claim that replaced it rests
on misattributing the normalisation line, and my measurement shows that the credential-guard entry cannot reach 400
lines or fewer under the design's own rules. Round 1 asked for exactly this to be settled at planning, not by a
mid-execution "stop and report". The new declaration-level proof (D5(e)) also has a different problem: it compares
top-level statements, so it is red by construction for most specs and the main selftests. The executor would then
have to explain away an unlisted difference, which is the failure mode round-1 CR4 was meant to remove.

### Change Requests

1. **Redo the credential-guard feasibility check with the correct pins, and decide at planning (D2, task 2.1).**
   - Correct D2: the normalisation find string is in `isSyntheticSecretLiteral` (guard :393-398). That pins
     `isSyntheticSecretLiteral`, `checkSecretLiterals` and `checkDeliverySecrets` to the entry. `computeDriftErrors`
     is pinned too, because it calls `classifyTopLevelDirs`.
   - Replace the 340-370 estimate with the measured figure: at least 428 lines, plus about 15 lines of imports.
   - Then choose one resolution and record it before execution. Do not leave a contingent "executor stops":
     - (a) Raise it now as an orchestrator escalation to the driver. The options are: a named exemption for this one
       entry (listed in the PR next to the two JSON fixtures), or permission to treat `runMutatedScript` as a working
       reference and point the affected mutations at the module that holds the code, with each moved mutation proven
       still to kill its case.
     - (b) Enumerate specific additional comment-only moves that bring the measured entry to 400 or fewer, and add
       each one to D5(e)'s allowed-difference list.
   - Whichever is chosen, the README move also needs a fix. The in-code back-references "see the header comment
     above" (:763), "see header comment" (:219) and "see the header's ... note" (:721), and the header's own "below"
     and "bottom of this file" pointers, must be repointed or listed. Otherwise the code points at a comment that is
     no longer there.
2. **Redefine D5(e) so it can pass on a correct split and fail on an incorrect one (D5(e), C6).** A top-level
   statement multiset cannot be equal when one top-level `test.describe(...)` (23 specs) or one top-level
   `try { } finally` (credential selftest :372-1263) is divided across parts or modules. Required:
   - Flatten the comparison recursively through `test.describe` callbacks, `for` loops, `try` blocks and any case-group
     wrapper function. Key each leaf statement by its source-text scope chain (describe titles and loop headers).
   - Add the structural differences a correct split must introduce to the pre-declared allowed list:
     - a describe, loop or `try`/`finally` shell repeated once per part with the original header text;
     - a case group wrapped in an exported function that the entry calls in the original order (state whether the
       selftests use explicit calls or import-order evaluation, and keep the `try`/`finally` cleanup around every
       moved case);
     - an `import.meta.url`-relative path recomputed one directory deeper. The Gate-Chain checklist already expects
       this (for example `here` in `e2e-shard.selftest.mjs:32` and :209), but D5(e) does not allow it.
   - Show the redefined proof green on one single-describe spec split and on the credential selftest's `try` split,
     as well as red on the moved-helper mutation it already requires.
3. **Make the D6(a) credential-count arithmetic deterministic.** `collectFiles` counts files on disk. At base capture
   (task 1.4) the change dir's planning files and any evidence already written are untracked and still counted, so
   `git diff --name-status <base>...HEAD` does not equal the count delta. Prescribe one exact method. One option is to
   run the base and head guard captures from clean `git archive` trees of the base and HEAD commits in scratch, so
   that the delta is exactly the committed diff. Another is to record a `find`-based per-surface file count next to
   each capture and require the delta to match it.

### Non-blocking notes

- After Prettier, a `//`-comment header moved into markdown is not verbatim. Indented runs (`//   assistant-surface
  — ...`, numbered lists) may become code blocks or lists. Say how "verbatim" is checked, for example by comparing
  text with the `// ` prefix stripped.
- If option 1(a) is taken, the escalation belongs with the task 6.1 driver escalation, so the driver rules once.
- PR body: AC1 asks for the before and after line counts in the PR. Tasks write them to evidence; add a line saying
  the PR body carries the summary.
