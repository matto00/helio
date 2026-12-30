# Which tests CI runs (HEL-2334)

A pull request does not run every test. The **branch name** picks the suites, and the **changed files** can add more.
The first CI job, `select`, works this out. The other test jobs wait for it, and `ci-complete` (the one required check)
accepts exactly the jobs `select` left out.

The rules for choosing a name are in [`CONTRIBUTING.md`](../CONTRIBUTING.md) ("Branch names and test suites").

## The jobs for each branch name

| Branch                             | `hygiene` | `docs-checks` | `frontend`, `frontend-jest` | `backend-compile`, `backend`, `docker-image` | `e2e-part` | `e2e`, `e2e-prod-build` | `e2e-sweep` |
| ---------------------------------- | --------- | ------------- | --------------------------- | -------------------------------------------- | ---------- | ----------------------- | ----------- |
| `docs/...`                         | no        | yes           | no                          | no                                           | no         | no                      | no          |
| `<type>/frontend/...`              | yes       | no            | yes                         | if the files need it                         | if asked   | no (1)                  | no          |
| `<type>/backend/...`               | yes       | no            | if the files need it        | yes                                          | if asked   | no (1)                  | no          |
| no suite, Dependabot, stack, other | yes       | no            | yes                         | yes                                          | if asked   | no (1)                  | no          |
| `<type>/full-test/...`             | yes       | no            | yes                         | yes                                          | no         | yes                     | no          |
| `rc/<x.y.z>/...`                   | yes       | no            | yes                         | yes                                          | no         | yes                     | yes         |
| push to `main`                     | yes       | no            | yes, or reused              | `backend-compile` yes; the others or reused  | no         | no                      | no          |
| the night run (`e2e-slow.yml`)     | no        | no            | no                          | no                                           | no         | yes                     | yes (2)     |

1. `e2e-prod-build` also runs when the part holds a `@prod-build` test.
2. The night run's job for these tests is called `sweep`.

`<type>` is `feature`, `task` or `bug`. `select` and `security` run on every pull request and push. `main-caches` runs on
every push to `main`. A night run happens only when `main` has a commit that no night run has tested; see
[nightly browser checks](nightly-browser-checks.md).

`hygiene` holds the checks that read the whole repository (lint, formatting, schemas, OpenSpec, workflow checks and so
on). `docs-checks` holds the ones among them that read documentation files.

## Changed files can add a suite, never remove one

`scripts/ci-select/paths.mjs` is the map. In short:

| Changed file                                                                | Adds              |
| --------------------------------------------------------------------------- | ----------------- |
| `docs/`, `openspec/`, `*.md` in the repository root                         | nothing           |
| `backend/`, `Dockerfile`, `.dockerignore`                                   | backend           |
| `frontend/`, `e2e/`, `playwright*.config.ts`, `helio-mcp/` outside `src/`   | frontend          |
| `helio-mcp/src/`, and the files that the other side's tests read            | frontend, backend |
| `.github/`, `scripts/`, `schemas/`, `infra/`, root config, anything unknown | frontend, backend |

Two documentation pages are read by tests and count as code: `docs/user-reference-inventory.md` (backend) and
`docs/helio-mcp-npm.md` (frontend). A `.ts` or `.tsx` file under `docs/` or `backend/` selects both suites, because a
jest test lists every tracked TypeScript file. Both names of a renamed file count, and so does a deleted file.

A selftest (`npm run selftest:ci-select`) fails when a jest or Scala test names a file or folder of the other side that
the map does not know. It can't see a path that a test puts together from pieces.

## `docs/` branches

Only documentation may change: `docs/`, `openspec/` and root `*.md`, without the two pages above. Any other file makes
`select` red and is named in the message. `.claude/skills/` and `.claude/commands/` are not documentation.

## `full-test` branches

The pull request description needs this line, with a real reason:

```
Full-test reason: <which fault only the browser tests can catch>
```

An empty text, `<...>`, `none`, `n/a` and "to be safe" don't count. A line inside an HTML comment doesn't count.

A `full-test` ticket must **not** be put in a PR stack: the stack's branch names don't carry the suite, so CI would run
no browser test.

## Running part of the browser suite

Every browser test file belongs to one **area** (`e2e/areas.tsv`). A pull request without the full suite runs a part
when:

- it adds or changes a browser test: that file and the rest of its area run;
- it changes a helper in `e2e/support/`: the test files that use it run. Their areas run too when the helper defines
  tests itself, or when such a file mentions `@prod-build`;
- it changes something `playwright.config.ts` loads (the setup files, the local web fonts): every browser test runs;
- it carries the label `browser:<area>`: that area runs.

The part runs in the `e2e-part` job, in as few groups as its expected time needs. It fails when nothing matches.

A green part does not prove every test you touched:

- A test tagged `@nightly` runs only its usual cells there. The wide ones run at night and on an `rc/` pull request.
- A quarantined file (`testIgnore` in `playwright.config.ts`) is not run at all.
- `@prod-build` tests run in the `e2e-prod-build` job, not in `e2e-part`. A part made of nothing but files with such
  tests, or quarantined ones, fails: a label or an edit that reaches no other file has nothing for `e2e-part` to run.

**Labels are read when `select` runs.** Set the label when you open the pull request. A label added later starts nothing
by itself: use "Re-run all jobs", or push again. "Re-run failed jobs" does not read it again. The same is true for the
`Full-test reason:` line.

A `docs/` pull request can't have a `browser:` label.

**The labels must exist on GitHub** before one can be set: there is one per area. Create them once, after the change
that brought this in (HEL-2334) is merged:

```bash
for area in $(grep -v '^#' e2e/areas.tsv | cut -f2 | sort -u); do
  gh label create "browser:$area" --description "CI also runs the $area browser tests"
done
```

A new area in `e2e/areas.tsv` needs its label too: `gh label create "browser:<area>"`.

### Areas

| Area              | What it holds                                                      |
| ----------------- | ------------------------------------------------------------------ |
| `accounts`        | sign-in, registration, email, password, sessions, security headers |
| `appearance`      | themes, backgrounds, motion, density, text contrast                |
| `assistant`       | the assistant, ask, proposals                                      |
| `charts`          | charts and the Output editor's chart views                         |
| `contrast`        | the colour-contrast and focus guards                               |
| `dashboards`      | dashboard layout, tabs, panel groups, tables                       |
| `forms`           | form panels and compact counters                                   |
| `home`            | the Home page                                                      |
| `navigation`      | side rail, lists, folders, command palette                         |
| `overlays`        | dialogs, popovers, menus, confirmations                            |
| `phone`           | phone layouts, touch and pull to refresh                           |
| `pipeline-drafts` | the pipeline editor's drafts and live Output                       |
| `pipelines`       | the pipeline page, steps and runs                                  |
| `sharing`         | shared dashboards and pipelines, viewers                           |
| `sources`         | data sources, connectors, datasets                                 |

A new browser test file needs its row: `<file>`, a tab, `<area>`, sorted by file name. `npm run check:e2e-areas` checks
the whole list in the `frontend` job.

## Release candidates

An `rc/<x.y.z>/<ticket>` pull request runs everything, and must commit `docs/releases/v<x.y.z>.md`. It is what lets a
release be cut; see [releases](releases/README.md).

## A red `select`

`select` shows why in its log and as an annotation on the run. When it is red, the test jobs are skipped and
`ci-complete` is red too.

| The message says                        | What to do                                                                   |
| --------------------------------------- | ---------------------------------------------------------------------------- |
| unknown suite, or one part too many     | rename the branch to one of the forms listed, and open a new pull request    |
| these files are not documentation       | use a branch name other than `docs/`                                         |
| add a line `Full-test reason:`          | edit the description, then "Re-run all jobs"                                 |
| a spec file has no row                  | add the row to `e2e/areas.tsv`                                               |
| unknown area                            | fix the `browser:` label, then "Re-run all jobs"                             |
| no test uses it (a file under `e2e/`)   | import it, delete it, or add it to the list in `scripts/ci-select/areas.mjs` |
| release notes must be committed         | commit `docs/releases/v<x.y.z>.md`                                           |
| the pull request's record is unreadable | "Re-run all jobs"                                                            |

To see what a branch would run, without CI:

```bash
git diff --no-renames --name-only origin/main... > /tmp/files.txt
node scripts/ci-select.mjs plan --branch <branch name> --files /tmp/files.txt
```

`plan` needs no GitHub access. Add `--label browser:<area>` or `--body <file>` to try a label or a description.

When the plan has a part, this lists the tests Playwright would run for it, group by group. It starts no server and runs
no test. `<list>` is the JSON list after `part_files=`, `<n>` the number of groups:

```bash
E2E_PART_FILES='<list>' node scripts/e2e-shard.mjs plan <n>
```

## Cost

`node scripts/ci-pr-cost.mjs --since <date>` prints, for each kind of branch, the number of pull requests, the median
checks and runner minutes, and the reasons given for `full-test`.
