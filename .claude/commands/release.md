---
description: Release from a release ticket - the rc/ pull request, the owner's go-ahead, the tag and the production check.
---

Release for `$ARGUMENTS`: a release ticket and a `major.minor`, e.g. `HEL-2400 0.11`.

Without a release ticket, ask for one and point at the ticket template in `docs/releases/README.md`. Do not invent a
ticket id.

Follow the checklist in `docs/releases/README.md` step by step, and tick it off on the ticket:

1. Work out the version.
2. Open the pull request from `rc/<x.y.z>/<ticket>` with `docs/releases/v<x.y.z>.md` (title and prose for users).
3. Get every check green.
4. Merge `main` into it right before merging, wait for green, merge.
5. Ask the user for the go-ahead. Pushing the tag deploys to production.
6. Run `DRY_RUN=1 scripts/release/cut-release.sh <major.minor>` and show the user its full output, then run it without
   `DRY_RUN`.
7. Check production and run `scripts/release/audit-releases.sh <major.minor>`.

The script prompts for confirmation itself. Do not answer the prompt on the user's behalf.

`SKIP_RC_CHECK="<reason>"` is the override for an urgent fix: never set it unless the user asks for it.

If the changelog looks wrong, abort and investigate rather than editing notes after the fact: a published Release's
notes and its tag should agree.

## Never tag by hand

Do NOT run `git tag` / `git push origin <tag>` directly to cut a release, not even for a hotfix, a diagnostic build, or
"just one quick one" during an incident. Pushing a tag deploys, so a hand-rolled tag _looks_ like it worked while
silently skipping the two bookkeeping steps the script performs: fast-forwarding `release/vM.m` to the released commit,
and publishing the GitHub Release. Eight of the twelve `v0.7.*` tags have no Release for this reason.

A successful deploy is not evidence that a release was cut correctly. The audit is.
