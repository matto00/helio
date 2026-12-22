# Auth-kind transition survey (HEL-2228)

Scope: `PATCH /api/connectors/:id` (`ConnectorEntityService.update`). The connector's credential is read in one place:
`RestConnectorResolver.credentialFor`, which for `rest_api` connectors calls the token source when `authType == "oauth2"` and
otherwise decrypts the bound `connector_credentials` row. `RestRequestComposer` sends that value only for `bearer`, `api_key`
(and `oauth2`'s token); for `none` it is decrypted but never sent. `BigQueryConnectorDriver` decrypts a SOURCE-level
`BigQuerySourceConfig.credentialId`, not a connector's. No SQL driver reads a connector credential. Every non-pending connector
holds a credential row (create stores an EMPTY one for `none`/`oauth2`); the resolver fails "credential not found" without a row,
so a retire must rebind an empty row instead of nulling `credential_id`.

PATCH replaces the whole config and does not validate `authType`, so a missing key reads as `none` and an unknown string is stored
as is. A retire is irreversible, so it fires only on an EXPLICIT new `authType` of exactly `none` or `oauth2` (design D1a).

| Old authType | New authType (in PATCH config) | Reachable? | Stored secret afterwards (base) | After this change |
|---|---|---|---|---|
| bearer | oauth2 | yes (Sheets rules apply) | old bearer row kept (proven live, `evidence/live-red-base.txt`) | old row deleted, empty row bound |
| api_key | oauth2 | yes | old row kept | deleted, empty row bound |
| bearer | none | yes | old row kept | deleted, empty row bound |
| api_key | none | yes | old row kept | deleted, empty row bound |
| bearer <-> api_key | the other of the two | yes | still used | unchanged (kept) |
| bearer / api_key | same kind | yes | still used | unchanged |
| bearer / api_key | `authType` key missing | yes (reads as `none` but is not explicit) | kept | kept (D1a) |
| bearer / api_key | unknown string ("Bearer", "none ") | yes (not validated) | kept | kept (D1a) |
| none | bearer / api_key | yes | empty row bound, no secret supplied | unchanged (empty row; rotation binds a real one) |
| none | none / oauth2 | yes | empty row | unchanged (nothing secret to retire) |
| oauth2 | anything else | NO: refused 400 (`leavesOAuth`) | n/a | n/a, still refused |
| oauth2 | bearer | NO: 400 today, so the driver's "oauth2 -> bearer" is not a reachable retiring transition | n/a | n/a |
| any, pending connector (no credential row) | any | yes | no row exists | config only; an empty credential is NOT minted (HEL-955 D4a) |
| bigquery / SQL kinds | any `authType` | yes (config stored) | connector credential unused by their readers | untouched: only `bearer`/`api_key` old kinds retire, and the old authType of a non-REST config is not one of them in practice |

## Race note (skeptic design-2 note 2)

The retire decision is made twice: the service uses its earlier read to choose the retiring path, and the repository re-evaluates
the same predicate against the row LOCKED `FOR UPDATE` inside the transaction, and takes the credential id to delete from that
locked row. A concurrent PATCH that changed the old kind in between therefore cannot cause a retire of a secret the locked row's
config no longer marks as in use; in that case the locked check says "no" and the transaction is a plain config update. No
remaining race.
