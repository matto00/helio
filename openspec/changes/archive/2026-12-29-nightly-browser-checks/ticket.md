# HEL-2306: Run wide browser checks every night and before a release, and open a ticket when they fail

## Description

Owner decision, 2026-12-27 (plan: HEL-2304): the second theme and the extra screen sizes run every night and on the exact commit being released, not on every PR.

* Turn the weekly `e2e-slow.yml` run into a nightly one that also holds the copies HEL-2299 takes off the PRs. Skip a night when main hasn't changed.
* A red night opens a ticket by itself, or adds to the open one. It names the tests and the commits since the last green night. Today nobody is told: the workflow has no alert step.
* The release script refuses a commit without a green nightly result, and says how to start one. The owner can override it for an urgent fix.
* A test that fails and then passes on the same commit twice in 14 days opens a repair ticket. In December, 106 CI runs failed a browser job and then passed on a rerun. The repair must name the cause.

## Acceptance Criteria

**Done when** each part is shown working before the merge, with a planted failure where possible and a fake Linear server, and the nightly cost in runner minutes is written down. Creating tickets from CI needs a key: the owner sets it up, and no value appears in logs.

**Checked after the merge** (owner decision, 2026-12-28; not needed for merging the PR):

* the first night that starts by itself, and a night that is really skipped
* the first real Linear ticket, from a planted failure the owner agrees to first
* a release commit accepted because of a green nightly result
* a repair ticket from real CI history

Scope limits from the driver: no test removed, no change to what runs on a PR beyond what HEL-2299 already moved, no product code.

Driver facts: the GitHub secret `LINEAR_CI_API_KEY` exists and is used only inside the workflow. The real Linear is not touched before the merge.

origin_kind: followup
origin_ticket: HEL-2304
