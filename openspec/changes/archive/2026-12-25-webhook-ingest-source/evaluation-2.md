## Evaluation Report — EVAL_CYCLES=1 (evaluation-2.md)

Reviewed `62be8622650ddb616d583a0f57eb9cc35e72f760` against live base `a1e7600e23901df9bb149ad96937c10c231d97c7`. New since
evaluation-1: a merge of HEL-2256 and one fix commit.

### Phase 1: Spec Review — PASS
Issues: none. Both change requests of evaluation-1 are resolved, and the bounds requirement now holds on the real server.

**Change request 1 (one large chunk).** Same probe as last time, real server, Node `http.request`, no declared length:

| Body | Sent as | Before | Now |
| --- | --- | --- | --- |
| 1.5 MiB | one chunk | 400 | 200 |
| 1.5 MiB | 64 KiB chunks | 200 | 200 |
| 3 MiB | one chunk | 400 | 413 |
| 3 MiB | 64 KiB chunks | 413 | 413 |

A declared 1.5 MiB is `200` and a declared 3 MiB is `413`, as before. `WebhookIngestChunkSpec` runs on a bound server and covers
the exact limit, one byte over it, and a wrong token (`401`). Its red run is committed and failed for the right reason.

**Change request 2 (header).** The name is no longer cut at 430, 390 or 320 px for any of the ten kinds.

### Phase 2: Code Review — PASS
Gates, all run by me on this commit:

| Gate | Result |
| --- | --- |
| `lint`, `format:check`, `typecheck`, `check:schemas`, `check:openspec`, `check:scala-quality`, frontend build | exit 0 |
| `npm test` (2 workers) | 1,425 + 13,823 passed |
| Backend, every package, in ten `testOnly` shards | all exit 0, 0 failed |
| e2e `hel604`, `hel2181`, `hel2216`, `hel2010-source-warning-spacing`, `hel2034-add-source-spacing` | 21 passed |

Backend shards: 1,333, 2,475, 2,874, 1,031, 684, 1,692, 1,214, 1,044, 2,643 and 365 passed. The first shard's `*Webhook*` pattern also
matches specs that later shards ran, so the sum (15,355) counts those twice. No package was left out. I ran `testOnly` by
package, not the single `testFull` command.

**What the 2,049 KiB chunk limit lets an unauthenticated connection hold.** 60 connections each sent an unfinished body; live
heap was read after a forced GC, with about 110 MiB in use before each round:

| Route, no valid credential | Extra heap held | Per connection | Connections |
| --- | --- | --- | --- |
| Webhook, wrong token, one 2 MiB chunk | none measurable | 0 | all closed by the server within 3 s |
| Sign-in, one 2 MiB chunk (needs the new limit) | 128 MiB | 2.1 MiB | stayed open |
| Sign-in, 7 MiB in 64 KiB chunks (possible before this change) | 434 MiB | 7.2 MiB | stayed open |

So the webhook route itself holds nothing without a token. On a public route that reads a body, one connection could already
hold over three times more through small chunks, so the worst case is not raised. The remaining cost is on routes with a small
body limit, where one chunk can now hold 2 MiB instead of 1 MiB. I accept that.

Issues: none blocking.

### Phase 3: UI Review — PASS
I measured the header of all ten kinds at 1440, 1100, 768, 520, 431, 430, 390 and 320 px, with the new rule and with it removed:
- **Above 430 px** the geometry of the name, chips and buttons is identical, so desktop is unchanged.
- **At 390 and 320 px** there is no sideways scroll and nothing passes the panel edge. For Cloud Storage and Amazon S3 with a long
  object key, one element did pass the edge before; it no longer does.
- The header is taller on a phone: 62 px or 91 px instead of 28, and 150 to 180 px for S3 and Cloud Storage with a long key.
- Renaming at 390 px works, with a 222 px input.

The webhook flow, both themes and focus order pass in e2e. The server log held no token. Servers are stopped.

### Overall: PASS

### Non-blocking Suggestions
- **Merge before the final gate.** `origin/main` has moved to `e401f67d5` (HEL-583 and HEL-2152). A trial merge conflicts in
  `.claude/skills/helio-api-contract/SKILL.md` and `backend/src/main/scala/com/helio/services/pipelines/README.md`. It merges
  `SourceDetailPanel.css`, `SourceDetailPanel.tsx`, `EngineSourceLoadOps.scala` and `SourceRefreshPreviewOps.scala`
  automatically, so recheck the header and the engine load arm after it. V170 is still free. This PASS covers the
  tree before that merge.
- **Follow-up, BUG, minor, older than this change:** with a long object key, the name of a Cloud Storage source has no width
  at any width above 430 px, 1440 included. Amazon S3 is the same at 1100 px and below. HEL-583 edits the same header, so check
  whether it still happens after the merge.
- The name of a REST or webhook source is still partly cut between 431 and about 520 px, as before.
- On a phone a long location chip wraps to five lines inside a pill shape, which looks odd. A smaller corner radius would suit it.
- `upsertWebhookTokenIfSessionAlive`: the narrow `500` from evaluation-1 (source deleted during token creation) is unchanged.
