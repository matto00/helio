# HEL-2132: Close three gaps in the root-relative /api URL guard

## Description

HEL-2117 added a lint guard. It fails when browser code in `frontend/src` builds a root-relative `/api` URL instead of going through `apiUrl()` or `httpClient`. Three gaps were found and left open. None of them is a live bug today. Each one lets a future change slip past the guard.

## Gaps

1. **A direct read of `import.meta.env.VITE_API_BASE_URL`.** `config/apiOrigin.ts` is meant to be the only place that reads the API base, and it strips a trailing slash. The guard blocks importing `API_BASE_URL` from `config/env`. It does not block reading `import.meta.env.VITE_API_BASE_URL` directly, and such a read would skip the strip. Add a rule that allows that read only in `config/env.ts`.
2. **The `httpClient` exemption is too wide.** Today a `/api` string is allowed anywhere among the arguments of any call on `httpClient`. Narrow the exemption to the URL argument of the request methods (`get`, `post`, `put`, `patch`, `delete`, `request`).
3. **A template that starts with an interpolation.** A template like `` `${x}/api/...` `` is not seen, because the guard only checks a template's first literal part. No such site exists today.

## Acceptance criteria

- Each of the three gaps is closed in `eslint.config.cjs` (or a small local rule if a selector cannot express it).
- `scripts/check-api-url-guard.mjs` gains cases for each gap. Each case is shown red by a mutation that removes the new rule, and the selftest stays green on the real config.
- `npm --prefix frontend run lint` still passes at zero warnings. Any new line disable carries a reason.

## Driver additions (2026-12-14)

- Premise check first: run the current guard against a crafted file per gap and show each gets through (red), committed as raw output.
- Enumerate every current template in `frontend/src` whose first quasi is empty and that contains "/api", and decide each case explicitly in design.md, so the rule causes no false positives.
- Any file this PR creates or grows past ~400 lines is split in this PR.

## Background

Origin: HEL-2117 (PR #1473), `openspec/changes/archive/2026-12-13-resolve-api-urls-against-origin/design.md`. The HEL-2117 skeptic probes are archived under the main checkout's `.concertino/runs/HEL-2117/evidence/scratch/` (`skeptic-guard-probe.mjs`, `skeptic-d5-imports-probe.mjs`); read them, do not copy them into the repo.
