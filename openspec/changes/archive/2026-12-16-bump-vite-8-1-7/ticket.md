# HEL-2173: CI security red on every PR: bump Vite to clear GHSA-p4f5-76q4-ffq7

## Description

A critical Vite advisory was published on 2026-12-16 (GHSA-p4f5-76q4-ffq7). The frontend lockfile has Vite 8.1.6, which is affected. The `security` job now fails on every pull request, so nothing can merge.

The advisory covers Vite dev servers that are exposed to the network. The production site does not run Vite.

## Acceptance criteria

- `frontend/package-lock.json` resolves Vite to a patched version. 8.1.7 is the smallest step.
- The `security` job passes, with no new entry in the audit allowlist.
- No unrelated dependency changes. Packages that the new Vite version itself requires may move.
- The frontend builds, and the dev server still starts and proxies to the backend.
- `npm ci` succeeds from a clean checkout.

## Notes

- Affected range: >= 8.0.0, < 8.1.7. Vite 8.1.7 asks for rolldown ~1.1.7 (8.1.6 asked for ~1.1.5); its other dependency ranges are the same.
- Do not use Dependabot PR #1448. HEL-2163 is the model for process and evidence.
