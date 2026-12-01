# HEL-1921: Test joinUrl's doubled-slash handling in the REST request composer

## Description

origin_kind: followup
origin_ticket: HEL-1903

Nothing tests how `joinUrl` (now in `RestRequestComposer`, after HEL-1903) joins a base URL ending in `/` to a path
starting with `/`. In the HEL-1903 evaluation, a mutation that dropped `.stripPrefix("/")` survived every REST spec. A
regression would send requests to `//path` unnoticed.

## Acceptance criteria

* Unit tests cover the base with and without a trailing `/` and the path with and without a leading `/`, plus an empty
  path.
* The `.stripPrefix("/")` mutation turns them red.

## Driver additions (from the dispatch brief)

* The mutation red run is recorded and committed as `.txt` evidence before (or with) the test; the mutation itself is
  never committed. If the pre-commit hook refuses a red commit, keep it as evidence and say so in the PR.
* Test-only. If `joinUrl` is found to produce a wrong URL for any case, that is a behaviour change: escalate, do not fix.
* Add a NEW spec file; do not edit an existing REST spec (in-flight HEL-1901 touches REST pagination/driver code).

## Agent notes

* HEL-1903 evidence: `.concertino/runs/HEL-1903/evidence/`, archive
  `openspec/changes/archive/2026-12-01-split-rest-request-composer/`.
