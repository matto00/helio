# What only GitHub can confirm, after the merge

`schema.txt` shows that the file fits the SchemaStore schema (which GitHub does
not publish itself), and `check:dependabot` shows that it fits our rules. Not
shown by either, and not runnable locally:

- GitHub accepts the file (Insights, Dependency graph, Dependabot shows no error).
- One `npm` block with `directories` opens one group PR across `/`, `/frontend`
  and `/helio-mcp`. Read from the docs and dependabot-core, not run.
- Both copies of `react-markdown` move in one `markdown` PR.
- `ignore` with `update-types` behaves as the docs say for each held package.
- The names `com.eatthepath:java-otp` and the other sbt names match the way
  Dependabot spells them. They are copied from the commit data of PR 1542.
- The old group PRs (1542, 1516, 1447, 1144, 1128) and PR 1539 close by
  themselves.
- What the `sbt-minor-patch` PR fails on. No `sbt` was run.
- `@dependabot recreate` on a group PR picks up a new `ignore` rule.
