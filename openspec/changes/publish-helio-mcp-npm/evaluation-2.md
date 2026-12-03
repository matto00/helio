## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed commit: 50bc9d305e0a2c293775cbe8ff57f8d4aaf625e5. The cycle-2 delta is `97e5c0294..50bc9d305`. It touches
`.github/workflows/publish-helio-mcp.yml`, `docs/helio-mcp-npm.md`, `helio-mcp/README.md`, `files-modified.md` and
the cycle-1 report. No source, test or script file changed.

### Phase 1: Spec Review — PASS
Issues: none.

- Cycle-1 CR1 is fixed. `docs/helio-mcp-npm.md:58` now links to `deployment.md#publishing-helio-mcp-to-npm-hel-1561`,
  which matches the slug of the heading at `docs/deployment.md:324`.
- Cycle-1 CR2 is fixed. `helio-mcp/README.md:78-79` now says
  "`HELIO_API_BASE_URL=http://localhost:8080 npm start` (without it, production)".
- C3 still holds: `helio-mcp/README.md` is 564 lines and `docs/agent-native.md` is 418, the same as the base.
- The new prerelease branch is consistent with the spec. The "Tag-driven publish" requirement is unchanged: the
  version-equality and main-reachability steps are untouched and still run before publish, with provenance kept on
  both branches.
- CONSTRAINTS C1 to C4 are honored. No publish, tag, secret or production request was made.

### Phase 2: Code Review — PASS
Gates, run fresh by me in WORKTREE_PATH:

| Gate | Result |
| --- | --- |
| `npm run format:check` | exit 0 |
| `npm run lint` | exit 0 |
| `check:workflow-tag-namespaces` and its selftest | exit 0 (the workflow was edited, so this re-parses it) |
| `check:helio-mcp-pack:selftest` | exit 0 |
| js-yaml load of `publish-helio-mcp.yml` | parses |

What I did not re-run, and why:
- Root jest and `check:helio-mcp-pack`. Their inputs did not change in this cycle: no file under `helio-mcp/src`,
  `package.json`, `tsconfig*` or `scripts/` was touched. Cycle 1's fresh run covers them: 119 suites and 1170 tests
  passed, and the pack check passed.
- I also skipped `check:helio-mcp-pack` to avoid rebuilding `helio-mcp/dist` in the worktree a second time.

Prerelease branch (`publish-helio-mcp.yml:62-67`). I exercised the `case` arm directly:

| Version | Branch taken |
| --- | --- |
| `0.1.0` | `latest` |
| `1.2.3` | `latest` |
| `0.2.0-beta.1` | `next` |
| `1.0.0-rc.0` | `next` |

- The version is read from `./package.json` in `working-directory: helio-mcp`, and the earlier step already proved
  that version equals the tag's.
- `NODE_AUTH_TOKEN` is still scoped to this one step.
- The worktree is clean: `git status --short` shows no changes.

Issues: none.

### Phase 3: UI Review — N/A
No UI-trigger paths changed. This is a helio-mcp, CI and docs change.

### Overall: PASS

### Non-blocking Suggestions
- `docs/deployment.md` ("Publishing helio-mcp to npm") could add one sentence saying that a prerelease version
  publishes under the `next` dist-tag.
- Edge case: a release version whose build metadata contains a `-`, such as `1.0.0+build-1`, would match `*-*` and
  go to `next`. This is harmless and unlikely given the stated semver policy.
- The cycle-1 non-blocking notes still apply:
  - The README's "Creating a PAT" section is localhost-only.
  - The PR body should state the red-run fallback.
  - The PR body should restate the owner calls: confirm `api.helioapp.dev`, choose the GPL SPDX variant, and note
    the root `package.json` `ISC` license field.
