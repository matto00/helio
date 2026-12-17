## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed commit: `cc2ac2155c48af9c20389897e3f5315011c8bdef`. Live review base: `a0e7e124df8e54560bcf19774605bf895de66bfa`.

The shipped behaviour is sound: I found nothing that breaks a page, leaks a token or makes the endpoint abusable. The verdict is REFUTE for two small items that must be fixed in this PR: a file-length breach and one false statement in the HEL-2167 guide. Neither changes the design.

### What I verified (with evidence)

**Acceptance criteria**

1. Global headers on `**`: `frontend/firebase.json` first block, token pages `no-referrer`. The production-build e2e compares served headers with the config on 12 paths. 11 of 11 `hel1859` tests pass in my run (backend keyless, lane DB).
2. Policy in Report-Only with `script-src 'self'` plus hashes. `check:hosting-headers` passes on a fresh build. Enforcement is HEL-2167 (owner ruling).
3. The CI check fails when a header disappears. I ran the real check on the real build with my own mutations: removing each of the six headers, the whole block, or each of the four token blocks is red; so are moving the global block last and weakening `/connect/**`. Removing the `/connect/**` block is green, correctly: the global block gives the same values. The check runs in the `frontend` job, which `ci-complete` needs.

**Pages and flows (Chromium, production build, real backend)**

- Referer with a secret in the query on the share page, `/auth/callback`, `/connectors/complete` and `/verify-email`: only the bare origin or a hashed asset URL is ever sent. The violation report and the completion POST carry no Referer.
- Framing `/home`, `/login`, `/connect/mcp`, `/privacy` and a share page: all refused.
- Clipboard write works, fullscreen stays enabled, and Chromium prints no Permissions-Policy warning.
- Font host never answering: `/`, `/login`, `/privacy` and `/terms` paint in 49 to 217 ms. With a normal answer the stylesheet ends at `media="all"`.
- The app has no iframe, popup, worker or EventSource use in `frontend/src`; `blob:` is only a download link.
- Service worker: the test passes, with token pages from the network and `/settings` from the worker.
- Firefox and WebKit are not installed here, so they are not covered.

**Report endpoint (real bound backend)**

- 16,000 nested arrays, 1,200 nested objects, a 200 KB body, control characters and a bad number: all `204` in under 7 ms. A stalled body: `204` after 5.0 s.
- Secrets in the body, URL query, Referer and cookie, the stalled request included: 0 occurrences in the backend log.
- A burst of 75 reports ended in one `csp_violation_budget_reached` line.
- Other methods and a trailing slash fall through to the normal `401`.

**Gates run by me:** 46 of 46 backend specs (CSP, log filter, per-address config and tree), 914 of 914 jest tests in the affected folders, lint, format check, typecheck, schema drift, hosting-headers with selftest, landing-build: all pass. I did not repeat the full backend and jest suites.

**HEL-2167 simulated.** I joined the policy into the enforcing header, removed Report-Only, dropped the `/connect/**` key, ran the e2e specs and the hosting and landing jest tests, then restored the file. Good news: with the policy really enforced, the whole signed-in walk, the public and token pages, the Google button, the worker test and report delivery pass. One e2e test fails, see change request 2.

### Verdict: REFUTE

### Change Requests

1. **`frontend/index.html` was over the limit and this PR grows it: 424 lines at the base, 431 now.** `CONTRIBUTING.md`, Follow-ups rule 1: "Markdown docs are not source files. A file already over the limit that the PR does not grow is the epic's. One the PR grows is split in the PR." The binding brief says the same. `evaluation-3.md` says no source file is over 400 lines, which misses this one. Any fix that leaves the file at 424 lines or fewer is enough. Suggested: the same 11-line font script is pasted into all four HTML files; keep it in one module and insert it at build and dev time with a small Vite `transformIndexHtml` step. The hash check already reads the built html. Keep the script text the same on all four pages (else a fifth hash is needed), rerun the check and the `hel1859` e2e specs.

2. **The HEL-2167 guide says an e2e test needs no change, but it does.** `docs/deployment.md`, "Enforcing later", item 4, and `design.md`, "What HEL-2167 must change to enforce", item 4, say the header-equality assertions in `e2e/hel1859-security-headers.spec.ts` "follow it unchanged". Following the guide's main path (Report-Only removed) gives:

   ```
   Error: /sw.js: firebase.json configures headers
   Expected: > 5
   Received:   5        e2e/hel1859-security-headers.spec.ts:56
   ```

   `/sw.js` has no Cache-Control block, so it has exactly six headers today and five after the move. Best fix: change `toBeGreaterThan(5)` so it holds in both modes (for example `toBeGreaterThanOrEqual(5)`), which makes the guide true as written. Otherwise name the test in both copies of the guide.

### Non-blocking notes

- The check reads the Report-Only policy's content on `/home` only: a later block with a loose Report-Only policy for one route type passes. An empty Permissions-Policy value also passes. Neither is an acceptance criterion; worth including in HEL-2167's item 4(a) to (c).
- Which value wins when two live Firebase blocks set one key is still unproven, as design D1 says. The page's own meta covers the gap and the post-deploy curl settles it.
- No gate defect: no conclusion here or in the evaluations rests on file times.
