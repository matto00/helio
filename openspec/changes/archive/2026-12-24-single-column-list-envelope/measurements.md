# Measurements — HEL-2240

Code under test: commit `a0d578d1c`. Base: `c150c80cd`. Raw runner outputs named below are under
`.concertino/runs/HEL-2240/evidence/` in the main checkout (not committed, except `red-evidence/`).

## Bytes of the create envelope (task 5.2)

One-off spec (run, then deleted) on the Sleeper shape of HEL-2215's measurements: 656,710 columns, 10,721,855 name
characters, built as one `RestSourceResponse` with the same list in `source` and `inferredSchema`, length taken from
`new SchemaJsonStream(SchemaShells.created(envelope)).contentLength`. "Before" is the same spec with
`SchemaShells.scala` checked out from the base.

| | `contentLength` (bytes) | MiB |
| --- | --- | --- |
| Before (`c150c80cd`) | 130,886,863 | 124.8 |
| After | 65,443,584 | 62.4 |

Names are synthetic (16 or 17 ASCII characters, `displayName` equal to `name`, type `integer`), so the real Sleeper
reply differs by its names' and types' exact text. Outputs: `bytes-before.txt`, `bytes-after.txt`.

## helio-mcp versions against the old and new answer (task 5.1)

`HelioApi` of each version, each in a detached worktree (removed afterwards), against a loopback server on port 0 with a
dummy PAT, answering `response-change-endpoint.json` of the base ("old") and of this change ("new"). Script and output:
`probe.mts`, `probe-output.txt`.

| Version | Methods probed | Result |
| --- | --- | --- |
| `152b27fdd` | REST, SQL create | 4 of 4 OK |
| `95cec30cf` | REST, SQL create | 4 of 4 OK |
| `helio-mcp-v0.1.0` (`a6aaa3a54`) | REST, SQL create | 4 of 4 OK |
| `c150c80cd` | REST, SQL, BigQuery, Sheets create, config edit | 10 of 10 OK |

OK means `inferredSchema.fields` was `id,name` and `inferredSchema` was relayed unchanged; `source.inferredSchema` had
2 entries on the old answer and 0 on the new one. Control: an answer with no `inferredSchema` gave 5 FAILs and exit 1.
The three older versions have a name-only `updateDataSource`, which never receives this envelope.

## Mutations (task 5.3)

Each was applied to the committed tree, run, and reverted with `git checkout HEAD -- <file>`.

| Mutation | Result | Output |
| --- | --- | --- |
| Source marker restored (`SchemaShells.scala` from base) | 10 failed: the five create kinds, config edit, fixture, three stream cases | `mutation-1-source-marker-restored.txt` |
| S3 create back to the plain format | 1 failed: S3 "column list once" | `mutation-2-s3-plain-format.txt` |
| Client helper returns the answer unchanged | 7 failed: five creates, `patchSourceConfig`, the change-endpoint fixture case | `mutation-3-no-client-helper.txt` |
| List emptied when `inferredSchema` is absent | 2 failed: both "absent keeps the list" guards | `mutation-4a-empty-when-absent.txt` |
| Invented list when absent; apply `sources[]` emptied; schema `if`/`then` neutralised | 5 failed: both absent-list guards, apply guard, contract refusal, fixtures | `mutation-4b-5-7.txt` |
| Client helper always overwrites the source list | 12 failed: every "unchanged" guard | `mutation-6-helper-overwrites.txt` |
| helio-mcp reads `source.inferredSchema` instead | 6 failed, both new guards among them | `mutation-8-mcp-reads-source-copy.txt` |

## Gates (task 5.4)

- Commit hook on `a0d578d1c` (all steps passed): root jest 141 suites / 1427 tests, frontend jest 1379 suites /
  13807 tests.
- `npm --prefix frontend run build`: exit 0.
- `sbt testFull` in 6 shards (`HELIO_TEST_SHARD_INDEX`/`COUNT`), all exit 0: 1405 suites, 15208 tests passed, 0 failed,
  25 canceled. `testfull-shard{0..5}.txt`.
- e2e `hel1907`, `hel2225`, `hel2235`, `hel527`, `hel568` on the lane database, backend started by
  `start-servers.sh` with the e2e feature flags exported: 22 passed. `e2e.txt`.

## Red evidence

`red-evidence/`: backend 10 failed / 21 passed, frontend 7 failed / 17 passed. The helio-mcp assertions are guards
(49 passed). The hook refused a red commit (it runs the working tree), so these ship with the change.
