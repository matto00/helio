# HEL-1946: Wave 2 of the parent file-length cleanup epic: split scripts and e2e files over ~400 lines

## Description

Wave 2 of the parent file-length cleanup epic. Split every tracked file under `scripts/` and `e2e/`, including
`e2e/support/`, that is over the CONTRIBUTING.md ~400-line limit, with no behaviour change.

(The parent epic's identifier is deliberately not written in this change, the branch, commits or the PR: a PR title
naming it made Linear's GitHub integration close the epic and every sibling wave on merge.)

## Acceptance criteria

* Re-measure at start (54 files at 7b07fac3d: 7 in scripts and 47 in e2e). Record the before and after line counts
  in the PR.
* Split e2e specs by scenario group. Every test title is kept exactly, because C11's known-flake list and CI weighting
  match on title. The e2e shard weighting (`scripts/e2e-shard.mjs` and its weights) is updated so CI legs stay
  balanced.
* Script selftests still fail against their mutants. Every split script keeps its CLI and exit codes.
* Every e2e test that ran before still runs: the before and after Playwright `--list` output shows the same set of
  titles. CI is green.
* Fold in the file splits named in HEL-1849, and any other open split ticket for these files. (Driver ruling for this
  run: the orchestrator does not close or trim those tickets; it lists them in an escalation for the driver.)

## Agent notes

* Owner ruling 2026-12-02: area waves, one PR each. Structure only; no behaviour change.
* Premise validation (Setup): 54 files over 400 lines at both 7b07fac3d and 7ac718671; the actual split is 9 under
  `scripts/` (2 of them prod-captured JSON data fixtures) and 45 under `e2e/`. See design.md.
