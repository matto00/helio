# Dependency & CVE Management

How Helio's dependencies are kept current and how a new security finding gets
triaged. Covers what actually ships (epic HEL-434: HEL-452 backend CVE
remediation, HEL-456 Dependabot config + auto-merge, HEL-459 CI security gate).
If this doc and the live config ever disagree, the config is the source of
truth — the files listed at the end of each section are what to re-check.

## Cadence

`.github/dependabot.yml` has three update blocks, all **weekly**:

| Block            | Covers                                    | Patch and minor arrive in    | Open PR limit |
| ---------------- | ----------------------------------------- | ---------------------------- | ------------- |
| `npm`            | `/`, `/frontend`, `/helio-mcp`            | `npm-minor-patch`            | 15            |
| `github-actions` | workflows and `.github/actions/*`         | `github-actions-minor-patch` | 10            |
| `sbt`            | `/backend` (`org.scala-sbt:sbt` is alone) | `sbt-minor-patch`            | 10            |

- A major arrives as a PR of its own.
- The families `echarts`, `redux`, `markdown`, `react` and `mcp-sdk` each have
  their own PR, with every level in it, majors included.
- Security updates are not in any of these groups and arrive on their own.
- A new release waits 3 days before a version update (Dependabot's default
  cooldown). Security updates do not wait.
- An `sbt` version with a fourth part (`1.1.10.9` to `1.1.10.13`) can fall
  outside the bundle and arrive alone.

PRs are labelled `dependencies`. At the open PR limit Dependabot stops opening
PRs, the bundle included. `npm run check:dependabot` enforces the group rules
and checks the `ignore` rules.

**sbt is version-updates-only.** Dependabot does not support
security-advisory-driven updates for the `sbt` ecosystem — the `sbt` job above
only opens PRs for new releases on its weekly schedule, the same as any other
ecosystem's routine bump. It does **not** open an out-of-band PR the moment a
new CVE is published against a backend dependency, the way GitHub's
security-advisory-triggered updates do for `npm`/`github-actions`. Backend CVE
coverage instead comes from the CI `security` job's own scan (below), which
runs on every push/PR regardless of Dependabot's schedule (subject to the
`paths-ignore` caveat in "CI CVE gate" below).

Source: `.github/dependabot.yml`.

## When a bundle is red

One bad update holds the whole bundle until you leave it out.

1. **Is it a flaky test?** If the failure does not look connected to any package
   (a timeout, a network error, a known flaky test), use "Re-run failed jobs" on
   the CI run. A rerun does not stop the auto-merge: it checks who started the
   run the first time.
2. **Find the package.** Open a failed job from the PR's "Checks" tab and read
   the first error. Skip `ci-complete`: it is red whenever another job is. Then
   look for that package in the table in the PR description, which lists each
   package with its old and new version. A tool can be the step that fails
   (`audit-ci`, `prettier`, Playwright's install); an advisory in the `security`
   job names its package. If several jobs fail for different reasons, there may
   be more than one bad package.
3. **Confirm it** by putting that one package back, in a throwaway worktree:

   ```bash
   git worktree add --detach ../bundle-check
   cd ../bundle-check
   gh pr checkout <PR number> --detach
   npm ci && npm --prefix frontend ci && npm --prefix helio-mcp ci
   # In the directory whose package.json has the package (here, frontend):
   (cd frontend && npm install <package>@<old version>)
   # Then run what failed, for example:
   npm run lint
   ```

   If it passes now, you found it. If you cannot tell which package it is, put
   half of them back and repeat. For `sbt`, set the old version in
   `backend/build.sbt` and run `cd backend && sbt testFull`. If you cannot run
   the failed check on your machine, skip this step: CI will tell you after
   step 5.

   When you are done, clean up from your own checkout:

   ```bash
   git worktree remove --force ../bundle-check
   ```

4. **Leave it out** in a normal PR (not on the Dependabot branch): add a rule to
   the `ignore` list of that ecosystem's block, with a ticket number.

   ```yaml
   # HEL-1234: 3.2.0 breaks the typecheck.
   - dependency-name: "some-package"
     update-types: ["version-update:semver-minor", "version-update:semver-major"]
   ```

   Name the level that failed and the levels above it: for a failing patch, all
   three (`semver-patch`, `semver-minor`, `semver-major`). Use `update-types`,
   **never `versions`**: `versions` also hides security fixes. In a family,
   name every member that has to move with it.

5. **Get the rest.** After that PR merges, comment `@dependabot recreate` on the
   red bundle PR, or wait for the next weekly run. If the set of packages
   changes, Dependabot closes that PR and opens a new one: look for the new one.

**`npm ci` says `lock file's <package>@<version> does not satisfy ...`** (or
`npm run check:npm-lock` reports `invalid`). The lock file does not follow
`package.json`, usually because an `overrides` entry never took effect there, so
no single package in the bundle is to blame. Fix the override or the lock file on
`main` in a normal PR (manual triage runbook, step 2), then do step 5.

**Do not push to the Dependabot branch.** Your push makes you the author of the
CI run, so the PR no longer merges by itself.

**Take it back in:** remove the rule, in a normal PR, once a release fixes the
problem.

### What is held back now

| Package                                                                                                                                        | Held         | Why                                      |
| ---------------------------------------------------------------------------------------------------------------------------------------------- | ------------ | ---------------------------------------- |
| `@playwright/test`                                                                                                                             | minor, major | 1.66.1 failed every e2e leg              |
| `eslint-plugin-react-hooks`                                                                                                                    | minor, major | 7.1.1 reports 48 lint errors             |
| `prettier`                                                                                                                                     | minor, major | 3.9 and 3.10 format 39 files differently |
| `react-grid-layout`                                                                                                                            | minor, major | 2.3.0 broke drag and resize (HEL-1728)   |
| `typescript`, `eslint`, `@eslint/js`, `js-yaml`                                                                                                | major        | broke grouped PRs (HEL-1726)             |
| `audit-ci`, `parse5`                                                                                                                           | major        | failed CI                                |
| `com.networknt:json-schema-validator`                                                                                                          | major        | does not compile                         |
| `@types/node`                                                                                                                                  | major        | follows the Node major we run (22)       |
| `@testing-library/jest-dom`, `@vitejs/plugin-react`, `vite-plugin-pwa`                                                                         | major        | never tried alone                        |
| `@vite-pwa/assets-generator`                                                                                                                   | major        | needs `vite-plugin-pwa` 2 first          |
| `com.eatthepath:java-otp`, `com.google.protobuf:protobuf-java`, `com.mysql:mysql-connector-j`, `net.logstash.logback:logstash-logback-encoder` | major        | never tried alone                        |

The Scala, Pekko and Flyway majors are held too, and `.github/dependabot.yml`
says why.

A security update for a held version still arrives, as a PR of its own, and
follows the auto-merge policy below: a `react-grid-layout` fix in a new minor
would merge on green CI, and that CI runs no browser test for it, so a drag fault
like that one may show only in the night run or on the next `rc/` pull request.

**Take a held major:** remove its rule. Dependabot then opens a PR for that major
(for a family package, in the family's PR). While that major is on offer, the
package's patches and minors are not in the bundle. If you decide against it, put
the rule back.

### After the grouping change merges

The config can only be proven by GitHub. After the first weekly run, check:

- Insights, Dependency graph, Dependabot: no error for `dependabot.yml`.
- One `npm-minor-patch` PR covering the three directories.
- The old group PRs (1542, 1516, 1447, 1144, 1128) and the single patch PR 1539
  are closed. If one is still open, close it by hand: it counts against the limit
  and repeats updates.
- `actions/upload-artifact` 7 arrives as a PR of its own. It is ready; merging a
  major is a person's decision, and it costs CI runs while it waits.
- The `sbt-minor-patch` PR may be red at first: it moves libraries `build.sbt`
  holds at one version (the Jackson family, gRPC).

## Measuring it

Run this on **2027-01-31**, for the four weekly runs from 2027-01-03. If the
change merged after 2027-01-03, move the window and the date along.

```bash
R="2027-01-03..2027-01-30"
gh pr list --repo matto00/helio --author app/dependabot --state all --limit 49 \
  --search "created:$R" --json number,state,headRefName,commits --jq '
  def n: [.commits[0].messageBody | scan("update-type: version-update:semver-(?:patch|minor)")] | length;
  def sbt: .headRefName | startswith("dependabot/sbt/");
  [.[] | select(.commits[0].messageBody | test("update-type: version-update"))] as $v
  | "PRs returned: \(length)",
    "version PRs: \($v | length)",
    "  merged: \([$v[] | select(.state == "MERGED")] | length)",
    "  still open: \([$v[] | select(.state == "OPEN")] | length)",
    "patch/minor updates, npm and actions: \([$v[] | select(sbt | not) | n] | add // 0)",
    "  of them merged: \([$v[] | select((sbt | not) and .state == "MERGED") | n] | add // 0)",
    "patch/minor updates, sbt: \([$v[] | select(sbt) | n] | add // 0)"'
gh run list --repo matto00/helio --workflow CI --event pull_request \
  --user 'dependabot[bot]' --created "$R" --limit 1000 --json databaseId --jq '"CI runs: \(length)"'
```

`49` is the most PRs GitHub returns with their commits. If "PRs returned" is 49,
use two shorter windows. A PR opened before the window and updated inside it is
not counted. "CI runs" also counts security PRs and PRs opened before the window,
and the expected figure does not, so a result a few runs higher is as expected.

| Over four weekly runs                       | Before (2026-11-29..12-26) | Expected |
| ------------------------------------------- | -------------------------- | -------- |
| version PRs                                 | 17                         | 10 to 14 |
| patch/minor updates in PRs, npm and actions | 46                         | 30 to 45 |
| of them merged                              | 6                          | 30 to 45 |
| Dependabot CI runs                          | 59                         | 40 to 45 |

The expectation comes from replaying 100 past PRs, so treat it as rough. About
half of the expected CI runs are the two PRs that stay open (`upload-artifact` 7
and the red `sbt` bundle). **Few PRs together with few merged updates means
something is blocked, not saved.**

## Auto-merge policy

Two workflows implement auto-merge, split across two different GitHub Actions
trigger types because of a hard constraint in `dependabot/fetch-metadata@v3`:
that action resolves the PR it inspects exclusively from
`context.payload.pull_request`, which does not exist on a `workflow_run`
payload.

**Patch and minor updates merge without a browser test** (HEL-2334): a Dependabot
pull request runs the frontend and backend suites, and browser tests only when it
changes files under `e2e/` ([which tests CI runs](ci-suites.md)). A fault that only
a browser sees is found later, by the nightly run or by the `rc/` pull request
before a release.

1. **`dependabot-metadata.yml`** — triggers on `pull_request:
[opened, synchronize, reopened]`, gated to `github.actor ==
'dependabot[bot]'` (skips cleanly, not failed, for human PRs). Runs
   `dependabot/fetch-metadata@v3` and records its `update-type` output as one
   of the PR labels `dependabot-semver-patch` / `dependabot-semver-minor` /
   `dependabot-semver-major`. On a `synchronize` event (e.g. Dependabot
   force-pushing a rebase) it removes any stale semver label from a prior run
   first, so at most one is ever present.

2. **`dependabot-auto-merge.yml`** — triggers on `workflow_run: ["CI"],
types: [completed]`, gated to `conclusion == 'success' && event ==
'pull_request'`. It resolves the PR for the CI'd head SHA, **re-verifies
   authenticity and freshness itself** (it does not trust the metadata
   workflow's trigger as an authenticity signal — only the label value that
   workflow leaves behind), then reads back the `dependabot-semver-*` label:
   patch/minor merge via `gh pr merge --squash --delete-branch`; major gets
   labeled `major-update` for manual review instead.

**Why not native `gh pr merge --auto` / GitHub's auto-merge toggle:** `main`
requires the `ci-complete` check, so those would now wait for CI. This workflow
was built when nothing was required, and it still does more than wait: it
re-checks who opened the pull request and merges exactly the commit that CI
tested, and only for patch and minor updates.

### Silent-abort conditions

`dependabot-auto-merge.yml`'s `resolve` step exits `0` (job reports as
succeeded, no PR action taken, nothing surfaced as an error) in any of these
cases — check these first if a green-CI Dependabot PR is sitting unmerged:

| Condition                              | What it means                                                                                                                                                                                    |
| -------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| No open PR found for the CI'd head SHA | `gh pr list --search "sha:<HEAD_SHA>"` returned nothing                                                                                                                                          |
| Head SHA no longer matches             | Force-push race — the PR moved after CI started                                                                                                                                                  |
| PR author isn't `dependabot[bot]`      | Should not normally reach this workflow, but re-checked defensively                                                                                                                              |
| PR base ref isn't `main`               | Guards against a Dependabot PR opened against a non-default base                                                                                                                                 |
| No `dependabot-semver-*` label present | `dependabot-metadata.yml` for this PR hasn't completed yet, wasn't triggered, or ran and exited cleanly leaving the PR unlabeled because `fetch-metadata` returned an unrecognized `update-type` |

Source: `.github/workflows/dependabot-auto-merge.yml`,
`.github/workflows/dependabot-metadata.yml`.

## CI CVE gate

The `security` job in `.github/workflows/ci.yml` runs on every push/PR to
`main` (subject to the repo-wide `paths-ignore` for `**.md`, `LICENSE`,
`.github/ISSUE_TEMPLATE/**`, `docs/**` — a docs-only change like this one
legitimately triggers no CI run at all).

**Backend:** `sbt generateSbom` produces a CycloneDX SBOM of the resolved
compile-scope classpath. A positive-control check refuses to trust an
SBOM with zero components as "clean." `osv-scanner` (v2.5.1, keyless, queries
osv.dev live) scans it against `backend/osv-scanner.toml`. A `jq` filter then
enforces **CVSS >= 7**, using osv-scanner's own resolved `max_severity` score
where present, and falling back to `database_specific.severity` in
`{HIGH, CRITICAL}` when `max_severity` is absent. `[[IgnoredVulns]]`-suppressed
findings are already stripped from the JSON by osv-scanner itself before this
filter runs, so a suppression fully removes an entry from the gate, not just
from the visible failure count.

**Frontend:** `audit-ci` wraps `npm audit` for the root, `frontend/` and
`helio-mcp/` lockfiles. All three are configured `"moderate": true`:
`.audit-ci.jsonc` (HEL-1364), `frontend/.audit-ci.jsonc` (HEL-1320) and
`helio-mcp/.audit-ci.jsonc` (HEL-1204). Accepted advisories are in each file's
`allowlist`, path-scoped, each with its ticket and reason.

The audit reads the locked versions, not `overrides`. Whether each lock file
follows its `package.json` is checked by `npm run check:npm-lock` in the
`hygiene` job. It relies on the npm version CI installs with: npm 11 does not
report an ignored override.

Source: `.github/workflows/ci.yml` (`security` job), `backend/osv-scanner.toml`,
`.audit-ci.jsonc`, `frontend/.audit-ci.jsonc`, `helio-mcp/.audit-ci.jsonc`.

## Suppression / allowlist process

**Backend** — `backend/osv-scanner.toml`, `[[IgnoredVulns]]` entries. Currently
5 entries, each carrying a `reason` string with the ticket, the technical
justification, and a `Review by 2026-11-26` date, plus (as of HEL-839) an
`ignoreUntil = 2026-11-26` field. **This expiry is CI-enforced, not prose
only:** `osv-scanner` (v2.5.1) natively honors `ignoreUntil` — once that date
arrives the entry stops suppressing and the advisory is reported again, which
(given the `security` job's CVSS >= 7 gate) fails the build until a human
acts. Verified empirically against the pinned v2.5.1 binary — see
`openspec/changes/enforce-cve-suppression-expiry/osv-ignoreuntil-verification.md`
for the red/green transcripts. **Boundary day, confirmed empirically (not
assumed): the suppression stops applying ON `ignoreUntil` itself** — i.e. the
`security` job goes red starting **2026-11-26**, not the day after.

**Expiry-day runbook:** when the gate goes red on expiry, re-check upstream
for a fix first. If one exists, take it and delete the suppression. If not,
extend `ignoreUntil` with a fresh, dated `reason` justification — do not
delete the entry outright when the CVE is still unfixable, and do not extend
the date without writing a new justification, since deleting silently loses
the historical justification trail this file exists to preserve.

**Unknown/misspelled config keys:** confirmed (HEL-839) that `osv-scanner`
v2.5.1 does **not** silently accept an unknown or misspelled key (e.g. a typo
of `ignoreUntil` itself, such as `ignoreUntill`) — it refuses to parse the
config at all and exits 127. CI's scan step already hard-fails on any exit
code >= 127, so a future typo fails closed (loud CI break) rather than open
(silent permanent suppression).

**Frontend** — the `allowlist` array in `.audit-ci.jsonc`,
`frontend/.audit-ci.jsonc` or `helio-mcp/.audit-ci.jsonc`. Accepted advisories
are listed there, each with its ticket and reason. The same manual-convention
caveat still applies here: any future entry should carry an inline comment with
the ticket and a review-by date, but `audit-ci` does not enforce expiry — this
frontend gap is unchanged by HEL-839, which only addressed the backend.

Never add a suppression without a real, written justification — a false-clean
gate is worse than no gate.

## SLA

**Scope:** this SLA covers **Dependabot alerts and CI `security`-job
findings** — i.e. the population this doc's CI gate and weekly Dependabot runs
surface internally. It does **not** redefine or override
[`SECURITY.md`](../SECURITY.md)'s existing SLA for **externally reported
vulnerabilities** (48-hour acknowledgement, 7-day status update via
dev@helioapp.dev) — that governs a different population (outside reports) and
remains unchanged. If you're triaging an externally reported vulnerability,
follow `SECURITY.md`, not this section.

For a new high/critical Dependabot alert or a CI `security`-job failure: **3
business days** to either fix it or add a justified, dated suppression,
consistent with the weekly Dependabot cadence this repo runs on.

## Manual triage runbook

When a CI `security` job fails or a Dependabot alert needs attention outside
the normal PR flow:

1. **List open alerts:**
   ```bash
   gh api repos/:owner/:repo/dependabot/alerts --jq '.[] | select(.state == "open") | {number, severity: .security_advisory.severity, package: .dependency.package.name}'
   ```
2. **Determine direct vs. transitive.**
   - `npm`: check `package.json` — if the vulnerable package isn't a direct
     dependency, it's transitive. If a patched release is inside the range its
     parent asks for, `npm update <package>` is enough: add no override. Run it
     in the directory whose lock file holds the package (from the root,
     `npm --prefix frontend update <package>` or
     `npm --prefix helio-mcp update <package>`).
     If no patched release is inside that range, add an override to the
     top-level `overrides` field in `package.json` (root, `frontend/` or
     `helio-mcp/`) that pins the package to a patched version, and apply it as
     in step 3.
   - `sbt`: check `build.sbt` — if not a direct `libraryDependencies` entry,
     it's pulled in by another library. A version bump may not be possible
     without bumping the parent library; `backend/osv-scanner.toml` says how to
     record a suppression (it carries none today).
3. **Update the lock file after any `overrides`/version change.** An override
   does not change an entry that is already in the lock file, and `npm install`
   alone can leave it as it was. First delete the entries the override covers
   from `package-lock.json` (the keys under `packages` that end in
   `node_modules/<package>`), then run the lines for the directory you changed:
   ```bash
   npm install                        # root
   npm --prefix frontend install
   npm --prefix helio-mcp install
   npm run check:npm-lock             # every lock file follows its package.json
   ```
   Commit the updated `package-lock.json` alongside the `package.json` change.
4. **If genuinely unfixable**, add a suppression per the section above with a
   full written justification and review-by date — never a blanket or
   unexplained entry.
5. **Verify the gate is green before opening a PR.** Reproduce the same checks
   CI runs, locally:
   - Backend: `cd backend && sbt -batch generateSbom`, then
     `osv-scanner scan --sbom=target/sbom.cdx.json --config=osv-scanner.toml --format=json`.
     Note that CI additionally applies the CVSS >= 7 filter (see "CI CVE gate"
     above), so a raw osv-scanner finding below that threshold does not fail CI.
   - Frontend: `npx audit-ci --config .audit-ci.jsonc` at the repo root, and
     `cd frontend && npx audit-ci --config .audit-ci.jsonc`.
     A change to `backend/osv-scanner.toml`, `package.json`, or a lockfile is
     **not** covered by the `**.md` / `docs/**` `paths-ignore` above, so pushing
     it also triggers the real CI `security` job — that push is the final,
     authoritative confirmation the gate is green.

## `osv-scan.py` — archived evidence tool, not a CI gate

`openspec/changes/archive/2026-08-26-remediate-backend-dependency-cves/osv-scan.py`
was a one-off tool used to establish the HEL-452 baseline. It is **not wired
into any CI job, and its exit code is not consumed as a pass/fail signal by
anything.** **The script exits `0` no matter how many advisories it finds** —
`scan()`/`report()` only print results; nothing in `main()` sets a non-zero
status based on findings. That is the real reason it cannot serve as a gate.
Its two non-zero exits signal only that the _scan itself_ could not run, never
a finding: `raise SystemExit(2)` on a dependency-tree dump truncated by
terminal width, and an uncaught `FileNotFoundError` (exit 1) on an unreadable
input path. Do not reuse it in place of the `security` job's osv-scanner step
above, and do not assume a clean run of it proves anything CI-gate-equivalent
— per its own docstring it also has two unguarded false-clean gaps (Maven
"relocated" coordinates that never appear in `sbt dependencyTree` output at
all, and letter-prefixed Maven versions like `v1-rev20240621-2.0.0` that its
coordinate regex silently drops).

## See also

- [`SECURITY.md`](../SECURITY.md) — externally reported vulnerability policy
  and SLA (separate from the internal SLA above)
- HEL-452 — backend CVE remediation that produced the current
  `backend/osv-scanner.toml` suppressions
- HEL-456 — shipped `.github/dependabot.yml` and both auto-merge workflows
- HEL-459 — shipped the CI `security` job (osv-scanner backend, audit-ci
  frontend)
