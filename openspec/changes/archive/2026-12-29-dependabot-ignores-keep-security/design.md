# Design: ignore rules that keep security updates

## Context

Sources, read 2026-12-29.

GitHub docs, "Dependabot options reference" (docs.github.com/en/code-security/dependabot/working-with-dependabot/dependabot-options-reference):

- "All options marked with a [shield] icon also change how Dependabot creates pull requests for security updates, except
  where `target-branch` is used." `ignore` and `allow` carry that icon.
- `ignore`: "`versions`: Ignore specific versions or ranges of versions." "`update-types`: Ignore updates to one or more
  semantic versioning levels." The supported values are all named `version-update:...`.
- `allow`: "`update-types` only affects _version_ updates, not _security updates_."
- `groups`, `applies-to`: "When undefined, defaults to version updates."

GitHub docs, "Controlling which dependencies are updated": ignoring applies "when it opens pull requests for version
updates and security updates".

**The docs do not say that `update-types` under `ignore` leaves security updates alone.** GitHub's own code does.
dependabot-core at b6ba589ca, `common/lib/dependabot/config/ignore_condition.rb`:

```ruby
def ignored_versions(dependency, security_updates_only)
  return versions if security_updates_only
  return [ALL_VERSIONS] if versions.empty? && transformed_update_types.empty?
```

A security job sees only `versions`. A rule without either hides everything from version jobs.

`evidence/ignore-probe-output.txt` runs that class on our five rules and every published stable version above the installed one:

| Package | Installed | Held today by `versions` | New rule | Held by the new rule | Security updates hidden, old / new |
| --- | --- | --- | --- | --- | --- |
| `typescript` | 5.9.3 | >=7 | major (HEL-2295's) | >=6 | 7.x / none |
| `eslint` | 9.39.3 | >=10 | major | >=10 | 10.x / none |
| `@eslint/js` | 9.39.5 | >=10 | major | >=10 | 10.x / none |
| `js-yaml` | 4.3.3 | >=5 | major | >=5 | 5.x / none |
| `react-grid-layout` | 2.2.4 | >=2.3.0 | minor, major | >=2.3 | 2.3.0 and up / none |

(TypeScript 6 is already held today, by HEL-2295's rule.)

## Decisions

### 1. Four majors: `update-types: ["version-update:semver-major"]`

Exactly the same versions stay held. The `typescript` rule with `versions` is removed, and HEL-2295's rule stays; its
comment names HEL-1726 too.

### 2. `react-grid-layout`: minor and major

`update-types` counts from the installed version, so it holds every minor above it. 2.2.4 is installed and 2.3.0 is the
next minor, so today the rule holds exactly what `>=2.3.0` holds, and 2.2.x patches still arrive. The two forms differ only
if the installed version moves past 2.2 (by hand or by a security update): the new rule then holds the next minors, until
someone removes it. HEL-1728's comment already asks for the rule to go at that point.

The other way, `versions: [">=2.3.0"]` with a comment "cannot arrive", loses every security fix from 2.3.0 on. It is worse.

The comment says the upstream fix is unreleased. It is in 2.4.0 (2026-12-01; GitHub compare: 2.4.0 is ahead of 1468c0f). The
sentence is corrected. The hold stays: its second condition, the test passing 20/20, is not checked here.

### 3. Groups cannot bring a held package back

No group sets `applies-to`, so the groups cover version updates only. A version update of a grouped package goes through the
same ignore conditions (`job.rb`, `ignore_conditions_for`). Seen in this repo: bundle #1625 (2026-12-28) took `prettier`
3.8.1 to 3.8.5 while 3.9 and 3.10 exist, held only by `update-types`. A security update arrives as its own PR.

### 4. What a security PR does then

It goes the way of every Dependabot PR: a patch or minor merges by itself when CI is green, a major gets a label and waits.
So a `react-grid-layout` security fix in 2.4 or later would merge on green CI. That is the existing policy for security
updates and is not changed. The doc says it in one sentence, because the package is held for a fault CI sees only partly.

### 5. The check

In `scripts/check-dependabot-groups/rules.mjs`:

- `VERSIONS_RULES` and its exception go. Any `versions` in an `ignore` rule fails, alone or beside `update-types`, in every
  ecosystem.
- A block with `allow` fails: the docs mark `allow` for security updates, and `job.rb` (`allowed_update?`) drops a
  vulnerable dependency that no `allow` entry names. Nothing uses `allow` here.
- Unchanged: a rule without `update-types` fails; `applies-to: security-updates` fails.

The self-test gets three cases that must fail: `typescript` with `versions` (it passes today), `versions` beside
`update-types`, and `allow`. The case that let the old rule pass changes to a level rule. A last proof runs
the new check on the old `.github/dependabot.yml`: it must name all five rules.

### 6. Docs

`docs/dependency-management.md`: the "What is held back now" table gets `eslint`, `@eslint/js`, `js-yaml` (major) and
`react-grid-layout` (minor, major), with reasons. The sentence on "the older rules" keeps only what is still true.

## Risks

- `update-types` in `ignore` leaving security updates alone is GitHub's behaviour in code, not a promise in its docs. If it
  changes, nothing here notices. The next security PR for one of the 20 or so held packages would be the first live proof.
- Only GitHub can read the file for real, after the merge.

## Planner Notes

- Self-approved: rejecting `allow` in the check. The ticket says "a rule that hides security updates", and `allow` is one.

## Gate-Chain Implications Checklist

`.husky/pre-commit` is not changed. It already runs `check:dependabot` and its self-test.

- **What does it execute?** `node scripts/check-dependabot-groups.mjs` and its self-test, each in one Node process: no
  subprocess, no git, no network.
- **What environment does it inherit, and from where?** The hook's environment, from git. Neither script reads an
  environment variable or calls git.
- **Does it write anything outside its own sandbox?** No. It reads `.github/dependabot.yml` and three `package.json` files
  and writes to stdout and stderr only.
- **Does it behave differently from a linked worktree than from a main checkout?** No. The repo root comes from the
  script's own path.
- **What happens on its first run?** It passes on the configuration in the same change. It imports only Node built-ins and
  its own modules.
