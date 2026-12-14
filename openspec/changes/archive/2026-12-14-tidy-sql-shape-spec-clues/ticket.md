# HEL-2123: Tidy SqlConnectorConfigShapeSpec's host clue and message checks

## Description

Two test tidies from HEL-2102 (test-only):

1. A `val Left(msg) = ...` inside `withClue` throws a MatchError that loses the host clue when the result is not a `Left`. Match explicitly so the failure names the host.
2. The execute and testConnection cases check their messages together, so one wrong message hides the other. Split them so each fails on its own.

## Acceptance criteria

* A failing case names its host.
* Each message check fails alone under a mutation of that message.

## Driver notes

- Read HEL-2102's archived change first (`openspec/changes/archive/2026-12-13-sql-config-shape-spec-loopback/`).
- Red first is a mutation proof (test-only change): show the CURRENT spec's failure loses the host (force a non-Left) and that one wrong message hides the other; after the change each mutation fails alone and names the host. Commit before/after runs as `.txt`.
- No production code change; the spec must never resolve a public address (HEL-2102).
