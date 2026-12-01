- `backend/src/test/scala/com/helio/services/pipelines/RestPaginatedRunSpec.scala` — `/big` stub no longer echoes the key into `Link`; new key-free `/bignext` next_url stub; `seedPipeline` gains optional `rootSelector`; api_key tests (link, next_url) assert exactly one `key=sekret` per request via `query().getAll("key")` and that stub-emitted next URLs carry no key.

Evidence (`evidence/`): `red.txt` (new spec under driver mutation `reapplyAuth -> uri => uri`: link and next_url tests FAIL, `List() was not equal to List("sekret")`), `old-under-mutation.txt` (original spec under the same mutation: 3/3 green, proves old test was non-evidence), `green.txt` (new spec, driver unmutated: 4/4). Mutation reverted, never committed; no `src/main` change.

Per-style api_key coverage:
- link: covered (server-supplied Link target; key on pages 2+ can only come from the driver).
- next_url: covered (server-supplied body URL, same exposure).
- cursor / page / offset: not covered, by design. Next URI is built from `firstUri(pagination, request.uri)`, and `request.uri` already carries the key from `composeRequest`, so the key is carried by construction and a `reapplyAuth` mutation is unobservable; a test would be green under the mutation (non-evidence).
