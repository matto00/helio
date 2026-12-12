# HEL-2077: Show shared pipelines and sources in grantees' folder lists

## Description

Found while delivering HEL-2035 (folders for sources, pipelines and connectors). This gap was already there before that change.

When a pipeline or source is shared with someone, it does not appear on their Pipelines or Sources list pages, or in the side lists. Folders let a grantee file a shared item, but today the only way to do that is through the API.

## Acceptance criteria

- A grantee sees the pipelines and sources shared with them on the list pages and in the side lists, marked as shared. They can move those items into their own folders with Move to and with drag.
- Filing a shared item affects only the grantee's own folders. The owner's folders and the item itself do not change.
- Access is re-checked on every request. Once a grant is revoked, the item disappears from the grantee's lists. Prove this on a harness that enforces RLS, not only in dev.
- Schema and seam fixtures are updated in the same change.

## Folded-in scope (owner ruling, follow-up triage HEL-2077-1797054576251-3c1208)

- The pipeline list's "Shared" pill cannot drift from the dashboard Shared badges: it is either covered by the existing badge-parity test or rendered with one shared pill class, and the seam spec's doc comment names the client test that actually reads the fixture.
- The shared-list seam fixture is generated from seeds whose root ids differ from their pipeline ids, so a client that confuses the two fails the seam test.
- The unused `fetchPipelines()` export is removed from the pipelines service.
- Out of this change, filed separately: HEL-2094 (palette/recents), HEL-2095 (deep-link side sheet), HEL-2096 (grantee schedule), HEL-2097 (390 px Move to picker).

## Premise ruling

Premise validation (`.concertino/runs/HEL-2077/evidence/premise-validation.md`) found that sources cannot be shared today: `data_sources` RLS is owner-only (V35), `resource_permissions` grants exist only for dashboards and pipelines, and there is no source share route or UI. Raised as a ticket-drift escalation; the owner answered **proceed-as-written** (chat, 2026-12-12T03:13:01Z). This change therefore also introduces a source-sharing model. Its access-model decisions (roles, what a grantee may read, run, edit or delete, and how a source grant relates to pipeline grants) are owner decisions, raised as escalations at design time; no credential field may ever reach a grantee on any route, MCP included.
