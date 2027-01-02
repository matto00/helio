# Secrets inventory & rotation runbook

Every production secret the backend depends on, where it lives, and how to rotate it. New secrets
should be added here as a new entry rather than documented only in `CLAUDE.md`'s env-var table.

## `helio-anthropic-api-key`

- **What it is**: Anthropic API key for the server-side Claude client (`com.helio.infrastructure.ai`).
- **Where it lives**: Secret Manager secret `helio-anthropic-api-key`, injected into the backend
  process as `ANTHROPIC_API_KEY` by `infra/deploy-backend.sh`'s `--set-secrets`. Never committed,
  never set in `infra/.env.deploy.example`.
- **Local dev / CI**: unset — the endpoints that need it (`POST /api/authoring/dashboard` and
  friends) degrade to `503` when it is absent; the rest of the backend boots normally. See HEL-390.
- **Rotation**: generate a new key in the Anthropic console, add it as a new Secret Manager secret
  version, redeploy (`infra/deploy-backend.sh` always reads the latest version), then revoke the
  old key in the Anthropic console once the new deploy is confirmed healthy. No re-wrap step —
  this key is used directly, not to wrap other key material.

## `helio-owner-emails`

- **What it is**: the owner-email allowlist (`HELIO_OWNER_EMAILS`, comma-separated). A Google
  sign-in whose email Google reports as verified (`email_verified`) and that matches an entry
  (trimmed, case-insensitive) is created or promoted to the `owner` tier. Password signup and
  password login never grant or promote `owner`, and nothing demotes. The same list is the recipient
  list for beta-access request notifications (`BetaAccessService`) and for the daily email about a
  stuck account deletion (`StuckDeletionNotice`, HEL-2351). HEL-1852.
- **Where it lives**: Secret Manager secret `helio-owner-emails`, injected as `HELIO_OWNER_EMAILS` by
  `.github/workflows/cd-backend.yml`'s `--update-secrets` and `infra/deploy-backend.sh`'s
  `--set-secrets`. Read by the backend's service account `helio-backend-sa`
  (`roles/secretmanager.secretAccessor` on this secret only). It is never a literal deploy flag: the
  repository is public, and `scripts/check-deploy-env-no-emails.mjs` (CI) fails when an address
  appears in a workflow file or an env-vars flag.
- **Local dev / CI**: unset, so no one is promoted, beta-access notifications answer `503`, and a
  stuck account deletion is only logged.
- **Rotation**: add a new secret version without echoing it, then roll a new revision (Cloud Run
  resolves `:latest` at revision start):

  ```bash
  read -rs LIST && printf '%s' "$LIST" | gcloud secrets versions add helio-owner-emails \
    --data-file=- --project=helio-493120 && unset LIST
  ```

## `helio-resend-api-key`

- **What it is**: Resend API key for the backend's outbound email (`com.helio.infrastructure.email`,
  HEL-704). A sending-access key restricted to the `helioapp.dev` domain, not a full-access key.
- **Where it lives**: Secret Manager secret `helio-resend-api-key`, injected into the backend
  process as `RESEND_API_KEY` by `.github/workflows/cd-backend.yml`'s `--update-secrets` and
  `infra/deploy-backend.sh`'s `--set-secrets`. Read by the backend's service account
  `helio-backend-sa` (`roles/secretmanager.secretAccessor` on this secret only). Never committed,
  never logged (redacted from `EmailConfig.toString`).
- **Partner setting**: `HELIO_EMAIL_FROM`, the sender address (prod: `Helio <noreply@helioapp.dev>`).
  Not a secret; set on the service and in `infra/.env.deploy` (see `infra/.env.deploy.example`).
  Either one missing degrades `POST /api/beta-access/request` to `503` and means no email about a
  stuck account deletion (an error is logged instead, HEL-2351); the rest of the backend boots
  normally.
- **Third setting (HEL-1715)**: `HELIO_APP_URL`, the public frontend origin (`https://helioapp.dev`), from which every
  emailed link is built (never from a request header). Not a secret; set by `cd-backend.yml` and
  `infra/deploy-backend.sh`. Email verification, the welcome email and password reset (HEL-1716) need all three; without a valid
  `HELIO_APP_URL` they are off (one WARN naming it) and password users cannot reach Beta, while the
  beta-request mail still works.
- **DNS it depends on**: the sending domain must stay verified in Resend: the `resend._domainkey`
  DKIM TXT record and the `send` subdomain's MX and SPF records, all in Cloudflare with the proxy
  off. `_dmarc.helioapp.dev` is `p=quarantine`, so mail that fails DKIM lands in spam.
- **Local dev / CI**: unset, so the endpoint answers `503`. See HEL-704.
- **Rotation**: create a new sending key in Resend, then add it as a new secret version without
  echoing it:

  ```bash
  read -rs KEY && printf '%s' "$KEY" | gcloud secrets versions add helio-resend-api-key \
    --data-file=- --project=helio-493120 && unset KEY
  ```

  Cloud Run resolves `:latest` when a revision starts, so roll a new revision, either with the next
  release or directly:

  ```bash
  gcloud run services update helio-backend --region=us-west1 --project=helio-493120 \
    --update-secrets=RESEND_API_KEY=helio-resend-api-key:latest
  ```

  Confirm a beta-access request email arrives, then delete the old key in Resend.

## `helio-mcp-token-key`

- **What it is**: the sealing key of the `helio-mcp` OAuth connector (HEL-1709): base64 of 32
  random bytes. AES-256-GCM-seals every access token (the user's PAT), every registered client id
  and every pending authorization code. Nothing else is stored, so this key is the connector's
  whole state.
- **Where it lives**: Secret Manager secret `helio-mcp-token-key`, injected into the separate
  `helio-mcp` Cloud Run service as `HELIO_MCP_TOKEN_KEY` by `infra/deploy-mcp.sh`'s
  `--set-secrets`. Read by the `helio-mcp-sa` service account (`roles/secretmanager.secretAccessor`
  on this secret only); the backend never sees it. The server exits at start naming the variable,
  never its value, if it is missing or not exactly 32 bytes.
- **Local dev / CI**: any generated value (`openssl rand -base64 32`) in the environment of
  `npm run dev:http`; see `helio-mcp/README.md`.
- **Rotation**: replacing the key with no overlap signs out every connector (each re-registers and
  asks the user to Allow again) and leaves their old PATs live until revoked or expired. To rotate
  without that:
  1. Copy the current value into a new secret `helio-mcp-token-key-previous` and grant
     `helio-mcp-sa` access to it.
  2. Add a new version of `helio-mcp-token-key`:

     ```bash
     openssl rand -base64 32 | gcloud secrets versions add helio-mcp-token-key \
       --data-file=- --project=helio-493120
     ```

  3. Redeploy with `USE_PREVIOUS_KEY=1 bash infra/deploy-mcp.sh --image=<current image>`. New tokens
     are sealed with the new key; tokens and client ids sealed with the old one still open.
  4. After the longest-lived token has expired (90 days, the PAT lifetime), redeploy without
     `USE_PREVIOUS_KEY` and delete `helio-mcp-token-key-previous`. Anything still sealed with the old
     key then re-authorizes.

## `TWITCH_CLIENT_SECRET`

- **What it is**: the client secret of Helio's Twitch application (HEL-2257), sent only to `id.twitch.tv` in the code exchange and the token
  refresh. With `TWITCH_CLIENT_ID` and `TWITCH_REDIRECT_URI` (not secrets) it enables the Twitch connector.
- **Where it lives**: nowhere yet. No Twitch application exists and no deploy file names it; adding it is one of the owner's steps in
  `docs/feature-flags.md` (a Secret Manager secret injected by `infra/deploy-backend.sh`'s `--set-secrets`).
- **Users' tokens** are not secrets of this kind: each access and refresh token is an envelope-encrypted `connector_credentials` row
  (`twitch:access`, `twitch:refresh`) under `CONNECTOR_MASTER_KEY`.
- **Rotation**: issue a new secret in the Twitch developer console, add it as a new secret version and redeploy. A refresh refused because
  of the client secret keeps every user's grant.

## REST Connector sign-ins (stored by Helio, not a deploy secret)

- **What they are**: for a Connector of `oauth2_authorization_code` (HEL-2275), the user's own client secret (the Connector's credential)
  and, once its owner signs in, the provider's access and refresh tokens.
- **Where they live**: envelope-encrypted `connector_credentials` rows under `CONNECTOR_MASTER_KEY`; the tokens are named
  `connector-oauth:access` and `connector-oauth:refresh`, and `connector_oauth_grants` (V177) points at them. No response returns one.
- **Removal**: disconnect, a change of the addresses, a change to `none`, deleting the Connector and deleting the user remove them. Helio
  does not revoke at the provider.

## Webhook ingest tokens (stored by Helio, not a deploy secret)

- **What it is**: the credential an outside system sends to `POST /api/ingest/webhook/:sourceId` (HEL-604), prefix `helio_whk_`, 32 random
  bytes. One per webhook source; it can do nothing but replace that source's rows.
- **Where it lives**: only its SHA-256, in `webhook_ingest_tokens.token_hash` (RLS by the source's owner). The value is answered once, by
  the call that creates it, and cannot be read back.
- **How to rotate**: the source's owner creates a new token (the old one stops working at once) or revokes it, with a signed-in session.
  There is no operator step and no environment variable.
- **Password reset**: revokes every webhook ingest token of the account. Deliveries then get `401` until the owner creates a new token and
  gives it to the sender; the stored rows are kept.
- **Senders that sign instead**: a source created for GitHub or Stripe takes a signing secret (below) and no token. Other
  signing services, and senders that can do neither, are not supported.
- **Not secrets, but kept as hashes too** (HEL-609): the values of a row key (`webhook_payloads.row_keys`) and the delivery ids a
  sender gives (`source_delivery_ids`) are stored only as SHA-256 hashes that differ between sources, under the owner's RLS, and are
  in no log or answer.

## Webhook signing secrets (stored by Helio, not a deploy secret)

- **What it is**: the HMAC key a signing service and Helio share for one webhook source (HEL-2271). For GitHub, Helio creates
  it (`helio_whs_` plus 32 random bytes) and shows it once; for Stripe, the owner pastes the endpoint's `whsec_...` value.
  Anyone who holds it can write that source's rows.
- **Where it lives**: encrypted, as a `connector_credentials` row named `webhook:<sourceId>`, linked by
  `webhook_signing_secrets` (RLS by the source's owner). No route answers it again, and it is in no log or audit row.
- **How to rotate**: the source's owner creates or pastes a new one (the old one stops at once) or removes it, with a
  signed-in session. Stripe signs with both secrets for up to 7 days after a roll, so pasting the new one inside that time
  loses nothing; GitHub signs with one, so paste it straight away and redeliver what failed. A master-key rotation
  re-wraps these rows with the other stored credentials.
- **Password reset**: deletes every signing secret of the account, with the ingest tokens.

## `LINEAR_CI_API_KEY`

- **What it is**: a Linear API key used only by the nightly browser checks to open and comment on tickets (HEL-2306).
  It needs Read, Create issues and Create comments on the team.
- **Where it lives**: a GitHub Actions secret of this repository. Only the `tickets` job of
  `.github/workflows/e2e-slow.yml` reads it, and only on `main` from the schedule or a manual start. It is not a
  backend secret and is in no `.env` file.
- **Rotation**: create a new key in Linear, set it with `gh secret set LINEAR_CI_API_KEY` (paste at the prompt, never on
  the command line), start the workflow once, then revoke the old key. A refused key makes the `tickets` job fail with
  "Linear refused the key".

## `CONNECTOR_MASTER_KEY`

- **What it is**: the envelope-encryption master key for `connector_credentials` (HEL-536) — a
  single symmetric (AES-256) key, base64-encoded. Every connector credential gets its own random
  per-row data key; this master key only ever wraps/unwraps those data keys, never the credential
  values directly. See `openspec/changes/connector-credential-encryption/design.md` for the full
  envelope-encryption design.
- **Where it lives**: Secret Manager secret (name TBD by the operator provisioning it — see
  "Provisioning still required" below), injected into the backend process as `CONNECTOR_MASTER_KEY`
  by `infra/deploy-backend.sh`'s `--set-secrets`, exactly like `helio-anthropic-api-key`.
  `CONNECTOR_MASTER_KEY_ID` (an operator-assigned label, e.g. `env-2026-08` — NOT derived from the
  key bytes) is set alongside it as an ordinary (non-secret) env var, identifying which key value
  is currently active.
- **Local dev / CI**: set your own value directly in `backend/.env` (dev) or the CI environment
  (CI) — see `docs/cloud-dev-setup.md`. Resolved by the exact same code path as production; there
  is no dev/prod branch, so there is no way for a dev value to accidentally activate under
  production configuration.
- **Fail-closed**: if `CONNECTOR_MASTER_KEY`/`CONNECTOR_MASTER_KEY_ID` is missing or invalid, every
  connector-credential write fails hard and loud — never a silent fallback to plaintext storage.
  See `EncryptedSecretBackendSpec`/`ConnectorCredentialRepositorySpec` for the tests proving this.
- **OAuth client secrets (HEL-595)**: the client secret of an `oauth2_client_credentials` connector is such a credential. Its
  access tokens are never stored: they are held in process memory only, with what an API error text must not show (the secret and
  the Basic header value), and removed at the token's expiry at the latest (24 hours at most). The instance that handles a
  rotation, a change to `none` or a delete removes the entry as soon as the write has committed, and does not cache the result of a
  fetch then in progress. Another instance keeps its entry until the connector's next read or that expiry.

### Rotation procedure (executable)

1. Generate a new master key value (32 random bytes, base64-encoded — e.g.
   `openssl rand -base64 32`) and a new `key_id` label (e.g. `env-2026-09`). Store the new value as
   a **new version** of the Secret Manager secret.
2. Set `CONNECTOR_MASTER_KEY_PREVIOUS`/`CONNECTOR_MASTER_KEY_PREVIOUS_ID` to the **old** key/id, and
   `CONNECTOR_MASTER_KEY`/`CONNECTOR_MASTER_KEY_ID` to the **new** key/id, then redeploy. From this
   point: `wrapDataKey` (new writes) wraps under the new key; `unwrapDataKey` (reads) still resolves
   rows still carrying the old `key_id` via the `_PREVIOUS` pair, so existing rows remain
   decryptable throughout the rotation window.
3. Run the re-wrap job:

   ```bash
   cd backend && sbt "runMain com.helio.maintenance.RewrapConnectorCredentialsJob"
   ```

   For every `connector_credentials` row whose `key_id` is not the new current id, this unwraps the
   row's data key under the resolvable (old, via `_PREVIOUS`) key and re-wraps it under the new
   current key, updating `wrapped_data_key`/`nonce_dek`/`key_id`/`updated_at` in place. The
   `ciphertext` column itself (wrapped by the per-row data key, not the master key) is never
   touched — only the data-key wrapping layer changes, which is the entire point of envelope
   encryption.

4. Once every row's `key_id` equals the new id (verify with
   `SELECT DISTINCT key_id FROM connector_credentials;` — should show only the new id), unset
   `CONNECTOR_MASTER_KEY_PREVIOUS`/`CONNECTOR_MASTER_KEY_PREVIOUS_ID` and redeploy, then retire the
   old Secret Manager secret version.
5. A future Cloud-KMS swap (see design.md Decision 1) follows the same procedure, generalized: the
   "previous" provider is the Secret-Manager-pepper `MasterKeyProvider`, the "current" provider is
   a `KmsMasterKeyProvider`; steps 2–4 are unchanged because both providers implement the same
   `wrapDataKey`/`unwrapDataKey` shape (`MasterKeyProvider`, `backend/src/main/scala/com/helio/services/auth/MasterKeyProvider.scala`).

### Provisioning still required (not done by this change)

This ticket (HEL-536) deliberately does not provision any GCP resource. Before this can run in
production, an operator needs to:

1. Generate a master key value (`openssl rand -base64 32`) and choose an initial `key_id` (e.g.
   `env-2026-08`).
2. Create a Secret Manager secret holding that value (name of your choosing, e.g.
   `helio-connector-master-key`).
3. Add `--set-secrets` wiring for it in `infra/deploy-backend.sh`, mirroring the existing
   `helio-anthropic-api-key` wiring, and set `CONNECTOR_MASTER_KEY_ID` as a plain (non-secret) env
   var alongside it.
4. Grant the Cloud Run service account `roles/secretmanager.secretAccessor` on the new secret (same
   IAM pattern as the existing Anthropic-key secret).

None of the above is performed by this change.
