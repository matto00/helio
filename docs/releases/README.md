# Releases

Every release has its own Linear ticket. Only a commit that passed **every** test is released: the merge of an
`rc/<x.y.z>/<ticket>` pull request. `scripts/release/cut-release.sh` checks that and refuses anything else.

Start with `/release HEL-N <major.minor>`, or follow the checklist below by hand.

The files in this folder, `v<x.y.z>.md`, are the release notes. The first line is the title; the rest is prose for users:
what changed for them. The script puts it above the generated list of commits.

## Ticket template

Title: `Release v<x.y.z>`

```markdown
Release v<x.y.z> from `main`.

- [ ] Work out the version: the next patch of `v<major.minor>`, or `.0` for a new minor
- [ ] Open the pull request from `rc/<x.y.z>/HEL-N` with `docs/releases/v<x.y.z>.md`
- [ ] Every check green (fix what fails, in the same pull request)
- [ ] Merge `main` into it right before merging, and wait for green again
- [ ] Merge
- [ ] Owner's go-ahead
- [ ] Cut the version
- [ ] Check production
```

## Checklist

1. **Version.** `git fetch --tags`, then `git tag -l 'v<major.minor>.*' --sort=-v:refname | head -1`. The next release is
   one patch higher; a new minor starts at `.0`.
2. **Open the pull request** from `rc/<x.y.z>/HEL-N` (the release ticket), starting from the newest `main`. It adds
   `docs/releases/v<x.y.z>.md`. CI fails without that file.
3. **Get every check green.** It runs everything, the whole browser suite and the nightly copies included. Fixes for what
   fails go into the same pull request.
4. **Merge `main` into the branch right before merging**, and wait for green again. The release is refused if anything
   was merged between the last run and the merge.
5. **Merge.** Don't merge anything else into `main` until the version is cut.
6. **Get the owner's go-ahead.** Pushing the tag deploys to production.
7. **Cut.** From an up-to-date checkout with `npm ci` done:

   ```bash
   DRY_RUN=1 scripts/release/cut-release.sh <major.minor>   # shows the plan and the check's answer
   scripts/release/cut-release.sh <major.minor>             # asks before it pushes
   ```

8. **Check production.** Watch the two deploy workflows the tag started, then open the app, sign in and check what the
   notes say changed. Then run `scripts/release/audit-releases.sh <major.minor>`.

## When the script refuses

It says why. The common case: something else was merged after the `rc/` pull request, so the newest commit of `main` was
not tested as a whole. Open a new `rc/` pull request (same version, a new or the same ticket).

For an urgent fix only:

```bash
SKIP_RC_CHECK="<reason>" scripts/release/cut-release.sh <major.minor>
```

It prints what was missing and the reason.

## Never tag by hand

Do **not** run `git tag` or `git push origin <tag>` to cut a release, not even for a hotfix or during an incident.
Pushing a tag deploys, so a hand-made tag looks like it worked while it skips two steps of the script: moving
`release/vM.m` to the released commit, and publishing the GitHub Release. Eight `v0.7.*` tags have no Release for this
reason.

For notes other than the committed file (an incident fix, say), pass them in; that is no reason to go around the script:

```bash
RELEASE_HEADLINE="v0.8.1 - loud startup failures

Backend startup exceptions now stop the process with a stack trace." scripts/release/cut-release.sh 0.8
```

`scripts/release/audit-releases.sh [major.minor]` checks that every `vM.m.p` tag has a GitHub Release and that every
`release/vM.m` branch is at its newest tag. It only reads, and exits non-zero on a difference.
