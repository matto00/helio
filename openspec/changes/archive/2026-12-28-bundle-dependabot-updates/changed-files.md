# Changed files

- `.github/dependabot.yml` — one npm block with a patch/minor bundle and the family groups; sbt and actions bundles; held majors and three failing minors in `ignore`
- `scripts/check-dependabot-groups.mjs` — new rule summary; `directories`; a listed directory without a `package.json` is reported
- `scripts/check-dependabot-groups/check.mjs` — families and coverage per directory; family-only rule (HEL-901)
- `scripts/check-dependabot-groups/rules.mjs` — new: known keys, security groups, update levels, one group per name, bundle coverage
- `scripts/check-dependabot-groups/matcher.mjs` — new: pattern matching with `exclude-patterns`; the first-match function is gone
- `scripts/check-dependabot-groups/declared.mjs` — `markdown` family for `/`; root `react-markdown` no longer independent
- `scripts/check-dependabot-groups/yaml.mjs` — a repeated key or a left-over line is an error
- `scripts/check-dependabot-groups.selftest.mjs` — 39 cases
- `scripts/check-dependabot-groups/selftest-fixtures.mjs` — new: fixtures and assertions, split out of the self-test
- `docs/dependency-management.md` — cadence, "When a bundle is red", held majors and minors, "Measuring it"
