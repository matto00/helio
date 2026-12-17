## Evaluation Report — Cycle 8 (evaluation-8.md)

Reviewed commit: `a808ced1f52a913824c9346f6748227e57958d80`, only what changed since `ce1682f1d`. Live review base: `0d0471b64ec8043b091af3e4c476ec68a198098c` (no `git fetch` was run by me).

The parser fixes everything `skeptic-final-3.md` listed, and nothing that ships has changed. The verdict is FAIL because I found more markup that Chromium runs and the check passes silently. No Helio page has any of it, so the risk is to a later edit, not to this release. One small rule closes most of it.

### Phase 1: Spec Review — PASS

Every change request of `skeptic-final-3.md` is met:

1. One module, `inspectHtml`, reads scripts, handlers, `javascript:` URLs and data blocks from a parse5 tree. No regex on HTML is left for these in the check, the jest test or the e2e spec. (One e2e line still finds an asset URL with a regex; that is not a script decision.)
2. Handlers and `javascript:` URLs come from the same parse.
3. The six forms are red cases, and `red-evidence-6.txt` shows them failing first against the old code. The clean cases pass.

`docs/deployment.md` points to the archived `design.md`, which exists.

### Phase 2: Code Review — FAIL

**Attack.** I added 99 forms, one at a time, to the built `terms.html`. I compared the real check with Chromium 140 under the real policy. The check was right or stricter on 86. These 13 ran and passed:

| Family | Forms that ran with the check green | Why |
|---|---|---|
| A. content of a `<select>` | `<img onerror>` directly, in a `<button>` or in an `<option>`; `<svg onload>`; `<iframe srcdoc>` | parse5 7.3.0 drops these tags inside `<select>`, as the older HTML rules say. Chromium keeps them. |
| B. `srcdoc` nested 5 or 6 deep | script in the innermost page | `depth < 4` in `scripts/lib/hosting-headers.cjs` stops looking and reports nothing |
| C. SVG animation | `<set attributeName="href" to="javascript:...">`, `<animate ... values="javascript:...">`, after a click | `to` and `values` are not in `URL_ATTRIBUTES` |
| D. not inline, but breaks the policy | `<iframe>`, `<object>`, `<embed>` with a `data:` page; `<script src="data:...">` | the check does not look at where external content comes from |

A, B and C raise `script-src` inline violations, which is exactly what the check says it catches. B is the plainest: a silent limit in code that says "Fail-safe by construction". D raises `frame-src`, `object-src` or `script-src data` violations. The check never claimed to cover those.

The check was right on foreign content, CDATA, declarative shadow DOM, `base` and `target`, entities, duplicate attributes, null and control characters, type and language variants, odd comments, and `<noscript>`.

**Nothing that ships changed.** `firebase.json`, the source HTML, `frontend/src`, the backend and e2e have no diff. The check passes on the real build with no false alarm.

**parse5.**

- It is an exact dev dependency (7.3.0) of `frontend`. The lockfile gains one line; the package entry was already there at that version.
- In a fresh worktree I ran only `npm --prefix frontend ci`, as `cd-frontend.yml` does, with no root `node_modules`. The build and the check pass, and the four pages are identical to mine.
- In `ci.yml`, the `frontend` and `frontend-jest` jobs install `frontend` before they need it. The e2e setup action caches `node_modules` by exact lockfile, so the new lockfile forces a fresh install.

**My mutations, each restored:** matching `src` by suffix, not looking into `srcdoc`, not walking `<template>`, and a prefix match for `connect-src` each fail the selftest on the matching case only. The lookalike origin is now pinned.

**File lengths.** No source file is over 400 lines (largest: `ApiRoutesTree.scala` 396, the selftest 342). `ci.yml` is as in evaluation 5.

**Gates run by me:** frontend build, hosting-headers and landing-build with selftests, lint, format:check, typecheck, e2e types, openspec, spec-structure, precommit-ci-parity, node-root-encoding, repo-integrity, dependabot, ci-complete-needs, e2e-prod-build-projects: pass. Jest `hosting` and `landing`: 132 of 132.

### Phase 3: UI Review — PASS

`e2e/hel1859` on the production build: 15 of 15 pass.

### Overall: FAIL

### Change Requests

1. `scripts/lib/hosting-headers.cjs`, `walk`: report as `ambiguous` (so the check fails) any element the parse cannot vouch for: `<select>`, and any `srcdoc` past the depth limit. The simplest form is to reject `<iframe>`, `<frame>`, `<object>`, `<embed>` and `<select>` outright. The policy already has `frame-src 'none'` and `object-src 'none'`, and the four built pages contain no `<select>` and no `<iframe>`. That closes A and B, and the three frame forms of D.
2. Same function: on SVG `animate` and `set`, fail when `to`, `from`, `by` or `values` contains `javascript:` after the same normalising, or when `attributeName` is `href` or `xlink:href` at all. That closes C.
3. `scripts/check-hosting-headers.selftest.html-cases.mjs`: add one red case per family, shown red first: a handler inside a `<select>`, a script five `srcdoc` levels deep, and a `<set>` to a `javascript:` URL. If request 1 rejects frames outright, the existing `srcdoc` cases will need a new expected message.

### Critical Path

Requests 1 and 2 are a few lines. They should end this series: rejecting what the parse cannot judge is safer than modelling one more browser rule at a time.

Recommendation for the human: this gap is in a guard, not in the product. If no further round is wanted, merging is safe for users today, provided the gap is recorded for HEL-2167, where a miss would mean a script the browser blocks.

### Non-blocking Suggestions

- MINOR: `<script src>` to another origin, or a `data:` URL, passes the check although `script-src 'self'` does not allow it. This is the likeliest real mistake (a pasted analytics tag). Failing on any `src` that is not a path on Helio's own origin would cover it. The browser walk in CI catches it today; the deploy check does not.

### Evidence

- Attack script: `/home/matt/Development/helio/.concertino/runs/HEL-1859/evidence/.concertino/scratch/HEL-1859/eval/eval8-attack.mjs`
- Its output: `/home/matt/Development/helio/.concertino/runs/HEL-1859/evidence/.concertino/scratch/HEL-1859/eval/eval8-attack-output.txt`
