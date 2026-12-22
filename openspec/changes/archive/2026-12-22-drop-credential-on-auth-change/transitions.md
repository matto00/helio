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
| none | none / oauth2 | yes | empty row | unchanged (no churn: the locked row's credential is empty) |
| none, missing or unknown stored authType, bound to a NON-EMPTY credential (create allows it) | none / oauth2 | yes | secret kept (live: `evidence/live-red-stored-kind.txt`, 6 of 6) | deleted, empty row bound (D1b; `evidence/live-green-stored-kind.txt`) |
| none, missing or unknown stored authType, non-empty credential | PATCH sends no config (rename, baseUrl) | yes | kept | kept (only a sent config naming none/oauth2 retires) |

Cycle 2 supersedes the old-kind column for bearer / api_key rows: the decision is now "new `authType` explicit none/oauth2 AND the
locked row's credential is non-empty", whatever the stored kind (design D1b).
| oauth2 | anything else | NO: refused 400 (`leavesOAuth`) | n/a | n/a, still refused |
| oauth2 | bearer | NO: 400 today, so the driver's "oauth2 -> bearer" is not a reachable retiring transition | n/a | n/a |
| any, pending connector (no credential row) | any | yes | no row exists | config only; an empty credential is NOT minted (HEL-955 D4a) |
| bigquery / SQL kinds | any `authType` | yes (config stored) | connector credential unused by their readers | untouched: only `bearer`/`api_key` old kinds retire, and the old authType of a non-REST config is not one of them in practice |

## Race note (skeptic design-2 note 2)

(Cycle 2: the service only checks that the sent config names none/oauth2; the repository decides whether a secret is bound.) The
repository locks the row `FOR UPDATE`, checks inside the transaction whether the locked row's credential holds a non-empty secret, and
takes the credential id to delete from that locked row. A concurrent rotation or PATCH therefore cannot make it retire the wrong row or
act on a stale read. No remaining race.
