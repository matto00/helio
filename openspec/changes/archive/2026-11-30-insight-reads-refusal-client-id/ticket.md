# HEL-1895: Draft-save insight-reads 400 names a created Output by its server id instead of the draft's client id

## Description

The whole-draft pipeline save can refuse an insight Output's reads with a 400. When the Output is new in the draft, the message names it by the id the server assigned, not the client id the draft sent. The client cannot match that id to anything it shows, and it goes against HEL-1733 decision D9.

HEL-1542 fixed the same problem for lane refusals: they now use the key the client sent, and the notice shows step labels.

Follow-up of HEL-1542 (origin_kind: followup, origin_ticket: HEL-1542).

## Acceptance criteria

* The insight-reads refusal names a created Output by its draft client id, and an existing Output by its id.
* The client notice shows the Output's name, not an id.
* Backend and jest tests go red on main.

## Agent notes

The message comes from `DraftDiff.planOutputs`. For the pattern, see HEL-1542's `laneGate` / `requireLaneTargetsExist` change (PR #1285) and the client label mapping in `draftSaveRequest.ts`.

## Driver additions (binding)

* Backend and jest tests are failable by mutation; full spec files run.
* Visual check of the notice against the running app in both themes.
* Do not widen into HEL-1894 (missing period before "Your draft is still here."); `DraftDiff.scala` is already 443 lines, do not grow it.
