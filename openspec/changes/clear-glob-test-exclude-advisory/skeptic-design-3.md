## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD af2a9bbeaa4202f63c9ce7df8748910acccf4d63. After `git fetch origin main`, origin/main is the same SHA,
so the base has not moved since round 2. The change dir is untracked, and nothing else in the worktree has changed.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/clear-glob-test-exclude-advisory/hel-1986`.
  I read the lane constraints and followed them. I opened no .env file.
- **Round 2's simulation is still valid for this base.** I checked its inputs myself rather than relying on its narrative:
  - `cmp` shows `skeptic-r2/base-root/package-lock.json` is byte-identical to the worktree's `package-lock.json`.
  - `cmp` shows `skeptic-r2/base-frontend/package-lock.json` is byte-identical to `frontend/package-lock.json`.
  - `diff` of the worktree `package.json` and `frontend/package.json` against the simulated copies shows one
    difference only: the added `"test-exclude": {".": "^7.0.2", "glob": "^14.0.6", "minimatch": "^11.0.8"}`. That
    is exactly Decision 1.
- **The diff method is sound.** `skeptic-r2/diff.jq` compares each `packages` entry as a whole (`tojson` of the
  full entry), not just its `version`. Any change to an entry's metadata, dependencies or integrity would therefore
  show up in the diff.
  - I re-diffed the lockfiles minus `packages` (`jq -S 'del(.packages)'`). Both root and frontend are identical,
    so nothing outside `packages` changes.
- **Decision 2's exact list matches the simulated `packages` diff, entry for entry.**
  - Root (`skeptic-r2/root-lockdiff.txt`):
    - `""` with `[meta: license]` (the ISC -> GPL-3.0-only sync)
    - fs.realpath, inflight, once, path-is-absolute, wrappy removed
    - test-exclude 6.0.0 -> 7.0.2
    - nested glob 7.2.3 removed
    - nested minimatch 11.0.8 added
    - nested brace-expansion 5.0.13 added
    - The design lists all ten, and nothing more.
  - Frontend (`skeptic-r2/frontend-lockdiff.txt`):
    - concat-map, fs.realpath, inflight, once, path-is-absolute, wrappy removed
    - test-exclude 6.0.0 -> 7.0.2
    - nested balanced-match 1.0.2, brace-expansion 1.1.22, glob 7.2.3, minimatch 3.1.5 removed
    - The design lists all eleven, and nothing more.
- **Round 2 CR1 is resolved.** The root license sync is now named in Decision 2, with its cause (HEL-1960) and an
  explicit "expected, not a stop". tasks.md 1.5 references "incl. the root `license` sync".
- **Round 2 CR2 is resolved.** The open-ended "..." list is replaced by exact per-lockfile lists, including
  `concat-map` and the nested `balanced-match`. The stop rule covers both `packages` entries outside the list and
  any change outside `packages`. It cannot be read two ways.
- **Round 2's non-blocking note is addressed.** Decision 2 now states that `--before=2026-11-13` is deliberately
  stricter than two weeks, because a later cutoff would admit minimatch 11.0.9. It says "Do not correct it."
- **Checks from round 2 that I did not redo:**
  - Advisories, release dates and compatibility between test-exclude 7.0.2 and glob 14 / minimatch 11 were
    evidence-backed in round 2. Nothing in rounds 2-3 changed the versions involved, and the base is the same.
  - The red/green audit transcripts are in `skeptic-r2/audit-*.txt`.
  - I did not re-run the network-dependent checks, because neither the inputs nor the base have changed.
- **Coverage and scope:**
  - Every ticket AC is covered by a task: audits (2.3), the fix option (1.3/1.4), coverage (2.1/2.2), and the
    HEL-1910 record (2.5, which feeds the PR body).
  - There are no placeholders or TODOs.
  - The tasks agree with the design: 1.5 compares against Decision 2's list, and 1.6 / 2.1 match Decision 4.

### Verdict: CONFIRM

### Non-blocking notes

- The proposal's "Expected movement" summary does not mention the root license sync. It also says test-exclude's
  minimatch moves 3.1.5 -> 11.0.8, which in frontend actually dedupes to the hoisted copy. design.md Decision 2 is the
  binding list and is correct, so the executor should follow design.md.
- Decision 2 leads into the list with two near-duplicate sentences ("Expected `packages` changes ..." and then "Exact
  expected change set ..."). The wording is redundant but the meaning is unambiguous.
