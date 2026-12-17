## Evaluation Report — Cycle 9 (evaluation-9.md)

Reviewed commit: `1d620c06c7d6dd44fbaf0776c200bb5a127d901f`, only what changed since `a808ced1f`. Live review base: `0d0471b64ec8043b091af3e4c476ec68a198098c` (no `git fetch` was run by me).

I judged by the agreed boundary: the check guards four static pages against mistakes, and is not a sanitizer for hostile HTML.

### Phase 1: Spec Review — PASS

| Approved scope | Found |
|---|---|
| Only today's elements, fixed and committed | `ALLOWED_ELEMENTS`: 28 HTML and 3 SVG names. On my fresh build the pages use exactly these 31, none missing and none spare. Nothing computes the list at check time. |
| Scripts from Helio's own site only | `data:`, `blob:`, protocol-relative, every other absolute URL and relative paths are refused. `<base>` is not listed, with the reason in a comment, in `design.md` and in the message. |
| A useful refusal | It names the page, the element and the file to edit. `docs/deployment.md` says the same. |
| A red case per group A to D | Present, and `red-evidence-7.txt` shows them failing first against the old code. |
| Boundary in `design.md` | Section D6a. |

The spec requirement and its two new scenarios match the behaviour, and both copies agree.

### Phase 2: Code Review — PASS

**Attacks, against Chromium 140 under the real policy:**

- My 99 forms from evaluation 8: 0 misses (13 before).
- 126 new forms, nearly all from listed elements only: 0 misses. 69 of them really ran. They cover `javascript:` spellings, handlers on HTML and SVG elements, title, comment, CDATA and `<noscript>` breakouts, JSON and type variants, import maps, 20 or so ways to write a foreign `src`, preload links, misnesting and duplicate attributes.
- I counted a miss if unhashed code ran, a script was fetched from another host, or a script violation was raised, while the check was green.

**The dropped-tag comparison is sound for valid pages.** It raised no alarm on the real pages, omitted `<html>`, `<head>`, `<body>`, `<p>` and `<li>` tags, misnested links, self-closed SVG, CRLF files or emoji. It did refuse a `<p>` inside a head `<noscript>`, which is invalid HTML. It also refuses a file that starts with a byte order mark; none does.

**If parse5 changes its internals:**

| Simulated change | Check on the real build | Selftest |
|---|---|---|
| `Parser` no longer exported | throws | throws |
| no source locations | fails | fails |
| `onStartTag` renamed | **passes; the comparison is silently off** | fails on 5 cases |

That is acceptable. parse5 is pinned exactly, an update is a pull request, and CI runs the selftest there. The allow-list still refuses `<select>` in that case.

**My mutations, each restored.** Eight make the selftest fail on the matching cases: `<base>` listed, allow-list off, namespace ignored, modulepreload not seen, second parse dropped, tabs not stripped, foreign sources not reported, `srcdoc` not refused. Taking `article` off the list makes the real check fail, naming `privacy.html` and `terms.html`.

**Nothing that ships changed.** There is no diff in `frontend`, `backend`, `e2e`, the package files or the workflows, and the four built pages are identical to the previous build. I therefore did not rerun the production e2e. parse5 loading is unchanged too, so I did not repeat the clean install.

**Gates run by me:** frontend build, hosting-headers and landing-build with selftests, lint, format:check, typecheck, e2e types, openspec hygiene, spec-structure, precommit-ci-parity: pass. `openspec validate --specs`: 610 passed. Jest `src/hosting` and `src/landing`: 132 of 132. No file here is over 400 lines.

### Phase 3: UI Review — N/A

No frontend file changed.

### Overall: PASS

### Non-blocking Suggestions

- MINOR: in `inspect`, throw if no start tag was recorded. That makes a renamed `onStartTag` fail in the check itself, which is all the deploy job runs.
- MINOR: the list of what is asserted at the top of `scripts/check-hosting-headers.mjs` does not mention the allow-list or the script sources.
- MINOR: D6a lists "frames" as not covered by design, but frame elements are refused as unlisted.

### Evidence

- Attack script: `/home/matt/Development/helio/.concertino/runs/HEL-1859/evidence/.concertino/scratch/HEL-1859/eval/eval9-attack.mjs`
- Its output: `/home/matt/Development/helio/.concertino/runs/HEL-1859/evidence/.concertino/scratch/HEL-1859/eval/eval9-attack.txt`
