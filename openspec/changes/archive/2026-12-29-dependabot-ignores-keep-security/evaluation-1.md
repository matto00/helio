## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed at 5eb0fd2ca4d30433fb6a081c0d5be34991ae7ba4, base origin/main resolved live.

### Phase 1: Spec Review — PASS

Issues: none.

- **Security updates arrive for the five.** GitHub's options reference marks `ignore` as affecting security updates and
  does not say that `update-types` under it spares them. dependabot-core does: `ignored_versions` returns only `versions`
  in a security job, and `job.rb:516` logs "(doesn't apply to security update)" for update types. The file header says the
  claim comes from the code and not from the docs, which answers the first criterion honestly.
- **Held versions, checked again.** Installed versions read from the three lock files, published ones from `npm view`
  today: typescript 5.9.3, eslint 9.39.3, @eslint/js 9.39.5, js-yaml 4.3.3, react-grid-layout 2.2.4. For the first four,
  `semver-major` holds every version the old range held. For react-grid-layout the next release after 2.2.4 is 2.3.0, so
  minor and major hold exactly `>=2.3.0`. Nothing extra is held: typescript 6 was already held by the HEL-2295 rule.
- **"released in 2.4.0"** is right: GitHub compare of 1468c0f and 2.4.0 gives ahead 87, behind 0.
- No workflow, permission, auto-merge or package version is touched. The hook isolation transcripts of task 3.2 are in the
  run's evidence folder.

### Phase 2: Code Review — PASS

Issues: none.

- **Reused run:** `.concertino/scratch/HEL-2311/commit-2.txt` (hooks on, commit 5eb0fd2ca): lint, types, format and all
  checks ran and the commit was made; jest 1448 and 14351 tests passed, 0 failed.
- **My own runs:** `check-dependabot-groups.mjs` OK, exit 0; self-test 42 passed, 0 failed.
- **My own faults** (`.concertino/scratch/HEL-2311/eval/probe.mjs`, output in `probe-output.txt`): 21 cases in memory on
  the real file. 19 bad shapes all fail: `versions` as scalar, block list, empty, quoted key, with an anchor, first in the
  item, beside `update-types`, in the sbt and Actions blocks; a flow mapping; a merge key; a rule with a name only, `*`,
  empty or null `update-types`; `allow` empty, quoted or filled; a group for security updates. The unchanged file and a
  rule with all three levels pass, as they should. I found no `ignore`, `allow` or group shape that gets through.
- `exclude-paths` and `cooldown` are allowed keys; the docs mark both as version updates only, so they hide nothing here.
- The red runs (`red-selftest.txt`, `red-old-config.txt`) show the three new cases and all five old rules caught.

### Phase 3: UI Review — N/A

No UI, backend or schema file changed (the spec delta is about this check only).

### Overall: PASS

### Non-blocking Suggestions

- `scripts/check-dependabot-groups/rules.mjs`, the message for a rule without `update-types` ("hides every update, security
  fixes included") is older than this change. By the code this change cites, such a rule has empty `versions` and a
  security job ignores nothing for it, unless GitHub's service, which is not public, fills the range in. Rejecting the
  rule is right either way. If the line is edited again, "so it hides every version update" is what the sources support.
