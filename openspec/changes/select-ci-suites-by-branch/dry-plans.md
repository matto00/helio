# Dry plans for real pull requests (task 5.3)

What `node scripts/ci-select.mjs plan` selects for the ten newest merged and all open pull requests on 2026-12-30, from
their branch names and file lists (GitHub's records, old names of renamed files included), with no label. Planned against
this branch's tree. None of these names carries a suite, so each runs frontend and backend; none runs the whole browser
suite.

| PR    | State  | Branch                                                  | Files | Kind | Selected                                                                                |
| ----- | ------ | ------------------------------------------------------- | ----: | ---- | --------------------------------------------------------------------------------------- |
| #1635 | merged | `bug/remember-held-back-stream/HEL-2333`                |    45 | both | hygiene, frontend, backend, prod_build, part (2 groups)                                 |
| #1634 | merged | `bug/fix-unstable-tests/HEL-2326`                       |    96 | both | hygiene, frontend, backend, prod_build, part (3 groups)                                 |
| #1633 | merged | `task/stop-hung-ci-checkout/HEL-2319`                   |    27 | both | hygiene, frontend, backend                                                              |
| #1632 | merged | `bug/connector-dialog-loose-ends/HEL-2323`              |    53 | both | hygiene, frontend, backend                                                              |
| #1631 | merged | `task/concertino-sync-settings`                         |     3 | both | hygiene, frontend, backend                                                              |
| #1630 | merged | `task/shared-run-event-stream/HEL-2276`                 |   205 | both | hygiene, frontend, backend, prod_build, part (6 groups)                                 |
| #1629 | merged | `bug/rest-webhook-preview-columns/HEL-2285`             |    31 | both | hygiene, frontend, backend                                                              |
| #1628 | merged | `feature/google-sheets-reconnect-disconnect/HEL-2293`   |    89 | both | hygiene, frontend, backend                                                              |
| #1627 | merged | `task/dependabot-ignore-security-updates/HEL-2311`      |    21 | both | hygiene, frontend, backend                                                              |
| #1626 | merged | `feature/nightly-browser-checks-alert/HEL-2306`         |   124 | both | hygiene, frontend, backend, prod_build, part (17 groups: it changed what the config loads) |
| #1636 | open   | `task/concertino-branch-rule-config`                    |     1 | both | hygiene, frontend, backend                                                              |
| #1624 | open   | `dependabot/sbt/backend/sbt-minor-patch-68c6a9278c`     |     1 | both | hygiene, frontend, backend                                                              |
| #1616 | open   | `dependabot/sbt/backend/org.scala-sbt-sbt-2.1.4`        |     1 | both | hygiene, frontend, backend                                                              |
