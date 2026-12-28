# Design: bundle Dependabot updates

## Context

Sources, read 2026-12-28: GitHub docs `dependabot-options-reference.md`, `dependabot-security-updates.md`, `dependabot-pull-request-comment-commands.md` (github/docs main); dependabot-core at b6ba589ca; the SchemaStore schema `dependabot-2.0.json`; the last 100 Dependabot PRs with their commit metadata and CI runs; four Dependabot job logs of this repo (2026-12-27 and 28).

What Dependabot does today:

- The docs say a dependency goes to the first group it matches. The updater also compares pattern specificity: a group with no `patterns` scores 500, `@types/react*` about 98, `"*"` scores 1, an exact name 1000. So `@types/react` goes to `dev-dependencies`, not to `react`, on every run (job log 52048069535: "belongs to more specific group 'dev-dependencies'"; PRs 1289, 1448, 1516). First-match and Dependabot agree only when each name matches one group.
- **An open group PR blocks its names for every other group.** Groups with an open PR are handled first; every name they match by pattern is marked handled, whatever their `update-types`. A second group that matches the same names then opens nothing, and nor does an individual PR. The upstream fix is behind a flag that is off in this repo's job logs (dependabot-core issues 10492 and 14202). An open individual PR blocks nothing.
- A group's `update-types` is judged per dependency against its LATEST allowed version. While a major is available and not ignored, the package's own minors do not enter the bundle. An ignored major lets them in.
- A group without `applies-to` covers version updates only; security updates are never grouped with version updates. Real case: #1104, a zod security PR, arrived on its own although `mcp-sdk` names zod.
- `directories` lets one block and its groups cover several directories in one PR.
- `ignore` with `versions` also hides security fixes in that range. `ignore` with `update-types` affects version updates only (`ignore_condition.rb`: `return versions if security_updates_only`).
- A default cooldown of 3 days applies to version updates, not to security updates.

Why each open Dependabot PR is stuck (2026-12-28):

| PR | Reason |
| --- | --- |
| 1542 sbt, 62 updates | Majors (`json-schema-validator` 3 does not compile). The sbt bump fails the Dockerfile pin self-test. The security job reports 10 advisory groups, jackson among them. |
| 1516 frontend dev, 15 | `parse5` 8 is ESM only and fails one jest test. The other 14 wait for it. |
| 1447 root dev, 11 | `audit-ci` 8 (major) drops a flag. Two MINORS also fail: `eslint-plugin-react-hooks` 7.1.1 (48 lint errors) and `@playwright/test` 1.66.1 (every e2e leg). |
| 1144 upload-artifact 4 to 7 | Green. A major, so it waits for the owner. 38 CI runs with its predecessor 927. |
| 1128 helio-mcp dev, 3 | Majors (`typescript` 6; `@types/node` 26). |
| 1539 express-rate-limit patch | One listed flaky e2e test. Nobody reran it. |

So majors are the main reason, and two minors would hold a bundle in the same way.

## Goals / Non-Goals

Goals: clearly fewer patch/minor PRs; majors and families apart; security untouched; a red bundle is quick to unblock.

Non-goals: any change to the auto-merge workflow (HEL-1845 stays parked); any dependency bump; `cooldown` settings (the 3-day default is enough for a weekly run).

## Decisions

### 1. One npm bundle across the three directories

`directories: ["/", "/frontend", "/helio-mcp"]` in one npm block. Group `npm-minor-patch`: `patterns: ["*"]`, `exclude-patterns` with every family pattern, `update-types: ["minor", "patch"]`.

HEL-901 and HEL-898 argue against a group that holds everything: one breakage blocks independent updates. That argument still holds for majors, families and security updates, and those stay out. For patches and minors the owner has asked for fewer PRs, and a bad one can now be left out by one rule. Per-directory bundles were rejected: `typescript-eslint`, `prettier`, `@types/node` and `tsx` release about weekly, so three bundles mean up to three full CI runs a week for what one covers.

The `ignore` lists of the three blocks are merged. The four HEL-1725 rules are identical in all three; the `react-grid-layout` rule names a package only `/frontend` has. `open-pull-requests-limit` is 15 for the merged block: 6 groups can be open, and the rest is room for new majors. At the limit Dependabot stops opening PRs, the bundle included, and the YAML comment says so.

### 2. Families: own group, every level, excluded from the bundle by name

A family group has no `update-types`. Splitting a family by level would put react 20 in one PR and `@types/react` 19.x in another. The cost is one extra PR in the weeks a family moves (about 0.9 a week in the data).

HEL-898 rejected `exclude-patterns` as a second place to maintain. It is used now because it makes "one name, one group" true under the documented rule and under the specificity rule, and the check fails when the two lists drift apart. The file's header comment is corrected.

`react-markdown` is a production dependency of `/` too. In the merged block it belongs to the `markdown` family there as well: the family table gets a `markdown` entry for `/` with that one member, and its `DECLARED_INDEPENDENT` entry goes. Both copies then move in one PR.

### 3. Majors: no group

There is no major group. Two groups with the same names cannot both work while one PR is open, and a major PR stays open until a person decides. Majors are left to individual PRs, which block nothing.

The three states:

- (a) No group PR open: the bundle opens with the patches and minors. Names it rejected because their update is a major are not marked handled, so each major opens its own PR in the same run.
- (b) A major PR open, the bundle just merged: the major PR blocks no name. The next bundle opens normally.
- (c) A red bundle open: families still open theirs, because no name is shared. New majors wait until the bundle merges or closes. That is a delay for majors only.

The cost of a waiting major is CI. While it stays open, a PR with a major used about 2 to 3 full runs a week, against 14.5 a week for all version updates together. Nine single majors would eat the whole saving. So every major that waits today, except one, is held by a named rule `ignore` + `update-types: ["version-update:semver-major"]`, as sbt already does for four families:

- shown to fail in CI: `audit-ci` 8, `parse5` 8, `typescript` 6, `json-schema-validator` 3;
- should follow the Node major we run (22): `@types/node`;
- never tried alone: `@testing-library/jest-dom` 8, `@vite-pwa/assets-generator` 2 (needs `vite-plugin-pwa` 2 first), `@vitejs/plugin-react` 6, `vite-plugin-pwa` 2, `java-otp`, `protobuf-java`, `mysql-connector-j`, `logstash-logback-encoder`.

The YAML comments keep these three reasons apart, and the how-to lists the held majors under "take a major": a person takes one by removing its rule. Their packages' patches and minors arrive again. New majors of other packages still arrive alone.

The exception is `upload-artifact` 7: it is green and ready, and only the owner decides on a major. Until then it costs about 3.4 runs a week (38 runs over the 11.1 weeks that 927 and 1144 were open). The driver gets this as a question.

Ignoring every major was rejected here: no major would arrive any more, and that is the owner's decision. It is handed to the driver as a question.

### 4. sbt and GitHub Actions

One group each: `sbt-minor-patch` and `github-actions-minor-patch`, `patterns: ["*"]`, `update-types: ["minor", "patch"]`.

`org.scala-sbt:sbt` is in `exclude-patterns` of the sbt group and comes alone. `selftest:docker-install-sbt` requires `project/build.properties` to equal the Dockerfile's checksummed pin, so a bump can never pass without a manual change.

### 5. Leave out the two known bad minors now

`@playwright/test` and `eslint-plugin-react-hooks` get `ignore` rules with `update-types` minor and major, so patches and security updates still come. Without them the first bundle is red on day one and holds back frontend updates that merge by themselves today. The executor checks the rest of the root minors for further ones (task 1.3).

The probe found a third: `prettier` 3.9 and later formats 39 files differently (`evidence/first-bundle-probe.md`). It has the same rule.

The sbt bundle is expected to stay red at first (jackson, netty, grpc against Spark). It cannot be tried here without sbt; it is no worse than today, and the PR says so.

### 6. The check

Rules in `scripts/check-dependabot-groups/` (each with a reason text and a self-test case):

- A block's directories are `directory` or `directories`; families and coverage are judged per directory. A listed npm directory without a `package.json` is an error, where today it is skipped silently.
- No name matches two groups of a block, order and `update-types` ignored, `exclude-patterns` honoured. For npm this is checked on every manifest package. For blocks without a readable manifest, at most one group may match everything.
- A family's members all match its one group. That group has no `update-types` and matches no package of the block's manifests that is outside the family of that name (HEL-901).
- Every other group sets `update-types`, and never lists `major`.
- Every npm manifest package outside the families matches a minor/patch group. sbt and github-actions blocks have one with `patterns: ["*"]`.
- No group sets `applies-to: security-updates`.
- An unknown key in a group or a block fails, since GitHub reports a bad file only after the merge.
- A repeated key or a line that belongs to no mapping fails in the parser, which would otherwise drop it unseen. A wrong `applies-to` or schedule interval fails, and so does a missing npm, github-actions or sbt block.
- An `ignore` rule needs `dependency-name` and `update-types` with the three GitHub values, and no other key. `versions` is allowed only on the five npm rules that had it before this change.
- Without a manifest (sbt, github-actions), every pair of groups is compared: a pattern of one that a pattern of the other also takes must be excluded there.

The one-group rule replaces the first-match model, so the first-match function leaves the check. If the replay needs it for the old file, it lives in `evidence/`.

An `ignore` rule with `versions` hides security fixes too. The existing HEL-1725 and HEL-1728 rules do this today. They are reported to the driver and not changed here.

### 7. Expected number and measurement

`evidence/replay.mjs` replays the last 100 PRs through the check's own parser and matcher, on the old and the new file. It models that an open group PR blocks every other group and every individual PR for the names it matches, and it reports under both models of an open bundle (updated in place while its set of names is unchanged, which is what the history shows; or, as the upper bound, a new PR for every weekly change):

- version-update PRs a week, all, and those that carry a patch or minor;
- patch and minor UPDATES that arrive a week, so that a blocked bundle shows as a drop;
- full CI runs a week, the figure the ticket is about: 14.5 before. After, it is an estimate from the runs per PR in the data, for PRs without a major and for the one open major, with the assumption written next to it. The estimate names the sbt bundle separately, because it is expected to stay red at first.

A run of the replay on a file with a second, major group must show the drop. First figures from planning: 4.8 PRs a week before, about 2 after, upper bound about 3. The executor's run is the one that counts.

The command in the doc reports the same values (CI runs through a second command) plus how many of those PRs merged, for 2027-01-03 to 2027-01-30 (four weekly runs, without the burst at the config change). It is run on 2027-01-31. Both dates assume a merge before 2027-01-03 and move with it. The doc states the expected value of each, and says that few PRs together with few updates means something is blocked, not saved.

## Risks

- The first run after the merge opens the new group PRs. The old group PRs (1542, 1516, 1447, 1144, 1128) are expected to close, but that part is GitHub's own service and cannot be read. If they stay, a person closes them, because they count against the limit and repeat updates. The after-merge list in the how-to says so.
- One flaky e2e test now holds a whole week's bundle, not one package. The how-to starts with "rerun the failed job"; the auto-merge accepts a rerun because it checks `actor`, not `triggering_actor`.
- HEL-1845's race, if it hits, leaves a whole bundle unmerged until the next weekly refresh.
- A bundle that stays red delays new majors (state c).
- Dependabot's cross-directory behaviour is read from docs and source, not run. The how-to names what to look at after the merge.
- `update-types` compares only three version parts, so an sbt update in a fourth part (`snappy-java` 1.1.10.9 to 1.1.10.13) falls outside the group and comes as its own PR.

## Gate-Chain Implications Checklist

`.husky/pre-commit` is not changed. It already runs `check:dependabot` and its self-test, and both scripts change here.

- **What does it execute?** `node scripts/check-dependabot-groups.mjs` and its self-test. Both run in one Node process: no subprocess, no git, no network.
- **What environment does it inherit, and from where?** The hook's environment, including `GIT_DIR` and `GIT_INDEX_FILE` from git. Neither script reads an environment variable or calls git.
- **Does it write anything outside its own sandbox?** No. It reads `.github/dependabot.yml` and three `package.json` files and writes only to stdout and stderr.
- **Does it behave differently from a linked worktree than from a main checkout?** No. The repo root comes from the script's own path, not from git or the current directory.
- **What happens on its first run?** It passes on the configuration in the same change. It needs no install: it imports only Node built-ins and its own modules.
