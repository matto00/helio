## Evaluation Report — Cycle 5 (evaluation-5.md)

Reviewed commit: `e5d8cc84bdb77e373c7d5c93815a6ac6a478b229`, everything since `cc2ac2155`. Live review base: `a0e7e124df8e54560bcf19774605bf895de66bfa` (no `git fetch` was run by me).

The shared font script is right, and both skeptic items are fixed. The verdict is FAIL because the new jest test for that script creates the same kind of gap the skeptic reported: it breaks on the HEL-2167 guide's main path, and the guide does not name it. The fix is a few lines in one test, or one clause in both copies of the guide.

### Phase 1: Spec Review — FAIL

**HEL-2167 simulated.** I joined the policy into the enforcing header on both blocks, removed Report-Only and set `REPORT_ONLY = false`. Then I ran the full frontend jest suite, all `@prod-build` specs, and the hosting-headers and landing-build checks with their selftests. Everything is restored.

| What fails | Named in the guide |
|---|---|
| `check:hosting-headers` ("Report-Only is missing") and its selftest | yes |
| `hostingHeaders.test.ts` | yes |
| `verifyEmailHeaders.test.ts` | yes |
| `frontend/src/landing/fontPromotePlugin.test.ts`, "every page gets the byte-identical script, whose hash is in the Report-Only policy" | **no** |

- The e2e specs all pass on that path (20 of 20), so `hel1859-security-headers.spec.ts:56` now holds in both modes.
- The guide also allows keeping Report-Only beside the enforced policy. On that path one e2e test fails, and the guide says nothing about it: "a report reaches the API origin from a normal page and from a no-referrer page" expects 1 report and gets 2, because each header sends its own. The font test passes on that path.
- Item 4 says the same in both copies; only a few words differ. The two check gaps added from the skeptic's notes are correct by reading the script.

**`docs/deployment.md:16`** now points to the `COOKIE_SECURE` entry in the env vars skill, where it is.

**File lengths, all non-Markdown files against origin/main.** You are right that evaluation 3 missed `index.html`: I only listed script and Scala files. It is now 421 lines, against 424 on main, so this PR no longer grows it. The largest other files are `ApiRoutesTree.scala` (396) and `privacy.html` (373). One file over 400 still grows: `.github/workflows/ci.yml`, 1,049 to 1,053, by two check steps and their comment. I do not count it as a breach: it is workflow configuration, and recent merged PRs (for example HEL-2130 and HEL-2138) added steps to it the same way. CONTRIBUTING does not settle this in words.

### Phase 2: Code Review — PASS

**The refactor changes nothing that ships.** I built the old pasted version and the new one. All four built HTML files are byte-identical, and so are their precache revisions. So placement, request count, first paint, the service worker and the landing check cannot have changed in production. All four pages carry one script with hash `sha256-JIcrKd+1...`, which is in the policy.

**Plugin mutations.** A missing placeholder (`index.html`), a misspelt one (`privacy.html`) and a repeated one (`app.html`) each stop the build with exit 1 and name the page.

**Per-page rule mutations, on a copy of the build:**

| Mutation | Result |
|---|---|
| script removed from one page | fails, names the page, found 0 |
| script twice on one page | fails, names the page, found 2 |
| one extra space on one page | fails: no hash, and "differs between the built pages" |
| script moved to an external file | fails, names the page, found 0 |
| unchanged | OK |

**Other readers of the HTML.** Jest tests that read the source, `check-landing-build`, `shellRoutingPlugin`, the precache and the two web-font e2e specs all pass.

**Gates run by me:** frontend build, lint, format:check, typecheck, e2e types, openspec, tokens, precommit-ci-parity, landing-build and hosting-headers with selftests, node-root-encoding, eslint-ts-rules, jest-shards: pass. The full frontend jest run was under the simulated config: 12,849 passed and 21 failed, all in the three files above. Production Scala code has not changed since `3f3f8f726` except indentation, so I did not repeat the backend suite.

### Phase 3: UI Review — PASS

- Production build: all 20 `@prod-build` specs pass.
- Dev server: 39 specs pass, including the four font promotion cases, the web-font specs and the landing specs. The stylesheet reaches `media="all"` on all four pages in both modes.

### Overall: FAIL

### Change Requests

1. `frontend/src/landing/fontPromotePlugin.test.ts`, "every page gets the byte-identical script...": find the policy in whichever header holds `script-src` (for example, the first value containing `script-src`), not only in `Content-Security-Policy-Report-Only`, and adjust the test name. The guide is then complete for the main path as written. Otherwise, name this test in item 4 of both copies.
2. Item 4 of both copies: add that if Report-Only is kept beside the enforced policy, each violation is reported twice (and spends two of the 20 reports per address), and the report-delivery test in `e2e/hel1859-security-headers.spec.ts` then fails, because it expects exactly one report.

### Critical Path

Change request 1 is what blocks; request 2 is one sentence in the same paragraph. Neither touches shipped code, so every result above stays valid. After the fix, only this needs rerunning: the jest `hosting|landing` folders, with the real config and with the simulated one.

Recommendation for the human: allow this small correction. The shipped behaviour is sound.

### Non-blocking Suggestions

- MINOR: `e2e/support/webFonts.ts` line 4 still says the stylesheet is "flipped to `all` in `onload`". The inline script does that now.
