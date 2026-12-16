## Evaluation Report — Cycle 3 (evaluation-3.md)

Reviewed commit: `3f3f8f726400bf3048a6ce468681fba213e80bae`. Live review base: `1d61c78152dfdd8768f56b3f262e2bcb30a70b08` (no `git fetch` was run by me).

The code, the limit, the merge and the tests are all good. The verdict is FAIL only because the enforcement guide for HEL-2167, which this cycle added to `docs/deployment.md` and `design.md`, gives wrong instructions in two places where following them does harm. The fix is text only.

### Phase 1: Spec Review — FAIL

The ticket's acceptance criteria and owner rulings are met, and task 4.4 is done as specified. Issues:

1. **The rollback step does not roll back installed users.** `design.md` item 8 says users on an installed worker get the rollback "after the next `app.html` change (item 5), so keep the `app.html` edit from item 5 in the rollback too". `docs/deployment.md` item 8 says "the rest after the `app.html` change in item 5". That change was already made in the enforcing release. Keeping it leaves the file identical, so its precache revision is identical (in the build, the `app.html` revision in `sw.js` is `4bd5c430c783daf072a52be61e46dae4`, exactly the file's md5), and the worker keeps replaying the enforced header. D5 of the same design says this correctly: a return to report-only also needs a content change. Someone rolling back a policy that blocks users would leave every installed user blocked. I established this from the build output and D5, not with a rollback run in a browser.
2. **Flipping `REPORT_ONLY` does not do what the guide says.** `docs/deployment.md` item 4 says that after the flip the check's "enforced-header assertions then expect the joined policy". In `scripts/check-hosting-headers.mjs` the flip only switches the assertion off. I ran a copy of the check with `REPORT_ONLY = false` against the real build:

   | `firebase.json` | Result |
   |---|---|
   | joined policy enforced, Report-Only kept | OK |
   | Content policy not enforced at all (file unchanged) | **OK** |
   | `Content-Security-Policy: script-src * 'unsafe-inline'`, no `frame-ancestors` in the global block | **OK** |
   | joined policy enforced, Report-Only removed (the guide's main path) | FAILED: Report-Only is missing |

   So the main path fails for a reason the guide does not mention, and the other path is green on a broken policy. `design.md` item 4 says the assertion "must then require" the joined policy, which is right, but it does not say that the content checks (hashes, `form-action`, fixed directives, origins) read only the Report-Only header and must be moved too. The docs copy is the one that stays after archiving.
3. **Smaller errors in the same text.**
   - `docs/deployment.md` item 4: the e2e header-equality assertions "follow the check's constants". They read `firebase.json` (`e2e/hel1859-security-headers.spec.ts`); `design.md` has it right.
   - Neither list names `frontend/src/landing/verifyEmailHeaders.test.ts`, which asserts the enforcing header is exactly `frame-ancestors 'none'` and reads the Report-Only header. It will fail in HEL-2167.
   - `docs/deployment.md` line 422 says "HEL-1837's per-address resolution". It is HEL-837.

The rest of the guide is correct against the real files: which key moves, the `/connect/**` override, the policy string and its four hashes, the worker caveat in item 5, `http:` images, `form-action`.

### Phase 2: Code Review — PASS

**Merge.** Six files were changed on both sides. No line added by either side is missing from the merge commit. `ApiRoutesTree.scala` has both HEL-837's `observe` and this ticket's route.

**The limit, on a real backend** (`RATE_LIMIT_TRUSTED_PROXY_HOPS=1`, forged left entries):

- 25 reports from one address: 20 x `204`, 5 x `429` with `Retry-After: 60`; exactly 20 violation lines. Another IPv4 and an IPv6 address still get `204`.
- Over the limit, a withheld 9 MB body, a 200 KB body and a wrong type all get `429` at once, with no log line.
- Changing the forged left entries does not reset the budget.
- Reports used up: the same address still gets all 50 sign-in attempts, plus the anonymous and Google start requests I sent. Sign-ins used up: all 20 reports still pass.
- 50 requests with a wrong method or path spend nothing. A garbage or private address is never limited and gets `204`.
- No address and no token from any of these requests is in the log. The only new line is `Address limit 'csp_report' refused its first request of a window`.
- There is no second address resolver.

**My own mutations** (each restored; 25 of 25 pass afterwards):

| Mutation | Failing tests |
|---|---|
| limit moved outside `post` | only "count nothing for a wrong method or a wrong path" |
| same budget key as anonymous | both separation tests, the wrong-path test, the config test |
| same budget key as Google start | only the config test (name is exact), not the tree spec |
| default 21 | the 21st-report test and both config tests |

**Topology monitor (D9).** I agree that it is harmless. `limited=` is only printed. The confirm, warn and error conditions read `requests`, `longer`, the chain lengths and the unusable flag, and reports never reach `observe`.

**`red-evidence-3.txt`.** Acceptable. It says openly that the console was not kept and that the lines come from the JUnit XML. Its four failures match what my mutations and the executor's M1 show.

**Gates run by me.**

- Full backend suite in 10 shards: 13,365 passed, 0 failed, 17 cancelled (nearly all marked as gated or report-only measurements). Every shard exited 0.
- lint, format:check, typecheck, frontend build: pass.
- hosting-headers, landing-build, schemas and scala-quality with their selftests; openspec, spec-structure, e2e-types, credential-leak, tokens, api-url-guard, precommit-ci-parity, ci-complete-needs, jest-shards, migration-versions and the other `check:*` gates this diff touches: pass.
- Frontend jest subset (hosting, landing, pwaConfig, auth, theme, the two token pages): 885 of 885. The full jest suites ran in the commit hook; I did not repeat them.
- No source file is over 400 lines (largest: `ApiRoutesTree.scala`, 396).

`CLAUDE.md`, the spec delta, `tasks.md`, `files-modified.md` and `privacy.html` match the behaviour.

### Phase 3: UI Review — PASS

- Production build, all `@prod-build` specs: 16 of 16 pass, including the signed-in walk with zero violations.
- `/login` and `/register`, light and dark: the Google logo and font load with zero violations.
- The new test can fail. `font-src` without `'self'`: both schemes fail, naming `google-sans-medium-ascii-*.woff2`. `img-src data:` only: both schemes fail, naming `google-g-light-*.png` and `google-g-dark-*.png`. `firebase.json` restored, 3 of 3 pass.
- This cycle changes no layout, so I did not repeat the breakpoint check.

### Overall: FAIL

### Change Requests

1. `openspec/changes/frontend-security-headers/design.md`, "What HEL-2167 must change to enforce", item 8, and `docs/deployment.md`, "Enforcing later", item 8: say that the rollback release needs a NEW change to the content of `app.html`, different from both the enforcing release and any version already shipped with the enforced header (or a precache revision that includes the headers). Without it, installed users keep the enforced policy. Remove "keep the `app.html` edit from item 5 in the rollback too", "the rest after the `app.html` change in item 5", and the claim that a one-line `firebase.json` change is enough.
2. Same two places, item 4: say that setting `REPORT_ONLY = false` alone only turns the enforced-header assertion off. HEL-2167 must (a) add an assertion that the enforcing header is the joined policy with `frame-ancestors 'none'` on every route type, (b) make the "Report-Only is missing" failure conditional, (c) read the policy for the directive, hash, origin and `form-action` checks from the enforcing header, (d) add selftest mutations for these.
3. Same item: the e2e header assertions follow `firebase.json`, not the check's constants; add `frontend/src/landing/verifyEmailHeaders.test.ts` and `frontend/src/hosting/hostingHeaders.test.ts` to the list of tests that change.
4. `docs/deployment.md:422`: `HEL-1837` becomes `HEL-837`.

### Critical Path

Change requests 1 and 2 are what block a pass. All four are edits to two Markdown files; no code, test or config needs to change, so the gates above stay valid for the code.

Recommendation for the human: allow one more, text-only round, and have only the changed text re-read. If the cycle limit is strict, merging the code is safe, because nothing in this change's runtime behaviour is affected, but the two wrong instructions must then be corrected before HEL-2167 starts.

### Non-blocking Suggestions

- MINOR: `CspReportIpLimitApiTreeSpec` does not cover the Google start budget, though the spec names it. Only the exact policy name in `IpRateLimitConfigSpec` catches a shared key.
- MINOR: `CspReportRoutes.scala`: the block inside `handleExceptions(quiet)` was not indented after the new wrapper.
- MINOR: in Report-Only mode the new Google button test's "loaded" assertions cannot fail because of the policy; only `expectNone` can. The comment above it suggests otherwise.
