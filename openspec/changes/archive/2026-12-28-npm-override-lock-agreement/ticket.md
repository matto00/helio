# HEL-2314: npm update bundles fail at install: the root brace-expansion override doesn't match the lock file

## Description

The first bundled npm PR (#1615) fails 24 checks, at least the first one in `npm ci`: "lock file's brace-expansion@1.1.22 does not satisfy brace-expansion@2.1.8".

The root `package.json` has the override `minimatch@3.1.5` -> `brace-expansion ^2.1.4`. The root lock file holds `brace-expansion` 1.1.22 under `minimatch`, on main too. Main still installs, but the PR's updated lock file does not. If so, every weekly npm bundle will fail until this is fixed, and no patch or minor update for the root, frontend or helio-mcp gets in.

## Done when

- The cause is confirmed by reproducing the failed install, not taken from this ticket.
- The override and the lock file agree on main. The override is removed if nothing needs it any more; otherwise it takes effect. The advisory it was added for stays cleared, and the security check passes.
- A check fails when an override and a lock file disagree, if that can be done cheaply.
- The npm bundle installs. If Dependabot itself can't write a correct lock file here, `docs/dependency-management.md` says what to do.

origin_kind: followup
origin_ticket: HEL-2295
