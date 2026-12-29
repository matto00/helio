### Check and configuration

- [x] 1.1 Self-test first: a `typescript` rule with `versions` fails, a rule with `versions` beside `update-types` fails, a block with `allow` fails; the old passing case becomes a level rule only. Update the case count
- [x] 1.2 Save the red run of the self-test against the old check as `evidence/red-selftest.txt` (runner output, not retyped)
- [x] 1.3 `rules.mjs`: remove `VERSIONS_RULES` and its exception, reject `allow`; correct the header comment of `check-dependabot-groups.mjs`
- [x] 1.4 Save the run of the new check on the still old `.github/dependabot.yml` as `evidence/red-old-config.txt`: it names all five rules
- [x] 1.5 `.github/dependabot.yml`: the five rules as in design decisions 1 and 2, with short comments (why held, ticket, and for `react-grid-layout` why minor too); correct the "unreleased" sentence and the header lines on `ignore`

### Docs

- [x] 2.1 `docs/dependency-management.md`: held table, the "older rules" sentence, one sentence on what a security fix in a held version does

### Tests

- [x] 3.1 `npm run check:dependabot` and `check:dependabot:selftest` pass; output saved as `evidence/green.txt`
- [x] 3.2 Isolation evidence for each changed hook script through `scripts/concertino/test-gate-in-isolation.sh`
- [x] 3.3 Commit with the hooks on
