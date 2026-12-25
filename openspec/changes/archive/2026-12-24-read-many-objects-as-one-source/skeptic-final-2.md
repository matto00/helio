## Skeptic Report — final gate (round 1 of this run, skeptic-final-2.md)

Reviewed commit: 17138ee6e40d830291c97e8844be28f19005c3b1, base a3fb755b5b13deef09d952ece02c445dfc3e6d4b (resolved live, equal
to origin/main after a fetch).

### What I verified (with evidence)

**The merge**

- The added and removed lines of our diff outside `openspec/` are identical before (c150c80cd..eadaca31d) and after
  (a3fb755b5..HEAD) the squash, archive and merge: same SHA-256 (`e553362b...`). Nothing was lost or added.
- `connectors/README.md` is the only file both sides changed. The HEL-2256 paragraph and our section are both whole and separate.
- HEL-2256 changes only the SQL driver files. Object storage uses none of them, and our change touches none of them.
  Its specs and ours pass together (below).

**The archived specs**

- By script: all 20 requirement blocks in the seven delta specs equal those in `openspec/specs/`; 0 differ.
- I read the synced text against the code: bounds (200 / 64 MiB / 10 pages), ordering and token rules, pinning, the `readNotice`
  and `rowCapNotice` rule, `objectsRead` omitted under the row cap, the sample label, permission texts, list requests only with
  `objectMatch`. They agree. The old S3 "SHALL NOT list a bucket" is gone, and single-object sources are still barred from listing.

**Acceptance criteria, traced in the code I read**

- Union in key order: `ObjectSelection.matching` refuses keys that do not ascend in UTF-8 bytes; `ObjectUnionRead.parse` consumes
  objects in that order.
- Column union, null fill, curated clash: `ObjectRowUnion` (limits over all rows, cell and budget checks before building, flatten,
  clash, fill). An error ends the read; no path returns some of the rows.
- Bounds and truncation: `withinBounds`, `MaxListPages`, `rowCap + 1`; `objectsRead` reaches the run result, the stored record,
  the schema and the MCP types. The sample route reports truncated with no total.
- Empty match: `NoMatch` / `NoMatchWithinList`, both limit errors, so a run shows them.
- Single object unchanged: every `None` branch keeps the old call, and an absent `objectMatch` is not encoded.
- Permit, pool and deadline: all of a group's outcomes are captured before the permit is released, bytes are dropped per object,
  and the deadline is checked between groups and before each parse.
- The glob matcher is compared with a separate recursive matcher on 20,000 generated cases, with a check that enough of them match.

**Runs of my own on this head**

| Check | Result |
| --- | --- |
| sbt `testOnly`: multi-object, listing, union, glob, object storage, SigV4, S3, GCS, inference, and HEL-2256's SQL driver error and connector specs | 47 suites, 496 passed, 0 failed, 1 canceled (opt-in heap measurement) |
| Playwright `hel1628-source-sample-label` | 3 passed |
| Playwright `hel583-multi-object-source` | 4 passed (light and dark, 1280 and 390 px) |

My first run of `hel583-multi-object-source` failed 4 of 4 because the source tiles were missing. That was my setup:
`start-servers.sh` starts a backend without the flag override, and the spec's header asks for `e2e-backend.sh lane-start`. With
that backend all 4 passed.

I did not repeat the full backend suite or jest. When I looked, CI on this head had passed three of four backend shards, all
jest shards, frontend, security, CodeQL and five e2e legs; one backend shard and the other nine e2e legs had not started. The
merge still needs those green.

**UI**

I looked at the new captures of the GCS form (dark, 1280), S3 form (light, 390), detail (light 1280, dark 390) and list
(dark, 1280). The new field uses the shared `Select` and `FormField` and matches its neighbours, the hint names the permission,
both themes hold, and the long location wraps beside Preview without overlap. Evidence:
`/home/matt/Development/helio/.concertino/runs/HEL-583/evidence/e2e-evidence/HEL-583/skeptic2-*.png`.

Not verified: a read of a real bucket (forbidden here). Local fakes cover it.

### Verdict: CONFIRM

### Non-blocking notes

- MINOR: at 1280 px the list's Location column cuts off before the "(all files under this prefix)" or "(pattern)" suffix. The
  detail header shows it in full.
- MINOR: the location chip has small corners beside the fully rounded kind chip. It is deliberate, because it can wrap.
- `evaluation-3.md` and this report are not committed yet. Committing them moves the head, so the merge check must allow for that.
