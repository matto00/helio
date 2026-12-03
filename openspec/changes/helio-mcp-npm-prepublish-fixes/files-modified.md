- `helio-mcp/package.json` — licence GPL-3.0-only; description names build/edit scope and `npx -y helio-mcp`
- `package.json` — root licence ISC -> GPL-3.0-only
- `helio-mcp/README.md` — PAT section leads with Settings -> "Personal access tokens"; outbound links absolute; 583 lines (unchanged)
- `helio-mcp/src/httpAttempt.ts` — network-failure wording for production users (URL, HELIO_API_BASE_URL, network; local-backend hint)
- `helio-mcp/src/userinfoRedaction.test.ts` — verbatim assertion updated to the new wording
- `helio-mcp/src/licenseFile.test.ts` — licence + description assertions
- `helio-mcp/src/readmeLinks.test.ts` — new: README link test
- `helio-mcp/src/connectionFailureMessage.test.ts` — new: wording test (no PAT hint)
- `scripts/check-workflow-tag-namespaces.mjs` (+ selftest) — reject `[^`/`[!` bracket negation
- `scripts/check-workflow-tag-namespaces.selftest.mjs` — bracket-negation assertions
- `scripts/check-helio-mcp-pack.mjs` (+ selftest) — clean dist before build, `orphanDistPaths`, rebuild hint on failure
- `scripts/check-helio-mcp-pack.selftest.mjs` — `orphanDistPaths` assertions
- `openspec/changes/helio-mcp-npm-prepublish-fixes/evidence/*.txt` — red, green and mutation transcripts

Cycle 2 (evaluator notes): README comment `# 2. Mint a PAT` -> `# Mint a PAT`; `linkProblem` in readmeLinks.test.ts is no longer exported.

Notes: the design's premise held. Premise differences: none found. The red commit was refused by the pre-commit hook
(jest runs the failing tests), so red tests and evidence land in the same commit as the fix; red-run.txt is the record.
