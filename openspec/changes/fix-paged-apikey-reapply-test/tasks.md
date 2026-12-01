## Standing Constraints

## 1. Tests

- [x] 1.1 Change the `/big` stub so its `Link` next URL carries no `key`; record emitted next URLs; verify by reading the diff
- [x] 1.2 Add a `/bignext` next_url stub (500-row `items` + key-free relative `next`) and a `c-key` next_url test; extend `seedPipeline` with an optional `rootSelector` param (no duplicate helper); clear `log` and the emitted-next-URL record at the start of each api_key test; verify it compiles
- [x] 1.3 Replace the substring assertion with `query().getAll("key") == List("sekret")` per request plus a no-key check on emitted next URLs, for both tests
- [x] 1.4 Apply the `reapplyAuth` -> identity mutation in `RestApiConnectorDriver.fetchPaged`; run the full spec file; record red output as `.txt`; commit the red log
- [x] 1.5 Run the ORIGINAL spec (version at the SHA printed by `scripts/concertino/resolve-review-base.sh`, not a bare local `main`; restore the new spec after) under the same mutation; record the green output as `.txt` (proves old test non-evidence)
- [x] 1.6 Revert the mutation (`git checkout --`); run the full spec file green; record output; confirm `git diff <resolved base SHA> --stat` has no `src/main` file
- [x] 1.7 Write the per-style coverage statement (link, next_url, cursor, page, offset) into `files-modified.md` notes for the PR
