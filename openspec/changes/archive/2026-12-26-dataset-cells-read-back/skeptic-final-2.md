## Skeptic Report — final gate (round 0, skeptic-final-2.md)

Reviewed `53400084e67ffdd66606d248a65147f4767ec0f9` against `01776fa433edf32a1c3cd498fb716545489177a4` (origin/main, resolved
live and fetched again during the review).

### What I verified (with evidence)

**Diff.** I read the main-source diff, `ConnectorAddressWrites`, `ConnectorEntityService`, every reader of a Connector's stored config, the
new Connector spec, `design.md`, `stores.md` and the earlier reports. The last merge is clean: `git merge-tree` of its two parents gives
the committed tree (`0b1681d46`). Nothing under `frontend/`, `e2e/`, `schemas/` or the migrations differs from main, so there is no
design review.

**AC 1: an unreadable value is refused with a clear message, by HEL-604's rule.** Met. The one rule is `StorableJson`, called by the webhook
code and by `DatasetRowValidator`. On the running app (ports 7702/10609, database `helio_hel2270`), append and replace with a raw
U+FFFF, an escaped one, `1e500` and `1e2000000000` in the second row all answer `400`, naming row 1 and the column and not quoting
the value. The row count did not change. `1.7e308` is stored and reads back. Rows with U+FFFF put in by SQL are listed and previewed.

**AC 2: REST, SQL and saved run rows checked, result written down.** Met: `stores.md`.

**HEL-2274, rule 1: a moved Connector never keeps its old secret.** Holds.
- Code: in `patch`, a move with a bound secret is refused when `secretFree` is false. When it is true, `mayRetire` is true and the secret is
  replaced with an empty one in the same transaction. The parser only chooses between those two. `rotate` does not parse the config.
- Live: 128 edits that all send a new address (8 stored configs x 8 sent configs x session or access token), with U+FFFF in a value, a name,
  `authType` and `apiKeyName`, plus `1e150` and `1e500`. After each one I read the row and the credential table: 0 cases where the address
  changed while the old credential was still bound or still stored.

**HEL-2274, rule 2: an access token can't move a Connector that has a secret.** Holds, with the exception main's spec already states: a config
that names `none` or `oauth2` may be moved by anyone, and the secret is deleted (`connector-management/spec.md`, "whoever"). A
token move under any other config was `403` in every case. What changed is that a `none` config which also holds U+FFFF or a long
number now follows that exception instead of being refused because it could not be parsed.

**`ConnectorAuthShape.parse` reading such a config as `none`.** It adds no way to keep, leak or misdirect a secret.
- Nothing under `domain/connectors` differs from main, so what a fetch sends is unchanged. For `none`, `RestRequestComposer` adds no auth
  header and no auth query parameter, has no default headers, and the resolver never asks for the Google token.
- The two readers can differ in one direction only: the edit rules see the real type while the fetch sees `none`. The reverse (rules see
  no secret, fetch sends one) can't happen, because text the plain parser accepts gives the same value through `StoredJson`.
- The other effects are on main already: such a Connector fetches without its credential, an edit of its config loses the
  `implicit` and `brand` marks, and an auto-created one is not removed with its source.

**The four service checks** (Sheets flag, `oauth2` rules, leaving `oauth2`, rotation) are now stricter, or correct where they wrongly refused.

**Tests, my run.** `testOnly` over 92 suites (Connectors, secret destination, stored JSON, storable values, dataset rows and schema, form
submit, webhook payloads, malformed bodies, conversations): 1171 passed, 0 failed, 0 aborted. `check:openspec` and the Scala quality
check are clean. I did not run the whole backend suite; CI does.

**Evidence:** `/home/matt/Development/helio/.concertino/runs/HEL-2270/evidence/.concertino/scratch/HEL-2270/final2/probe.txt`.

Cleanup: servers stopped with `stop-servers.sh`, no process of this worktree left, `helio_hel2270` dropped (with my test users).

### Verdict: CONFIRM

### Non-blocking notes
- A Connector config holding a number over 400 characters (`1e500`) is still saved and then answers `500`, as on main. The secret rules hold
  for it. The `connectors.config` row of `stores.md` says "answered and checked" without saying that this stops at 400 characters.
- Follow-up (MINOR), as the evaluator proposed: let `ConnectorAuthShape.parse` read through `StoredJson`, so such a Connector sends its
  credential and keeps its marks. That changes what a fetch sends, so it needs its own review.
- `StoredJson`'s comment still says every parse of stored JSON goes through it. Step configs, source configs and `ConnectorAuthShape` don't.
- `evaluation-3.md` is not committed yet.
