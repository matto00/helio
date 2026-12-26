## Evaluation Report — EVAL_CYCLES=1 (evaluation-4.md)

Reviewed commit: `0810913cdfee3ccdb9894a594c192832cefa00f4`, against base `92dcc42bf` (resolved live; still the head of origin/main). Narrow scope: what changed since the PASS at `fb7045a51`, plus the CI checks my earlier passes did not run.

### Phase 1: Spec Review — PASS

Issues: none.

- **The claim holds.** Outside `openspec/`, the only difference from `fb7045a51` is `scripts/dev-data/selftest/seeds.mjs`.
- **Squash:** it lost nothing. Every other file is identical to the commit I passed.
- **Archive:** every file of the change is there. All moved files are identical except `changed-files.md`, which gained a path list and dropped the stale `slick` line I had reported. `evaluation-3.md` matches my persisted copy.
- **Synced specs:** `twitch-oauth-grant` and `twitch-source-connector` in `openspec/specs` hold the same requirements as the change's deltas. `connector-brands` and `connector-registry` have their Twitch requirement and edits, and keep `webhook`.

### Phase 2: Code Review — PASS

Issues: none.

**The dev-data self-test.** `npm run selftest:dev-data` passes: 114 of 114. The new seeds do guard the delete. In a throwaway worktree I made the database keep one row at a time, by a trigger added to V171, and ran the whole self-test:

| Row kept | Result |
| --- | --- |
| `twitch:refresh` token row | fails, naming `connector_credentials` |
| `twitch:access` token row | fails, naming `connector_credentials` |
| `twitch_grants` row | fails, naming `twitch_grants` |
| `twitch_grant_states` row | fails, naming `twitch_grant_states` |
| none (control) | 114 pass |

With the old seeds back it fails with "no seed: twitch_grant_states", which is the gap CI's frontend job stops on.

**Other CI steps the commit hook does not run.** I compared every `npm run` in `ci.yml` with the hook. CI runs 43 that the hook does not. All 43 pass here, `selftest:dev-data` included, so I found no other gap of that kind. `check:landing-build` and `check:hosting-headers` read the frontend build I made at `fb7045a51`; the frontend source has not changed since.

I also reran, because `openspec/` and `scripts/` changed: lint, format:check, repo-integrity, schemas, openspec, spec-structure, evidence-paths, no-credential-leak, ci-complete-needs and e2e-shard:selftest. All pass.

**CI on `cccedda49` (PR #1592):** I checked it. All backend, e2e, e2e-prod-build, frontend-jest, security, docker-image and CodeQL jobs passed. Only `frontend` failed, and `ci-complete` with it. The `security` job's steps are not npm checks of this kind and I did not run them; no dependency, workflow or build file differs from main.

### Phase 3: UI Review — N/A

Nothing under the Phase 3 triggers changed in code since `fb7045a51`; `openspec/specs` changed in text only. Evaluation 3's UI result stands.

### Overall: PASS

`0810913cd` is not on GitHub yet, so CI has not run on it. The merge still needs a green `ci-complete` on the pushed head.

### Non-blocking Suggestions

- `seeds.mjs`: `token_row` is the only snake_case function name in that file; `tokenRow` would match the rest.
- This is the kind of failure only CI shows. A change that adds a table owned by a user should run `npm run selftest:dev-data` before pushing.
