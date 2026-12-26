## Evaluation Report — EVAL_CYCLES=0 (evaluation-3.md)

Third evaluation. Reviewed commit `53400084e67ffdd66606d248a65147f4767ec0f9` against base
`01776fa433edf32a1c3cd498fb716545489177a4` (the head of origin/main). Scope: the two commits since evaluation-2.

### Phase 1: Spec Review — PASS

Issues: none.

- `53400084e` is a plain merge: replaying it with `git merge-tree` gives exactly the committed tree.
- `2f8430854` does what evaluation-2 suggested, with a new spec and saved failing runs. The seven unused imports it named and the one in
  `DataSourceAppendOps` are gone.
- `stores.md` has the Connector row, and its claim about `ConnectorAuthShape.parse` is right (read in the code).

### Phase 2: Code Review — PASS

Issues: none.

Gates: `testOnly` over 147 suites (Connectors, secret destination, stored JSON, storable values, Google Sheets, object storage and
previews, alert rules, audit, panel groups, Output insights): 1478 passed, 0 failed. `check:schemas`, `check:spec-structure`,
`check:openspec`, `check:scala-quality`, `check:repo-integrity`, `check:test-temp-dir-hygiene` and `format:check` pass. I did not run the
whole backend suite.

**Do the four service parses allow anything that was refused before?** Where the plain parser succeeds, `StoredJson.parse` gives the same
value, so only configs the plain parser failed on can change:

| Decision | Before, on such a config | Now |
|---|---|---|
| Sheets flag (`touchesSheets`) | skipped | asked: only stricter |
| Rotation of an `oauth2` Connector | allowed | refused: only stricter |
| `oauth2` rules on the merged config | passed as an empty config | applied: only stricter |
| Leaving `oauth2` | a stored one could be switched away; a sent one that stays `oauth2` was refused | refused; allowed |

The last cell is the one new permission, and it is right: that Connector stays `oauth2`, holds no stored secret, and must still pass the
provider and Sheets-address rules.

**The HEL-2274 rules, live.** The 64 edits of evaluation-2 again (session and token, move and no move): the address never changed with the
old credential still bound or stored, and a token never moved a Connector that kept its secret. Differences from evaluation-2: edits
that answered `500` after saving now answer `200`, and an incomplete `oauth2` config with U+FFFF is refused with the secret kept.
`1e500` is unchanged (below).

**Can the two readers disagreeing leak a secret? No.** `ConnectorAuthShape.parse` either agrees with `StoredJson.parse` or falls back to
`none`. For `none`, the request builder adds no auth header and no auth query parameter, drops the default headers, and the Google token is
never read. So a stored secret is not sent anywhere, while the edit rules still see the real type and keep refusing. The opposite
mismatch (the rules see no secret, the request sends one) cannot occur, because a config the plain parser reads is read the same by both.

### Phase 3: UI Review — N/A for the new commits

No `frontend/**`, `schemas/**` or route-tree file changed since evaluation-2, whose UI results stand. The live check above ran on
7702/10609 with `helio_hel2270`; servers are stopped, users deleted and the database dropped.

### Overall: PASS

### Non-blocking Suggestions

- Follow-up (MINOR): let `ConnectorAuthShape.parse` read through `StoredJson` too. Today a Connector whose config holds U+FFFF or a long
  number fetches without its credential. A config edit on it also loses its `implicit` and `brand` marks, and an auto-created one is not
  removed with its source, so its secret stays stored (still the owner's, still listed). All of this is on main already.
- Follow-up (MINOR): a Connector config holding a number over 400 characters (`1e500`) is still saved and then answers `500`, as on main.
  The secret rules hold for it. Refusing it on write with `StorableJson` would close it. The `stores.md` row could say the fix stops at 400.
