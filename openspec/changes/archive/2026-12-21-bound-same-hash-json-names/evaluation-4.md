## Evaluation Report — Cycle 3, base update (evaluation-4.md)

Reviewed commit: `f8c3af1a92eba45feee41b419262c4a7f7a9c721` against `origin/main` `44cef5165`.

This is a merge-only re-review after the base moved, with no code fix in this cycle. It covers merge `f8c3af1a9`, which brings in HEL-514 (the Google Sheets source). Everything else was reviewed in evaluation-1.md to evaluation-3.md (PASS at `1c0265f35`). The change directory is now archived, and this report is in it.

### Phase 1: Spec Review — PASS

**The two docs both files touch merged with no conflict** (`git show --remerge-diff` shows none). This PR's lines in them are intact:

- **`.claude/skills/helio-api-contract/SKILL.md`**: the diff against `origin/main` is exactly the one HEL-2212 sentence at the end of the HEL-2205 limit list. HEL-514's edits sit in other entries and are kept as written:
  - `oauthProvider` on connector brands
  - the Sheets grant being off in production
  - the `/home` callback path
  - `config.brand`
- **`backend/src/main/scala/com/helio/domain/connectors/README.md`**: the diff against `origin/main` is exactly the HEL-2212 same-hash bullet, after HEL-2211's BigQuery paragraph. HEL-514's rewrites (the `ConnectorAuthShape` keys, "Brand-aware create sites (built)" and the Sheets worked example) are untouched.
- **They agree.** HEL-514 says nothing about read limits or column names, and the HEL-2212 text names no connector kind that HEL-514 changed.

### Phase 2: Code Review — PASS

**Does HEL-514 interact with this change? No new path turns names into rows.**
- HEL-514's backend changes are all connector configuration: `ConnectorAuthShape.brand`, `ConnectorBrandRegistry`, `ConnectorBrandRules`, the brand checks in `ConnectorEntityService`, the connector protocol and one OAuth route line. It adds no reader and no row building.
- A Google Sheets source is a `rest_api` connector. Its reads go through the REST driver:
  - JSON replies go through `JsonFlattener.detectMapPaths`, so they get this PR's refusal.
  - `header_row` shaping goes through `RestRowShape`, which calls `SourceReadLimits.tooManySameHash` (`RestRowShape.scala:65`, from HEL-2203), now on the `java.util` outer map.
- The new brand ids come from a fixed registry, not from a source, so no hashed collection here is given names a sender chose.
- Nothing to report as a finding.

**Gates run fresh by me at `f8c3af1a9`.** The sbt project path line names this worktree.

| Run | Result |
| -- | -- |
| `domain.connectors.*`, `services.sources.ConnectorEntity*`, and every HEL-2212 spec: `SameHash*`, `SameBucketWorkSpec`, `CsvDatasetSameHashSpec`, `api.SameHash*`, `CsvSameHashRoutesSpec`, `DataSourceServiceCsvSameHashSpec` | exit 0, `Tests: succeeded 1449, failed 0, canceled 3` |
| `check:openspec` | clean |
| Prettier on both docs | clean |

### Phase 3: UI Review — N/A

This PR changes no `frontend/**`, `ApiRoutes.scala` or `schemas/**` file. HEL-514's frontend files come from main, not from this PR's diff.

### Overall: PASS
