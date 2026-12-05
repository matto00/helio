## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD af2a9bbeaa4202f63c9ce7df8748910acccf4d63 (base; change dir untracked).

### What I verified (with evidence)

- **Advisory** (`gh api /advisories/GHSA-c6wh-w8c3-cv3g`): medium, glob `<= 14.0.5`, patched 14.0.6, published
  2026-12-04T21:47Z. Matches the design.
- **Lockfiles at base** (jq over `packages`): both hold `node_modules/test-exclude` 6.0.0 with nested glob 7.2.3;
  hoisted glob 14.0.6. Root hoisted minimatch is **3.1.5** and brace-expansion **2.1.8**; frontend hoisted
  minimatch is **11.0.8** and brace-expansion **5.0.13**. Matches the premise check.
- **test-exclude 7.0.2 vs glob 14 / minimatch** (packed tarballs in
  `.concertino/scratch/HEL-1986/skeptic-pack/`, not run): 7.0.2 does `const { glob } = require('glob')` and
  `const { minimatch } = require('minimatch')`, and calls `glob.sync(...)` and `await glob(...)`. glob 14.0.6's
  CommonJS dist exports `glob = Object.assign(glob_, { ..., sync })`, so both calls exist. minimatch 11.0.8 exports
  a named `minimatch`. The only call babel-plugin-istanbul makes is `exclude.shouldInstrument(file)` (lib/index.js:83),
  which uses minimatch only. Compatible. test-exclude 6.0.0 does `promisify(require('glob'))` and
  `require('minimatch')` as a default export, so the design's rejection of option 2 is correct.
- **"." override form**: applied `"test-exclude": {".": "^7.0.2", "glob": "^14.0.6"}` to scratch copies of both
  `package.json`/lockfile pairs and ran `npm install --package-lock-only --ignore-scripts`. npm accepted it, resolved
  test-exclude 7.0.2 under babel-plugin-istanbul's `^6.0.0` request, and deduped test-exclude's glob to the hoisted
  14.0.6 (no nested glob left). The glob advisory is gone.
- **Coverage path**: neither `jest.config.cjs` nor `frontend/jest.config.cjs` sets `coverageProvider`, so jest
  uses the babel provider and `@jest/transform` instruments through babel-plugin-istanbul, which requires
  test-exclude. Loading test-exclude in a `--coverage` run is real.
- **The plan does not turn the audits green (reproduced).** On the simulated lockfiles from the planned override,
  `npx audit-ci --config .audit-ci.jsonc` exits **1** in both root and frontend:
  `GHSA-c859-jr93-m5j4|...test-exclude>minimatch` and `GHSA-g3hv-75wg-m249|...test-exclude>minimatch`, "Failed
  security audit due to moderate vulnerabilities". Cause: test-exclude 7.0.2 depends on `minimatch ^10.2.2`. The
  root and frontend hoisted copies (3.1.5 and 11.0.8) do not satisfy that range, so npm adds a nested minimatch
  **10.2.6**. That version is inside GHSA-c859-jr93-m5j4 (medium, `>= 7.4.0, <= 11.0.7`, patched 11.0.8, published
  2026-12-01) and GHSA-g3hv-75wg-m249 (medium, `>= 7.0.0, < 11.0.1`). No 10.x release is patched; 10.2.6 is the
  newest 10.x. Transcript: `.concertino/scratch/HEL-1986/skeptic-sim/audit-sim.txt`.
- **A corrected variant passes (scratch only, for the planner's reference).** Adding `"minimatch": "11.0.8"` to the
  same override (`{".": "^7.0.2", "glob": "^14.0.6", "minimatch": "11.0.8"}`) makes audit-ci print "Passed npm
  security audit" for both root and frontend. minimatch 11.0.8 is the version already in both lockfiles, and only the
  low-severity GHSA-3924 applies to it, which is below the moderate threshold. In the root lockfile, though, npm also
  adds `node_modules/test-exclude/node_modules/brace-expansion` **5.1.2**, published 2026-11-30, which is younger than
  HEL-1910's two-week release-age rule. In the frontend lockfile the hoisted 5.0.13 is reused. Scratch:
  `.concertino/scratch/HEL-1986/skeptic-sim2/`.
- **babel-plugin-istanbul "latest" claim is false.** `npm view babel-plugin-istanbul version` gives **8.0.0**
  (2026-04-09; also 8.0.1 and 8.0.2 on the same day), which depends on `test-exclude ^7.0.1`. Its `lib/index.js` is
  byte-identical to 7.0.1's (an empty `diff`). `@jest/transform` 30.5.2 depends on `babel-plugin-istanbul ^8.0.0`.

### Verdict: REFUTE

### Change Requests

1. **Fix the minimatch advisories the plan introduces** (design.md Decision 1, proposal.md "What Changes", tasks
   1.3/1.4). Pairing test-exclude 7.x with minimatch 10.x adds GHSA-c859-jr93-m5j4 and GHSA-g3hv-75wg-m249
   (both moderate) to both lockfiles, so AC 1 cannot be met; I reproduced this as above. Revise the override to also
   resolve test-exclude's minimatch to a version outside both ranges (>= 11.0.8). Then decide, and write down, how
   that squares with HEL-1910's minimatch item. HEL-1910 bars a bump *before 2026-12-14*. Reusing the 11.0.8 already
   in the tree (an exact pin, not a caret, so npm cannot select 11.0.9 or 11.0.10) arguably adds no new minimatch
   version, but the plan must say so explicitly. If the planner judges that this touches HEL-1910's scope, it is an
   escalation, not something to assume.
2. **Correct the false claim in proposal.md** ("a minimatch 10.x copy ... outside GHSA-3924's range") **and the
   design's premise list.** It checked only GHSA-3924. Re-derive the expected lockfile movement against every
   current minimatch and brace-expansion advisory (`gh api '/advisories?ecosystem=npm&affects=minimatch'` and the
   same for brace-expansion).
3. **Make the stop rule consistent with the expected change** (Decision 2). It lists "minimatch 11.x" and
   "brace-expansion 5.x" as stops, yet any working fix needs a minimatch 10 or 11 for test-exclude. In the root
   lockfile that minimatch needs a nested brace-expansion 5.x, because the hoisted copy is 2.1.8. State exactly which
   new entries are expected per lockfile (root: test-exclude 7.0.2, a nested minimatch, a nested brace-expansion 5.x;
   frontend: test-exclude 7.0.2, plus a nested minimatch only if the hoisted 11.0.8 is not reused), so an executor
   cannot read the rule two ways.
4. **Handle release age for brace-expansion in the root lockfile.** npm picks brace-expansion 5.1.2 (2026-11-30),
   which breaks the two-week rule. Specify `--before=<date>` (or an explicit override) so that it resolves to a
   version at least two weeks old and still patched: >= 5.0.12, which clears the brace-expansion advisories, so
   5.0.13 (2026-11-11). Do not leave this to "add `--before` only if needed ... report if so".
5. **Correct the babel-plugin-istanbul premise** (design.md Context bullet 3, and the "latest release" claim in the
   premise check). 8.0.0 exists, accepts test-exclude ^7.0.1 and ships the same `lib/index.js` as 7.0.1. Cite this as
   upstream evidence that 7.0.1's code works with test-exclude 7, which makes the override match what upstream
   ships. Also state why the plan does not override babel-plugin-istanbul to ^8.0.0 instead. Either choice is fine;
   record the reason.
6. **Minor accuracy fix** (Decision 1): test-exclude 7 calls `glob.sync` on the named `glob` export, not a named
   `globSync`. glob 14.0.6 still attaches `.sync`, so it works. Fix the wording so the executor's "report the exact
   glob import" check compares against the right expectation.

### Non-blocking notes

- The coverage file-set equality check (Decision 4) mostly proves that test-exclude loads and `shouldInstrument`
  does not throw. Jest passes `exclude: []` and does its own `collectCoverageFrom` filtering, so a behavior change
  in test-exclude would rarely change the set. That is acceptable for a "coverage still works" AC. The `node -e`
  resolution check (7.0.2 from babel-plugin-istanbul's directory, glob 14.0.6 and minimatch 11.0.8 from
  test-exclude's directory) is the more useful proof; extend it to minimatch.
- The root and frontend lockfiles carry different `@jest/transform`/`ts-jest` versions (30.2.0/29.4.6 vs
  30.3.0/29.4.9). This is irrelevant here, but the npm `audit fix` suggestion differs per lockfile for that reason.
- helio-mcp is unaffected (no glob in its lockfile), as claimed.
