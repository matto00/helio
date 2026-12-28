# HEL-2295: CI: bundle Dependabot updates into fewer PRs

## Description

Owner decision, 2026-12-27. Dependabot PRs use about 16% of all runner minutes. Each one runs the full CI, and each merge makes every other open PR out of date.

**Done when**

* Patch and minor updates arrive in clearly fewer PRs per week, with the expected number stated and measured afterwards.
* Packages that must move together stay together, and major updates stay separate (`check:dependabot`, HEL-898).
* One bad update in a bundle can be found and left out without holding back the rest. The how-to says how.
* Security updates still arrive on their own and at once.
* The auto-merge workflow still merges only patch and minor updates with green CI.

Look at HEL-901 (the check accepts one group with everything in it) and HEL-1845 (auto-merge gives up when CI finishes first) at the same time.

origin_kind: followup
origin_ticket: HEL-2263

## Limits from the driver

- OWNER decision 2026-12-27: bundle Dependabot updates.
- HEL-901's assertion may be folded in. HEL-1845 is parked: read, not implemented.
- `.github/workflows/dependabot-auto-merge.yml` is not touched: no wider permissions, trust or merge rules.
- No new CI job; the check stays under 2 seconds. No action on any live Dependabot PR.
- "Measured afterwards" is handed over as an exact command and a date.
