# Feature flags (HEL-2216)

Turn a feature on or off for a group of users (an account tier: `free`, `beta`, `owner`) from ONE config object. The backend decides and
refuses; the frontend only checks an on/off boolean and treats a missing flag as off.

## Where the flags live

`backend/src/main/scala/com/helio/domain/features/FeatureFlags.scala` is the config object. Each flag has a camelCase `name`, a one-line
`description`, and `onFor`, the set of tiers it is on for:

```scala
val GoogleSheets: FeatureFlag = FeatureFlag(
  "googleSheets",
  "Google Sheets sources: the Add source tile, the grant and every Sheets read.",
  onFor = Set() // off for every tier
)
```

A flag is on for a user when the user's tier is in `onFor`. `FeatureFlagResolver` answers it (pure, no I/O); `FeatureGate` is the one helper
that looks up a user's tier for a route or service check.

## Turn a flag on or off

**For a group, in code (the normal way):** edit `onFor` in `FeatureFlags.scala` (for example `Set(UserTier.Owner)` for the owner only, or all
three tiers for everyone), merge, and let CD deploy. One line, reviewed like any change.

**On the running service, without a deploy:** set `HELIO_FEATURE_FLAGS` (`name=tier,tier;name=none`):

```bash
gcloud run services update helio-backend --region=us-west1 --update-env-vars=HELIO_FEATURE_FLAGS=googleSheets=none
```

- `googleSheets=owner` or `googleSheets=beta,owner`: on for those tiers only. `googleSheets=none`: off for everyone. Several flags are
  separated by `;`. A flag the variable does not name keeps its code default.
- An unknown flag, an unknown tier or a malformed entry is ignored with one WARN each; the backend still boots.
- CD (`.github/workflows/cd-backend.yml`) uses `--update-env-vars`, so a value set this way survives deploys. `infra/deploy-backend.sh` uses
  `--set-env-vars` and WIPES it: set it again after running that script.
- A flag whose setup is missing is off for every tier whatever the override says, with one startup WARN naming the setting (never its value).
  Google Sheets needs `GOOGLE_SHEETS_REDIRECT_URI`, `GOOGLE_CLIENT_ID` and `GOOGLE_CLIENT_SECRET`. `HELIO_APP_URL` is deliberately not
  required: without it the flag stays on, the tile shows and Connect answers the curated `503 GOOGLE_SHEETS_UNAVAILABLE` ("not available
  yet"); the backend logs one WARN. (`scripts/e2e-backend.sh` blanks it on purpose.)

The flag takes effect for a user on their next `/me` (a page load or sign-in); the backend refuses at once.

## Before turning Google Sheets on

Do these in the Google Cloud console first. Both production deploy paths (`cd-backend.yml` and `infra/deploy-backend.sh`) already set
`GOOGLE_SHEETS_REDIRECT_URI`, so the flag is now the only switch: the moment `onFor` (or `HELIO_FEATURE_FLAGS`) turns Sheets on for a
group, Connect works for that group. If a step below is missing, Connect sends the user to a Google error page.

1. On the Google OAuth client already used for sign-in (the one behind `GOOGLE_CLIENT_ID`), add the authorized redirect URI
   `https://api.helioapp.dev/api/google-sheets/oauth/callback`.
2. On the OAuth consent screen, add the scope `https://www.googleapis.com/auth/spreadsheets.readonly` (Google treats it as sensitive) and
   complete Google's verification for it.
3. Make sure the Google Sheets API is enabled in the same Google Cloud project. The symptom when it is not: every read says the owner's
   Google account can't open the sheet (Google answers `403` for this too), and the server log has
   `Google Sheets refused a read: connector=<id> status=403` for every Connector.
4. Make sure the backend service has the Google client id and secret and `HELIO_APP_URL` (without `HELIO_APP_URL` the tile shows but
   Connect says "not available yet").
5. Only then change `onFor` or set `HELIO_FEATURE_FLAGS`.

These steps come from the HEL-514 change's archived notes (`openspec/changes/archive/2026-12-21-google-sheets-config-ui-mcp/leftovers.md`,
"Owner console steps"). That file is archived and left as written, but its last step is out of date: it says setting
`GOOGLE_SHEETS_REDIRECT_URI` turns Connect on. Since HEL-2216 the flag turns Connect on, and the variable is already set in production.

## What "off" means for Google Sheets

The Add source tile is left out of `GET /api/connector-brands`; the grant start route, a Sheets connector create (or a
config/base-URL edit of one) and a Sheets source create answer `403 {"code": "FEATURE_OFF"}`; every read of an existing Sheets source (preview,
refresh, a scheduled or pipeline run) fails with "Google Sheets is turned off for this account. The source and its data are kept." and never
reaches Google. The decision for a read is the CONNECTOR OWNER's tier, so a shared dashboard reads exactly as its owner is allowed to. Always
allowed while off: asking whether one's own account is connected (`GET /api/google-sheets/oauth`, which answers `{"connected": ...}` and
nothing else) and disconnecting it (`DELETE`, offered in Settings > Connected accounts), deleting connectors and sources, name-only connector
edits and reading stored rows. MCP gets the same refusal (the backend's `403` is relayed as the tool error).

## Add a flag

1. Add a `FeatureFlag` to `FeatureFlags.scala` and list it in `FeatureFlags.all`. A spec fails if a declared flag is missing from `all`, or
   a name is empty, duplicated or not camelCase.
2. If it needs setup, add its readiness settings to `FeatureFlagWiring` (a flag with missing setup resolves off).
3. Gate the backend where the feature is reached (a route or service check through `FeatureGate`, never a tier comparison of your own).
4. Gate the frontend with `useFeature("<name>")` only to hide a component; it holds no rule of its own. A flag tied to a connector brand
   also needs `feature: "<name>"` on that brand's entry in `frontend/src/features/sources/ui/brandForms.ts`. The server already leaves a
   flagged brand out of `GET /api/connector-brands`; the key makes the Add source picker (`useFeatureGatedBrands`) also hide that brand's
   tile, and so its form, for a user the flag is off for, including in the fallback list shown before the server's list loads. Any other
   component of the feature (Sheets' grant panel, for example) needs its own `useFeature("<name>")` check.
5. Add the flag to `shared-test-fixtures/feature-flags/` (the `me-*.json` bodies) so both sides pin the same wire.

## Delete a flag once the feature is live for everyone

Remove the flag from `FeatureFlags.all`, delete its `onFor`, its gate checks and its `useFeature` call sites, and remove its key from the seam
fixtures. A flag nobody can turn off is dead configuration.

## Google Cloud Storage (`gcsSource`, HEL-564)

`gcsSource` gates the Cloud Storage tile, create/infer/test, a config edit and every read of a `gcs` source. It is off for every tier and
its readiness settings are `CONNECTOR_MASTER_KEY` and `CONNECTOR_MASTER_KEY_ID` (the key is stored encrypted under them): with either
missing the flag resolves off whatever `HELIO_FEATURE_FLAGS` says, with one startup WARN naming the setting. The refusal is `403
FEATURE_OFF`; a stored source whose owner loses the flag keeps its data and refuses its reads. Turning it on for production is the owner's
call: `gcsSource=owner` first. The e2e backend runs with `gcsSource=owner` next to `googleSheets=owner`.

## Amazon S3 (`s3Source`, HEL-568)

`s3Source` gates the Amazon S3 tile, create/infer/test, a config edit and every read of an `s3` source. It is off for every tier and has the
same readiness settings as `gcsSource` (`CONNECTOR_MASTER_KEY`, `CONNECTOR_MASTER_KEY_ID`: the access key is stored encrypted under them).
The refusal is `403 FEATURE_OFF`; a stored source whose owner loses the flag keeps its data and refuses its reads. Turning it on for
production is the owner's call: `s3Source=owner` first. The e2e backend runs with `s3Source=owner`.

## Incoming webhook (`webhookSource`, HEL-604)

`webhookSource` gates the Incoming webhook tile, create, the sync mode switch (HEL-606), ingest token and signing-secret creation and the
delivery endpoint. It is off for every tier. Signed sources (GitHub, Stripe, HEL-2271) also need `CONNECTOR_MASTER_KEY` and `CONNECTOR_MASTER_KEY_ID`; without them signed deliveries
and secret creation answer `503`. Create, token creation and secret creation answer `403 FEATURE_OFF`; a delivery to a source whose owner has it
off gets the endpoint's one `401`, the same as a wrong token or signature. Reading stored rows, status, revoking and deleting keep working. A
password reset revokes the account's ingest tokens and signing secrets whatever the flag says, so its sources then answer `401` until they are
created again. Turning it on for production is the owner's call: `webhookSource=owner` first.

The flag also gates a change of the row key and of "Skip repeated deliveries" (HEL-609).

**Settle this before the flag goes on: database writes from a source whose row key keeps the newest row** (`keep: last`; `first`
rewrites nothing). Replacing a row rewrites the stored delivery that held it, so one small delivery can cause about 17 MiB of database writes (write-ahead log). A source takes up to 30 deliveries a
minute, so that is about 500 MiB a minute for one source (measured, HEL-609 `measurements.md`).

## Google BigQuery (`bigquerySource`, HEL-2252)

`bigquerySource` gates the BigQuery tile, create/infer/test, a config edit and every read of a `bigquery` source (preview, refresh, sample,
and manual, scheduled and automatic runs). It is off for every tier and has the same readiness settings as `gcsSource`
(`CONNECTOR_MASTER_KEY` and `CONNECTOR_MASTER_KEY_ID`). Create, infer, test and a config edit answer `403 FEATURE_OFF` by the CALLER's tier;
a read is decided by the SOURCE OWNER's tier and is refused with "Google BigQuery is turned off for this account. The source and its data are
kept." before the key is decrypted or anything is sent to Google. Sources created before the flag keep their data and Outputs, and renaming
and deleting them stay allowed. Turning it on for production is the owner's call: `bigquerySource=owner` first. The e2e backend runs with
`bigquerySource=owner`.

Launch condition (owner ruling 2026-12-26, HEL-2288): a kind that is billed per read (`billedPerRead` in its connector metadata, today
`bigquery` and `snowflake`) is turned on for users only with the load-on-request behaviour on main: nothing in the pipeline editor reads it
until the user asks. That behaviour ships with the Snowflake source (HEL-542). Both flags stay off until the owner turns them on.

## Twitch (`twitchSource`, HEL-2257)

`twitchSource` gates the Twitch tile, connecting and reconnecting, create/infer/test, a config edit and every read of a `twitch` source
(preview, refresh, sample, and manual, scheduled and automatic runs). It is off for every tier. It resolves off while any of
`TWITCH_CLIENT_ID`, `TWITCH_CLIENT_SECRET`, `TWITCH_REDIRECT_URI`, `CONNECTOR_MASTER_KEY` or `CONNECTOR_MASTER_KEY_ID` is unset. Off keeps
sources and data, and disconnect, rename and delete still work. While it is off for a user, no token of theirs is validated or used.

Where a user acts on a grant (HEL-2283): **reconnect** (or connect) on the Twitch source's page under Sources, or in Add source; only while
the flag is on. **Disconnect** in Settings > Connected accounts, whether the flag is on or off (and in Add source while it is on). So the
grant status `GET /api/twitch/oauth` answers while the flag is off; it reads the caller's own row and calls nobody.

**The flag must not be on in a release without HEL-2265.** Without it, deleting a pipeline leaves its saved rows, so follower names would
outlive the pipeline and the user.

**Know this first (HEL-2272, open):** saved rows are deleted with the whole PIPELINE only. Deleting just a step, an Output or one of
several sources leaves the rows it saved until the pipeline is deleted. Rows an `upsertsource` step wrote into a dataset stay until the
dataset is deleted.

The owner's steps before turning it on, in order:

1. HEL-2265 (saved rows are deleted with their pipeline; on main) is in the RELEASED version.
2. Register an application in the Twitch developer console with the redirect URI `https://<api origin>/api/twitch/oauth/callback`.
3. Check Twitch's logo and trademark rules. They could not be read when the connector was built, so the tile uses no logo.
4. Read the Twitch Developer Services Agreement, including any duty to keep or delete data. It was not readable either; nobody accepts it
   for you.
5. Add `TWITCH_CLIENT_ID`, `TWITCH_CLIENT_SECRET` and `TWITCH_REDIRECT_URI` to the backend (`docs/secrets-inventory.md`), with
   `HELIO_APP_URL` set (without it Connect answers `503 TWITCH_UNAVAILABLE`).
6. Turn the flag on: `twitchSource=owner` first. **Before it goes on for users, account deletion (HEL-562) and data export (HEL-2349) must be live**
   (owner decision, 2026-12-25). The e2e backend runs with `twitchSource=owner` and placeholder `TWITCH_*` values.
   Deletion and export are separate pieces of work: the flag waits for BOTH, and the export is not built.
   HEL-2272 also stands before users. The HEL-2283 precondition (say where to reconnect; disconnect while off) is met.

## Snowflake (`snowflakeSource`, HEL-542)

`snowflakeSource` gates the Snowflake tile, create/infer/test, a config edit and every read of a `snowflake` source. It is off for every
tier and has the same readiness settings as `gcsSource` (`CONNECTOR_MASTER_KEY`, `CONNECTOR_MASTER_KEY_ID`: the private key is stored
encrypted under them). Create, infer, test and a config edit answer `403 FEATURE_OFF` by the CALLER's tier; a read is decided by the
SOURCE OWNER's tier and is refused before the key is decrypted or anything is sent. The e2e backend runs with `snowflakeSource=owner`.

The launch condition above (HEL-2288, load on request) is met by the change that adds this source. Turning it on is still the owner's call:
`snowflakeSource=owner` first, and run
[`first-real-test.md`](../openspec/changes/archive/2026-12-26-snowflake-source/first-real-test.md) against a real account. See
[snowflake-sources.md](snowflake-sources.md).

## Running the e2e specs that need Google Sheets

`scripts/e2e-backend.sh` starts the e2e backend with `HELIO_FEATURE_FLAGS="googleSheets=owner;gcsSource=owner;bigquerySource=owner;s3Source=owner;webhookSource=owner;twitchSource=owner;snowflakeSource=owner"`, placeholder `TWITCH_*` values and a placeholder
`GOOGLE_SHEETS_REDIRECT_URI`, so Sheets is on for the owner tier only, which is also the "on for one group" case end to end. A spec that
needs the Sheets tile registers its user with `registerSheetsOwner` (`e2e/support/hel514Sheets.ts`), which sets that one new user to the owner
tier with `setUserTierForTest`. In a concertino lane, start the backend with `DEV_PORT=<dev> BACKEND_PORT=<backend> scripts/e2e-backend.sh
lane-start` (not `start-servers.sh`, which does not set the override), and export the lane `DATABASE_URL` and `DB_USER` for every Playwright
run, because `e2e/support/db.cjs` silently falls back to the shared dev database when they are unset.
