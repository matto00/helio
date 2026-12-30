# Split of the former `frontend` job (design D4, task 2.1)

Rule: `frontend` keeps a step only when what it reads is frontend, helio-mcp, e2e or `scripts/` files (and the npm
manifests those need). Anything that reads backend, schema, infra, `.github`, `.husky`, OpenSpec or the whole repository,
and anything in doubt, is in `hygiene`. Decided from what each step's script opens, not from its name.

All three jobs check out, set up Node 22 and run `npm ci`; `hygiene` and `frontend` also install `frontend/` and
`helio-mcp/`.

| Step | Job | Reads |
| --- | --- | --- |
| `lint` | hygiene | every JS/TS file, `backend/scripts/*.mjs` included |
| `typecheck`, `check:e2e-types`, `check:helio-mcp-types` | frontend | frontend, e2e, scripts, helio-mcp (asserted by `type-check-coverage.test.js`) |
| `check:helio-mcp-pack[:selftest]` | frontend | helio-mcp |
| `check:eslint-ts-rules[:selftest]` | frontend | root ESLint config; probe paths under frontend, e2e, helio-mcp |
| `check:api-url-guard[:selftest]` | frontend | frontend/src |
| `check:tokens[:selftest]` | frontend | frontend/src |
| `check:state-contrast:selftest` | frontend | e2e/support |
| `check:e2e-slow-results:selftest` | frontend | scripts |
| `check:e2e-prod-build-projects[:selftest]` | frontend | Playwright config, e2e |
| `check:e2e-evidence-paths[:selftest]` | frontend | e2e |
| `check:e2e-user-cleanup[:selftest]`, `check:e2e-user-cleanup-core:selftest` | frontend | e2e |
| `check:e2e-guard-boot-wait[:selftest]` | frontend | e2e |
| `check:prune-orphan-conversations:selftest` | frontend | scripts |
| `check:e2e-areas` (new) | frontend | e2e |
| main-result reuse probe (PR only) | frontend | GitHub records (design: stays) |
| `check:landing-build:selftest`, `check:hosting-headers:selftest`, frontend `build`, `check:landing-build`, `check:hosting-headers` | frontend | frontend and its build output |
| `check:workflow-tag-namespaces[:selftest]` | hygiene | `.github/workflows` |
| `check:node-root-encoding[:selftest][:ts]` | hygiene | backend, frontend, helio-mcp |
| `format:check` | hygiene, docs-checks | the whole repository |
| `check:dependabot[:selftest]` | hygiene | `.github`, `.husky`, npm manifests |
| `check:npm-lock[:selftest]` | hygiene | root and package lock files (in doubt) |
| `check:cloud-run-cpu[:selftest]` | hygiene | Dockerfile, infra, `.github` |
| `check:deploy-env-no-emails[:selftest]` | hygiene | infra, `.github` |
| `check:no-e2e-test-hooks-in-deploy[:selftest]` | hygiene | Dockerfiles, infra, `.github` |
| `check:ci-sbt-guard[:selftest]` | hygiene | `.github`, scripts |
| `selftest:ci-sbt-selftest-needed`, `selftest:precommit-scope` | hygiene | ci.yml, `.husky` |
| `check:no-credential-leak` | hygiene, docs-checks | backend, frontend, docs, openspec and more |
| `check:no-credential-leak:selftest` | hygiene | the same roots |
| `check:e2e-shard:selftest` | hygiene | scripts, e2e, ci.yml (leg count) |
| `check:test-rules` | hygiene, docs-checks | every test file, backend included; CONTRIBUTING.md |
| `check:test-rules:selftest` | hygiene | scripts |
| install OpenSpec CLI, `check:openspec-version`, `check:openspec` | hygiene, docs-checks | openspec |
| `check:openspec:selftest` | hygiene | its own fixtures (reads no documentation) |
| `check:spec-structure` | hygiene, docs-checks | openspec/specs |
| `check:repo-integrity` | hygiene | git config of the repository |
| `check:scala-quality` | hygiene | backend |
| `check:test-temp-dir-hygiene[:selftest]` | hygiene | backend tests |
| `selftest:dev-data` | hygiene | backend migrations |
| `check:schemas[:selftest]` | hygiene | schemas, backend protocols |
| `check:precommit-ci-parity[:selftest]` | hygiene | `.husky`, ci.yml |
| `check:ci-complete-needs:selftest` | hygiene | ci.yml |
| `check:migration-versions[:selftest]` | hygiene | backend migrations |
| `selftest:ci-backend-cache-key`, `selftest:cache-janitor` | hygiene | scripts, backend paths (in doubt) |
| `selftest:ci-main-reuse`, `selftest:nightly` | hygiene | workflows |
| `selftest:ci-select` (new) | hygiene | every jest and Scala test, workflows |
| `check:ci-checkout-stall` | hygiene | workflows |
| `selftest:ci-prune-sbt-cas`, `ci-backend-compiled`, `ci-e2e-compile-cache`, `e2e-backend-lane`, `e2e-apt-deps` | hygiene | scripts, workflows, backend paths (in doubt) |
| `selftest:docker-install-sbt`, `docker-sbt-update`, `docker-prepull-base-images` | hygiene | Dockerfile |
| `check:dependabot-auto-merge:selftest` | hygiene | `.github` |
| `check:jest-shards[:selftest]` | hygiene | ci.yml, every jest suite list |

The e2e selftests in `frontend` also run on a change to `.github/` or `scripts/`, since both select the frontend suite.
