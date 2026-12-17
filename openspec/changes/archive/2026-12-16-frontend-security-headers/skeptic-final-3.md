## Skeptic Report — final gate (round 3, skeptic-final-3.md)

Head reviewed: `ce1682f1da9dbd2f5a044c7290b3f0910e546380`. Live base: `0d0471b64ec8043b091af3e4c476ec68a198098c`.

### What I verified (with evidence)

- **Delta since f24d57fe8.** From main: the vite 8.1.6 to 8.1.7 bump (`frontend/package.json`, lockfile) and its archived change. From this PR: the archive move, three synced specs, and the CodeQL fix 31e31b360 (extractor moved to `scripts/lib/hosting-headers.cjs`, three selftest cases, two tests reusing it). No backend source changed, so sbt was not rerun.
- **Vite 8.1.7.** Installed version is 8.1.7. After a fresh build, `check:hosting-headers`, its selftest, `check:landing-build` and its selftest all pass. The four printed hashes are the four in `firebase.json`. Each page has exactly two inline scripts, hashed. The built `sw.js` denylist holds all four token pages.
- **Production-build e2e** (`e2e/hel1859`, 2 workers, lane DB, no model key): 15 passed in 28.7 s, including the violation walks, report delivery, the service-worker test and the font script on all four pages.
- **Jest** (hosting, landing, pwaConfig, appearancePrefs and the token pages): 19 suites, 208 tests passed. Root typecheck and e2e types: no errors.
- **Archived specs.** The three delta specs are carried into `openspec/specs/` with nothing lost, and all three validate. They match the shipped behaviour except "Header drift fails CI", see below.
- **Acceptance criteria.** Global block with frame-ancestors, nosniff, Referrer-Policy (`no-referrer` on token pages) and Permissions-Policy: met, in config and in served responses. `script-src 'self'` plus hashes in Report-Only, not enforced: met. CI fails if the block or any one header is removed: met (selftest). Endpoint, privacy text and docs are unchanged since the last gate; I read them and found no contradiction with the rulings.
- **PR #1513 checks** at about 14:54 PST: CodeQL, frontend, jest, backend and e2e-prod-build pass; 13 e2e legs were still pending.

### The defect: the check misses inline scripts that run

I added one tag to the built `terms.html` and ran the real `checkHostingHeaders` with the real `firebase.json`. I then loaded the same page in Chromium under the real policy. Run twice, same result.

| Added markup | Check | Chromium |
|---|---|---|
| `<script>`, `<SCRIPT>..</SCRIPT >`, end tag with newline, attribute or slash, `type="module"`, `<script/async>`, inside `<svg>`, `title="a>b"` | red | ran, violation |
| `<script data-src="/x.js">evil</script>` | **green** | **ran, `script-src-elem inline`** |
| `<script data-type="json">evil</script>` | **green** | **ran, `script-src-elem inline`** |
| `<script title="a src=b">evil</script>` | **green** | **ran, `script-src-elem inline`** |
| `<!-- replaces the old <script src="/x.js"> tag --><script>evil</script>` | **green** | **ran, `script-src-elem inline`** |
| `<img/onerror="evil" src="data:,x">` | **green** | **ran, `script-src-attr inline`** |
| `<img title="a>b" onerror="evil" src="data:,x">` | **green** | **ran, `script-src-attr inline`** |

Cause, `scripts/lib/hosting-headers.cjs:34-43`: `\bsrc\s*=` also matches after the hyphen in `data-src` and inside another attribute's value. The JSON test has the same fault. The regex does not know comments, so a commented `<script src=...>` swallows the next real script. The handler regex in `scripts/check-hosting-headers.mjs` needs whitespace before `on...` and stops at a quoted `>`.

Why it blocks: 31e31b360 claims this exact property ("The text of every inline script that runs", "Match every script end tag"), the synced spec requires it, and the result is a silent pass. The comment case is plausible here, because these HTML files carry long comments about their own tags. The browser walk in CI is a second net, but the deploy check in `cd-frontend.yml` has none. Today a miss costs a wrong report. After HEL-2167 it ships a script the browser blocks.

### Verdict: REFUTE

### Change Requests

1. `scripts/lib/hosting-headers.cjs` `inlineScriptTexts`: decide on real attributes and ignore comments. Use an HTML parser, not a wider regex. A `parse5` version was tried in scratch: 0 unhashed scripts on the four built pages, and it finds the script in all four missed forms. `parse5` is only a transitive dependency of `frontend` today, so declare it where the check, the root e2e run and `cd-frontend.yml` (which runs only `npm --prefix frontend ci`) can all load it. Skip a script only if it has an attribute named exactly `src`, or an attribute named exactly `type` with a JSON data type.
2. `scripts/check-hosting-headers.mjs`, inline handler test: find `on*` attributes from the same parse, so both `img` rows fail. Use it for the `javascript:` URL test as well.
3. `scripts/check-hosting-headers.selftest.mjs`: add the six green rows above as red cases, shown red first, plus one clean case (a JSON data block and an external script still pass).

### Non-blocking notes

- `docs/deployment.md` ("Enforcing later") points to `openspec/changes/frontend-security-headers/design.md` "until that change is archived". It is archived now; the path is `openspec/changes/archive/2026-12-16-frontend-security-headers/design.md`. Worth fixing in the same commit.
- Firebase's last-wins rule for one key in two blocks is still unproven on live hosting. The post-deploy curl covers it, and the page's own meta protects token pages either way.

### Evidence and state

Probe, its output and the parser trial: `/home/matt/Development/helio/.concertino/scratch/HEL-1859/skeptic3/` (`probe.mjs`, `probe-output.txt`, `parser-feasibility.mjs`). No tracked file was changed. Servers stopped, ports 7291 and 10198 free. An sbt JVM started at 14:07 (PID 387101) predates this review, is not mine and was left alone.
