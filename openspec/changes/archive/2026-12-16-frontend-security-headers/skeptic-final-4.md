## Skeptic Report — final gate (round 4, skeptic-final-4.md)

Head reviewed: `aaedda7b866301b226f7e3daede63fc5de704c53`. Live base: `0d0471b64ec8043b091af3e4c476ec68a198098c` (no `git fetch` was run).
Scope: everything since `f24d57fe8`, without the Vite 8.1.7 bump from main.

### What I verified (with evidence)

1. **Nothing that ships changed.** `git diff ce1682f1d..HEAD` over `frontend/firebase.json`, `frontend/src`, the four source pages, `frontend/vite.config.ts`, `backend`, `e2e`, `schemas` and `.github` is empty. In `frontend/`, only `package.json` and the lockfile changed, one line each (`parse5` 7.3.0, dev). After `1d620c06c` there are only files under `openspec/`.
2. **Fresh install and build.** `npm ci` in `frontend/`, then the build: Vite 8.1.7, parse5 7.3.0. `check:hosting-headers`, `check:landing-build` and both selftests pass. The four printed hashes are the four in `firebase.json`.
3. **My own attack on the built pages.** 51 forms in six places (start and end of head, inside `<noscript>`, before the doctype, start of body, after `</html>`) of `app.html` and `privacy.html`, against Chromium 140 under the real policy. 612 cases: the unhashed code ran in 342, a foreign script was fetched in 134, and the check was green in none of those.
   My first `<noscript>` placement in `app.html` landed in a comment, so I reran that place correctly: 102 cases, 0 misses.
   The forms that stayed green are harmless: JSON blocks, a `src` script with a body, valid lists, and paths that resolve to our own host.
4. **My mutations of the check, 14, each restored.** Eleven make the selftest fail. Taking `img` off the list makes the real check fail, naming `index.html`, `<img>` and the file to edit. Two survive and are harmless, see note 1.
5. **The approved round.** The list is a fixed constant of 28 HTML and 3 SVG names. The refusal names the page, the element and where to add it. `docs/deployment.md` has the line. `<base>` is stated in the code, in `design.md` D6a and in the message. Groups A to D each have a selftest case, and `red-evidence-7.txt` shows them failing first.
6. **The "Enforcing later (HEL-2167)" guide is correct.** I ran its claims. With `REPORT_ONLY = false` alone, a config with nothing enforced passes, a loose enforced `script-src` passes, and removing the Report-Only header fails. Today a loose policy on `/login` only passes, an empty `Permissions-Policy` passes, and an added `form-action` fails. The named tests assert what the guide says they do. It agrees with `design.md` on all eight items, and its path to `design.md` exists.
7. **CI installs parse5 where it is needed.** The `frontend` job, the `frontend-jest` job, the e2e setup action (its cache key includes the frontend lockfile) and `cd-frontend.yml` all run `npm --prefix frontend ci` first.
8. **File lengths.** No file this PR created or grew is past 400 lines, apart from two non-source files: `docs/deployment.md` (510) and `ci.yml` (1053, +4). `index.html` is 421, down from 424. The largest source file is `ApiRoutesTree.scala` at 396.
9. **Other gates I ran.** Jest `src/hosting`, `src/landing` and `pwaConfig`: 12 suites, 158 tests pass. Lint, format:check, typecheck, e2e types, openspec, spec-structure and precommit-ci-parity pass. `e2e/hel1859` on the production build (2 workers, lane database, no model key): 15 of 15 pass.

**Not run:** sbt and the full jest and e2e suites (no backend or app source changed since they were last confirmed), and live Firebase hosting.

### Acceptance criteria

- Global block with `frame-ancestors 'none'`, `nosniff`, `Referrer-Policy` (`no-referrer` on token pages) and `Permissions-Policy`: met in config and in served responses (e2e test "every route type").
- `script-src 'self'` plus hashes in Report-Only, not enforced: met.
- CI fails if the block, or any one required header, is removed: met (selftest).

### Verdict: CONFIRM

### Non-blocking notes

1. MINOR: two branches of the check have no selftest case: the `javascript:` test on `<meta content>`, and the `href` of an SVG script. Neither can hide a miss: Chromium did not run a `javascript:` refresh, and an SVG `<script>` is refused as unlisted anyway.
2. MINOR: I agree with evaluation 9 that `inspect` should throw when it recorded no start tag. If parse5 renamed `onStartTag`, the check alone would stay green; the selftest in CI fails.
3. MINOR: the summary at the top of `scripts/check-hosting-headers.mjs` does not mention the element list or the script origins.
4. Firebase's last-wins rule is still unproven on live hosting. The post-deploy curl covers it.

### Evidence and state

Scripts and raw output are in `/home/matt/Development/helio/.concertino/scratch/HEL-1859/skeptic4/` (`attack.mjs`, `attack.txt`, `attack2.txt`, `mutate.mjs`, `mutate.txt`, `enforce.mjs`, `e2e.txt`). Servers stopped, ports 7291 and 10198 free. The only change in the tree is this report.
