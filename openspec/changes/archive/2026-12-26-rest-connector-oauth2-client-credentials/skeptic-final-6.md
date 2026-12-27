## Skeptic Report — final gate (round 6, skeptic-final-6.md)

Reviewed commit `c7001587f267346066e4405607a66bb17d8c21b1` against live base `9a5696e645e97740db6352fa53f857a243e27412`. The commit merges `main` with the Twitch connector (HEL-2257) into this branch.

### What I verified (with evidence)

- **The merge, against Git's own.** I repeated the automatic merge (`git merge-tree`) and compared it with the commit. Five files differ: the three with conflicts (`ConnectorAuthType.scala`, `SourceReadLimits.scala`, `domain/connectors/README.md`), plus `connector-spi/spec.md` and `changed-files.md`.
  - The added and removed lines of this change are the same before and after the merge in every other file, and no file was gained or lost. Outside `openspec/`, the merge's first parent equals the commit that round 5 confirmed.
  - `SourceReadLimits.scala`: both `isLimitError` and `isBusyError` ask `OAuthTokenMessages` and `TwitchMessages`. No fixed text or prefix of one matches a text of the other.
  - `ConnectorAuthType.scala`: only comments were edited. The README and the spec describe both uses of `oauth2` and the separate `oauth2_client_credentials`.
  - `Main`, `ApiRoutesPipelineWiring`, the brand list with its fixture and spec, the secrets inventory and the API contract entry each keep both additions.
- **The two sign-in features side by side.** They share no token store, credential name, message or write path. The Twitch sign-in has its own grant and holds no Connector, so no check on a Connector's auth type sees it. Both send through `PinnedExchange`, and every outbound Pekko
  connection in the merged code is built from `OutboundClientSettings`.
- **Whole production diff read again** (backend, frontend, `helio-mcp`, schemas, specs, docs).
- **Backend specs run by me at this commit**: 102 suites, 1,219 tests, 0 failed. They are this change's specs, the Twitch specs, the REST driver, paging, retry, connection test, Google Sheets, connector, completion, brand, feature flag, read limit and pinned exchange specs, and two throwaway probes:
  - Races over real sockets, a third of the API answers a `401`: 79 rotations applied, 161 refused, no move by an access token applied. Each of the 127 token requests carried the secret of that token URL, and each of the 524 API requests the token of that host. A change to `none` that also
    moves the base URL was applied 40 times: 40 requests reached the new host, none with an `Authorization` header, and the secret was gone.
  - 19 requests that carry the secret but cannot be used: no answer and no log line held it.
- **Frontend run by me**: Jest for the connector, Twitch, shared grant and Google Sheets features (34 suites, 329 tests, 0 failed); typecheck, lint and `format:check` exit 0. Not repeated: the full suites, the build, and the schema and hygiene checks; `evaluation-11.md` gives their results.
- **Other auth types**: their first attempt makes the same call with the same limits, only a cached client-credentials token can cause a repeat, and their address rules are the same code as on `main`.
- **UI in the running app** (1440 and 390 px, light and dark): create, edit, sign-in dialog, its `409` message, the completion page beside a bearer Connector's, and "Add data source" with the Twitch flag off. No overflow and no page error, and equal quality in both themes. After a `409` the
  dialog names both changed addresses, keeps typed fields, and the next Save sends the addresses it shows.

Evidence: `.concertino/runs/HEL-595/evidence/.concertino/scratch/HEL-595/skf6/` (`probe-lines.txt`, `ui/ui.txt`, `ui/M-*.png`, `ui/addsource-*.png`).

### Acceptance criteria

| # | Result |
| --- | --- |
| 1, 2, 4 | Met: `RestSignedReads`, `ClientCredentialsTokens`, `ClientCredentialsReadApiSpec`, `RestClientCredentialsDriverSpec` |
| 3 | Met: `RedactionMatcher`, `OAuthTokenClient`, the outbound reply specs and the probe above |
| 5 | Met: the fakes listen on loopback, port 0 |
| 6 | Met: code read and the specs of the other types |
| 7 | Met: `ConnectorSignInWrites`, `ClientCredentialsConnectorOps`, `ClientCredentialsAddressRulesSpec` and the probe above |
| 8 | Met: forms, dialog, completion page and the MCP tool |

### Verdict: CONFIRM

Nothing blocks.

### Non-blocking notes

- `domain/connectors/README.md`, "Where auth lives", REST bullet: the list of `authType` values leaves out `oauth2_client_credentials`; the paragraph above it has it.
- `connector-spi/spec.md`: the scenario title "OAuth is declared but not implemented" no longer matches its text.
- The three notes of `skeptic-final-5.md` still stand.
