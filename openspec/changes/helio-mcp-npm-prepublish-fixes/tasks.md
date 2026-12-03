## Standing Constraints

- [C1] `helio-mcp/README.md` must not grow in line count (583 on main); `docs/agent-native.md` is not edited unless an
  item requires it, and then must not grow.
- [C2] Never `npm publish`, never create/read an npm token, never push a tag, never read or add secrets;
  `npm pack --dry-run` only. Never read any `.env` file.
- [C3] Red first: each new test/assertion is run and fails on the unfixed code before the fix; transcripts committed
  as `.txt` under `openspec/changes/helio-mcp-npm-prepublish-fixes/evidence/`.

## 1. Red tests

- [x] 1.1 Extend `helio-mcp/src/licenseFile.test.ts` with licence (both package.json) and description assertions;
  run it and record the red failure
- [x] 1.2 Add `helio-mcp/src/readmeLinks.test.ts` (design D5); run it and record red on the two `../docs/` links
- [x] 1.3 Add bracket-negation assertions to `scripts/check-workflow-tag-namespaces.selftest.mjs`; run and record red
- [x] 1.4 Add `orphanDistPaths` assertions to `scripts/check-helio-mcp-pack.selftest.mjs`; run and record red
- [x] 1.5 Plant `helio-mcp/dist/zzOrphan.js`, run the unfixed `check-helio-mcp-pack.mjs`, record OK + the listing
  containing it (design D2); remove the plant
- [x] 1.6 Add a connection-error wording test (new parts present, no PAT hint); record red
- [x] 1.7 Commit the red tests and transcripts (or keep `.txt` evidence if the hook refuses, noted for the PR)

## 2. Implementation

- [x] 2.1 Set `license` to `GPL-3.0-only` in both package.json files and the new description; 1.1 goes green
- [x] 2.2 Rewrite README PAT section (D6) and make outbound links absolute; 1.2 green; `wc -l` <= 583
- [x] 2.3 Reject bracket negation in `globToRegExp` (D3); 1.3 green; `npm run check:workflow-tag-namespaces` passes
- [x] 2.4 Clean dist + `orphanDistPaths` in `check-helio-mcp-pack.mjs` (D1); 1.4 green; 1.5 re-run shows no orphan
- [x] 2.5 New connection-error wording (D7), update `userinfoRedaction.test.ts`; 1.6 green

## 3. Tests and gates

- [x] 3.1 Mutation: revert each fix in turn and confirm its test goes red; record in evidence
- [x] 3.2 `npm run check:helio-mcp-pack:selftest`, `check:helio-mcp-pack`, both tag-namespace scripts pass
- [x] 3.3 `npm pack --dry-run` in helio-mcp lists only package.json, README.md, LICENSE and dist/**/*.js
- [x] 3.4 Full helio-mcp jest suite, helio-mcp typecheck, lint and prettier pass
