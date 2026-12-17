## Skeptic Report — final gate (round 4, skeptic-final-4.md)

Reviewed head: `e84f2b74ff0b855015f5644fe6774962d000179e`. `origin/main` is still `6b17fc47f`, which the branch already contains.

Scope, set by the coordinator: the edits since the last final gate, `git diff e94e1d2ef HEAD`. The acceptance criteria and the
UI were judged in `skeptic-final-3.md` at `e94e1d2ef` and were not judged again here.

### What I verified

**1. Both change requests are met**

- `.claude/skills/helio-api-contract/SKILL.md:57` now names `frontend/src/hosting/tokenPages.json`. The file exists and holds a
  `/reset-password` entry. That sentence is the only change on the line.
- `frontend/src/hosting/hostingHeaders.test.ts` now has `/reset-passwords` and `/reset-password/extra` in the "still answers %s
  with the app shell" list. The five older cases are unchanged.

**2. The new cases fail when the pattern is widened**

I changed the `/reset-password` `denylistPattern` to `^/reset-password` and ran the hosting, landing and pwaConfig tests.

| Pattern | Result |
| --- | --- |
| As committed | 163 passed |
| Widened | 2 failed, 161 passed; the two failures are exactly the new cases |
| Restored | 163 passed |

After the restore, the sha256 of `tokenPages.json` equals the original (`cb786842...`) and `git diff HEAD` is empty. This agrees
with `evidence/cycle7-denylist-mutation.txt`.

**3. The rest of the diff is wording, reports and evidence**

- `docs/deployment.md:376`: the five pages it lists are the five entries of `tokenPages.json`.
- `docs/deployment.md:401`: the post-deploy check now includes `/reset-password`. `firebase.json` has a `no-referrer` block for
  it, placed after the global block, so `no-referrer` is the expected answer.
- Archived `tasks.md` 2.4: it now says HEL-1859's list is merged, which is true.
- The other files are `evaluation-7.md`, `skeptic-final-3.md` and the mutation evidence.

**4. No reference to anything the merge removed**

- The merge deleted two files, `noReferrerPages.ts` and its test. It also removed `NO_REFERRER_PAGES`, `NO_REFERRER_PATHS` and
  the `source` form of the two `firebase.json` blocks.
- I searched for these in docs, openspec, skills, schemas, fixtures, e2e, the frontend and backend sources, and the READMEs. The
  only hits are reports and red evidence in this archived change, which describe the past correctly.
- I also read the `no-referrer` statements in the living docs, specs and READMEs. Every list of token pages includes password reset.

**5. Nothing that can change runtime behaviour moved**

The commit touches seven files: one skill, one doc, one test and four files in the archived change.

**Checks at this head:** lint, typecheck, Prettier, and the check scripts for schemas, openspec, spec structure, Scala quality,
migration versions, tokens, credential leak, API URL guard, repo integrity, jest shards, pre-commit parity, e2e types and the
other e2e guards all exit 0. `check:hosting-headers` and `check:landing-build` also exit 0, against the `frontend/dist` already
in the worktree. As instructed, I ran no backend, server or e2e tests. I did not run the full frontend suite.

### Verdict: CONFIRM

### Non-blocking notes

- `SKILL.md:57` says "the page list is the one entry in `tokenPages.json`". It reads as if the list has one entry; "its entry is
  in `tokenPages.json`" is clearer. Also in `evaluation-8.md`.
