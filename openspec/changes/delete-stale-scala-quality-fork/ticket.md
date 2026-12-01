# HEL-1920: Delete the unused stale fork backend/scripts/check-scala-quality.mjs

## Description

origin_kind: followup
origin_ticket: HEL-1896

There are two copies of the Scala code-quality check. Only `scripts/check-scala-quality.mjs` runs: the pre-commit
hook and CI call `npm run check:scala-quality`, which `package.json` maps to the root copy.
`backend/scripts/check-scala-quality.mjs` is a stale fork: there is no `backend/package.json`, nothing in the tree
references it, and it was last changed by HEL-851. HEL-1896 updated only the live copy.

Delete the stale fork so nobody edits the wrong file.

## Acceptance criteria

* `backend/scripts/check-scala-quality.mjs` is removed, with any helper only it uses.
* A tree-wide search shows no remaining reference; the hook and CI still run the root check.

## Driver additions (lane brief)

* Record the tree-wide search and its zero hits; note any hits in archived openspec/notes history and say why they
  are left.
* Record a run of `npm run check:scala-quality` passing, and a demonstration that it still catches a planted
  violation (never committed).
* Verify the claim that nothing references the fork before deleting. Prior evidence:
  `.concertino/runs/HEL-1896/evidence/premise-validation.md`.

## Agent notes

* Found and verified by the HEL-1896 lane. Filed overnight by the driver; on the owner's morning pruning list.
