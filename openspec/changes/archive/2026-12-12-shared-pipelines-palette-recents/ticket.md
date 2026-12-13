# HEL-2094: Decide whether the command palette and recent visits include shared pipelines

## Description

Found while delivering HEL-2077. HEL-2077 lists pipelines shared with you on the Pipelines page and in the side lists
(`GET /api/pipelines?include=shared`). The command palette and recent visits still show only pipelines you own, by
design.

This is a product call: should a grantee find shared pipelines in the palette and in recent visits?

## Acceptance

- The owner rules on the behaviour before any build.
- If shared pipelines are included, they carry the same "Shared" marker as the lists, and access is re-checked on
  every request. A revoked grant drops the pipeline from both places, including recent visits that were recorded
  before the revoke.

## Owner ruling (2026-12-12)

Relayed by the driver and recorded as a comment on HEL-2094: YES, include shared pipelines in BOTH the command palette
and recent visits, with the same "Shared" marker as the Pipelines page and side lists (HEL-2077), access re-checked on
every request, and a revoked grant dropping the pipeline from both places, including recent visits recorded before
the revoke.

## Driver requirements (claims to verify)

- Recent visits are stored client-side, so "dropped after revoke" means filtering against a fresh server read, never
  trusting the stored entry.
- Prove a pre-revoke visit disappears after the revoke, and that a viewer and an editor grantee both see the entry
  while granted.
- Opening a shared pipeline from either place lands on the same view the side list opens. No owner-only action
  (rename, delete, schedule write: HEL-1837) becomes reachable for a grantee from the palette.
- Red first; cover desktop and 390 px where the palette and recents exist, both themes for the marker.
