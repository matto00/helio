# Deployment Runbook

To build the backend image or boot it on your own machine, see [`backend-image.md`](backend-image.md).

## One-time env var backfill: `COOKIE_SECURE` (HEL-287)

`cd-backend.yml` (the automated CD pipeline that deploys on push to `release/**`) only builds and
pushes a new image via `deploy-cloudrun@v2` — it does **not** set any env vars, so it relies
entirely on whatever was last configured on the live Cloud Run service (i.e. whatever the most
recent `infra/deploy-backend.sh` run, or a manual `gcloud` command, set).

`infra/deploy-backend.sh` now sets `COOKIE_SECURE=true` on every run, but if the _first_ deploy of
this change reaches prod via `cd-backend.yml` alone (without an `infra/deploy-backend.sh` run in
between), the live Cloud Run service will not have `COOKIE_SECURE` set at all, and the backend will
silently fall back to `Secure=false`/`SameSite=Lax` — which cannot function in this app's
cross-site prod topology (see the `COOKIE_SECURE` entry in `.claude/skills/helio-env-vars/SKILL.md`). Login/
register will appear to succeed (`200`/`201`), but the session cookie will never attach, and every
subsequent authenticated request will `401`.

Before (or immediately after) the first deploy of the HEL-287 cookie migration, run this once
against the live service to guarantee the variable is actually set, regardless of which deploy path
runs next:

```bash
gcloud run services update helio-backend \
  --region=us-west1 \
  --project=helio-493120 \
  --update-env-vars=COOKIE_SECURE=true
```

After this one-time backfill, the variable persists on the Cloud Run service across
`cd-backend.yml`-only deploys (Cloud Run carries forward existing env vars on revisions that don't
explicitly override them), and every future `infra/deploy-backend.sh` run also re-asserts it.

## Rolling back a bad Cloud Run deploy

Cloud Run keeps all previous revisions. To roll back, redirect traffic to the last known-good revision.

**1. Find the previous revision:**

```bash
gcloud run revisions list --service=helio-backend --region=us-west1 --project=helio-493120
```

**2. Route 100% of traffic to it:**

```bash
gcloud run services update-traffic helio-backend \
  --to-revisions=REVISION_NAME=100 \
  --region=us-west1 \
  --project=helio-493120
```

**3. Verify:**

```bash
curl https://helio-backend-522265251224.us-west1.run.app/health
```

Once confirmed stable, delete the bad revision:

```bash
gcloud run revisions delete BAD_REVISION_NAME --region=us-west1 --project=helio-493120 --quiet
```

## Cutting over from the VPC connector to Direct VPC egress (HEL-1231)

Repo-side change only: the cutover below is run by hand by the driver, with owner confirmation.
Nothing in this repo creates the subnet or shifts traffic. Every `gcloud` flag below was checked
against the installed gcloud (565.0.0) `--help` output. All commands assume
`--project=helio-493120 --region=us-west1`; the service is `helio-backend`.

Background: the service egresses to Cloud SQL (`10.8.0.3`, reserved range
`helio-private-services-range` 10.8.0.0/20) through the Serverless VPC Access connector
`helio-vpc-connector` (e2-micro, min 2 / max 10, 10.9.0.0/28, always-on VMs). Direct VPC egress
(`--network`/`--subnet`, `--vpc-egress=private-ranges-only`) replaces it. Only egress changes:
`DATABASE_URL` (10.8.0.3), app code and image are untouched. The existing "Rolling back a bad
Cloud Run deploy" section below uses `--to-revisions`, which **pins** traffic to a named revision;
see step (e) for what that means here.

### Subnet proposal and non-overlap evidence

Proposal: subnet `helio-run-egress`, us-west1, network `default`, `10.10.0.0/26` (a /26 is the
minimum `--subnet` accepts). `default` is an auto-mode network, so a manual subnet must sit outside
`10.128.0.0/9`. Read-only evidence gathered 2026-10-01:

```bash
gcloud compute networks describe default --project=helio-493120 --format="yaml(autoCreateSubnetworks)"
# autoCreateSubnetworks: true
gcloud compute networks subnets list --project=helio-493120 --filter="region:us-west1"
# default  us-west1  default  10.138.0.0/20  IPV4_ONLY       (the only us-west1 subnet)
gcloud compute networks subnets list --project=helio-493120 --format="value(ipCidrRange)"
# 42 auto subnets, every one 10.128-10.232.x.0/20
gcloud compute addresses list --global --filter="purpose=VPC_PEERING" --project=helio-493120
# helio-private-services-range  10.8.0.0/20  INTERNAL  VPC_PEERING  RESERVED
gcloud compute networks vpc-access connectors describe helio-vpc-connector --region=us-west1 \
  --project=helio-493120 --format="yaml(ipCidrRange,machineType,minInstances,maxInstances,state)"
# ipCidrRange: 10.9.0.0/28, machineType: e2-micro, minInstances: 2, maxInstances: 10, state: READY
gcloud compute routes list --project=helio-493120 --format="value(destRange)"
# 0.0.0.0/0, every auto subnet, 10.9.0.0/28 (connector), 10.8.0.0/24 (private services peering)
```

Overlap check (inputs: the route and subnet lists above plus 10.8.0.0/20 and 10.9.0.0/28):

```python
import ipaddress as ip
c = ip.ip_network("10.10.0.0/26")
others = [l.strip() for f in ("routes.txt", "subnets.txt") for l in open(f) if l.strip()] \
    + ["10.8.0.0/20", "10.9.0.0/28"]
print([o for o in others if c.overlaps(ip.ip_network(o))])        # ['0.0.0.0/0'] (trivial default route)
print(c.subnet_of(ip.ip_network("10.128.0.0/9")))                 # False -> allowed for a manual subnet
```

Only the default route overlaps. The driver should re-run these reads before creating the subnet.

### (a) Create the subnet

Pre-check: `gcloud compute networks subnets describe helio-run-egress --region=us-west1 --project=helio-493120`
must return NOT_FOUND.

```bash
gcloud compute networks subnets create helio-run-egress \
  --network=default --range=10.10.0.0/26 --region=us-west1 --project=helio-493120
```

- VERIFY: `gcloud compute networks subnets describe helio-run-egress --region=us-west1 --project=helio-493120 --format="yaml(ipCidrRange,network,state)"` shows `10.10.0.0/26` on `default`.
- ROLLBACK: `gcloud compute networks subnets delete helio-run-egress --region=us-west1 --project=helio-493120` (only valid while no revision uses it).

### (b) Create a tagged, no-traffic revision on the live image

Do not trust image/revision names in this document; read them live:

```bash
gcloud run services describe helio-backend --region=us-west1 --project=helio-493120 \
  --format="yaml(status.latestCreatedRevisionName,status.traffic,spec.template.metadata.annotations)"
gcloud run services describe helio-backend --region=us-west1 --project=helio-493120 \
  --format="value(spec.template.spec.containers[0].image)"
```

On 2026-10-01 this was revision `helio-backend-00083-7cz`, image `release-v0.8.6-e690399e`, traffic
`latestRevision: true` 100%. Record the revision name as `CONNECTOR_REV`.

Pre-checks: (1) no `cd-backend.yml` run is in flight (`gh run list --workflow=cd-backend.yml --limit 3`);
(2) the live revision is the latest created one (`latestCreatedRevisionName` equals the traffic revision),
otherwise step (d)'s `--to-latest` would promote an unrelated revision.

```bash
gcloud run services update helio-backend \
  --network=default --subnet=helio-run-egress --vpc-egress=private-ranges-only \
  --clear-vpc-connector --no-traffic --tag=direct-egress \
  --region=us-west1 --project=helio-493120
```

`update` changes only the named template fields, so the revision keeps the live image and env
(no new code; v0.8.7 is held). `--clear-vpc-connector` is needed because a revision cannot carry both.

- VERIFY: `gcloud run services describe ... --format="yaml(status.latestCreatedRevisionName,status.traffic)"` shows a new latest revision (record it as `NEW_REV`) tagged `direct-egress` with no percent, and `CONNECTOR_REV` still holding 100%. `gcloud run revisions describe NEW_REV --region=us-west1 --project=helio-493120 --format="yaml(metadata.annotations)"` shows a `run.googleapis.com/network-interfaces` annotation and no `vpc-access-connector`.
- ROLLBACK: nothing serves traffic yet, so there is nothing to undo. Optionally drop the tag: `gcloud run services update-traffic helio-backend --remove-tags=direct-egress --region=us-west1 --project=helio-493120`.

### (c) Verify on the tag URL before any traffic shift

Tag URL (same pattern as the existing tags): `https://direct-egress---helio-backend-s5psdhr47q-uw.a.run.app`.
Set `TAG_URL` to it. With `min-instances=0` the first request cold-starts the revision, which runs Flyway.

1. Health: `curl -fsS "$TAG_URL/health"`.
2. Authenticated DB-backed call. The session cookie is `Secure`/cross-site and unusable from curl, so use a
   Helio personal access token (mint one in the app's API-token settings; `POST /api/tokens` needs a session).
   Unscoped PATs work on the normal authenticated routes; scoped tokens are confined to `/api/hooks/*`.
   ```bash
   curl -fsS -H "Authorization: Bearer $HELIO_PAT" "$TAG_URL/api/dashboards"
   ```
   A 200 with JSON proves the revision reached 10.8.0.3 over Direct VPC egress.
3. Flyway lines in Cloud Logging, scoped to the new revision (read-only). The backend logs JSON
   (`LOG_FORMAT=json`, LogstashEncoder, level renamed to `severity`, logger in `logger_name`; HEL-1128 fixed
   logback silently dropping all output, so also confirm the revision logged anything at all):
   ```bash
   gcloud logging read \
     'resource.type="cloud_run_revision" AND resource.labels.service_name="helio-backend" AND resource.labels.revision_name="NEW_REV" AND jsonPayload.logger_name=~"flyway"' \
     --project=helio-493120 --freshness=1h --limit=20 --order=desc
   ```
   Expect lines such as "Successfully validated N migrations" and "Schema ... is up to date". If empty, broaden to
   `... AND resource.labels.revision_name="NEW_REV"` alone (any log line) and look for startup errors.
4. Anthropic-backed call (cheap: the service pins Haiku 4.5). `POST /api/assistant-conversations/:id/converse`
   is PAT-callable but tier-gated: use an owner/beta token (free tier is rejected, beta has a daily cap). Create a
   conversation, then send one short message:
   ```bash
   CONV=$(curl -fsS -X POST -H "Authorization: Bearer $HELIO_PAT" -H 'Content-Type: application/json' -d '{}' \
     "$TAG_URL/api/assistant-conversations")        # note the returned id
   curl -fsS -X POST -H "Authorization: Bearer $HELIO_PAT" -H 'Content-Type: application/json' \
     -d '{"message":"Reply with the single word ok."}' "$TAG_URL/api/assistant-conversations/<id>/converse"
   ```
   A 200 means the instance reached Anthropic (public egress under `private-ranges-only`). `503` means the
   assistant is unconfigured, not a networking verdict.
5. GCS upload then read (`HELIO_UPLOADS_BACKEND=gcs`). `POST /api/uploads/image` (multipart, field `file`,
   png/jpg/jpeg/gif/webp, max 10 MiB) then the public `GET /api/uploads/image/:id`:
   ```bash
   printf 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==' | base64 -d > /tmp/pixel.png
   curl -fsS -H "Authorization: Bearer $HELIO_PAT" -F "file=@/tmp/pixel.png;type=image/png" "$TAG_URL/api/uploads/image"   # 201 {id,url}
   curl -fsS -o /tmp/pixel-back.png -w '%{http_code} %{content_type}\n' "$TAG_URL/api/uploads/image/<id>"
   ```
   Expect 200 `image/png`. The upload leaves one small object in `helio-uploads-prod`; acceptable, delete if desired.

- ROLLBACK for all of (c): nothing to do; traffic is unaffected. If any check fails, stop and treat it per the
  rollback criteria below (the tagged revision can simply be left unrouted).

### (d) Shift traffic

```bash
gcloud run services update-traffic helio-backend --to-latest --region=us-west1 --project=helio-493120
```

`--to-latest`, not `--to-revisions=NEW_REV=100`: `--no-traffic` pinned the service to `CONNECTOR_REV`, and a
by-name pin would leave it pinned so every later CD deploy creates a revision that gets no traffic.

- VERIFY: `gcloud run services describe helio-backend --region=us-west1 --project=helio-493120 --format="yaml(status.traffic)"` shows an entry with `latestRevision: true` and `percent: 100` (the stale `cutover-verify` tag entry may remain), and `curl -fsS https://helio-backend-s5psdhr47q-uw.a.run.app/health` passes.
- ROLLBACK: step (e).

### (e) Rollback

Instant (valid only while the connector still exists, and moot if step (d)'s `--to-latest` has not run yet,
because traffic is then still pinned to `CONNECTOR_REV`):

```bash
gcloud run services update-traffic helio-backend --to-revisions=CONNECTOR_REV=100 \
  --region=us-west1 --project=helio-493120
```

This **pins** traffic by revision name. While pinned, any CD deploy creates a revision that receives NO traffic,
so always follow with the fix-forward that restores latest-routing. The fix-forward relies on `--clear-network`
in the same command as `--vpc-connector`:

```bash
gcloud run services update helio-backend \
  --vpc-connector=helio-vpc-connector --clear-network --vpc-egress=private-ranges-only \
  --no-traffic --tag=rollback-verify --region=us-west1 --project=helio-493120
# verify via https://rollback-verify---helio-backend-s5psdhr47q-uw.a.run.app (same checks as step (c) 1-2)
gcloud run services update-traffic helio-backend --to-latest --region=us-west1 --project=helio-493120
gcloud run services describe helio-backend --region=us-west1 --project=helio-493120 --format="yaml(status.traffic)"
```

VERIFY: traffic shows `latestRevision: true` at 100%. If the connector was already deleted, re-provision it first
(see below). Rollback is justified by: subnet IP exhaustion (first fix: a larger subnet, not a rollback), a Direct VPC
egress feature gap or regional limit, or a measured regression attributable to direct egress. Traffic growth alone is
not a reason. Re-provision command (live-verified settings):

```bash
gcloud compute networks vpc-access connectors create helio-vpc-connector \
  --network=default --region=us-west1 --range=10.9.0.0/28 \
  --machine-type=e2-micro --min-instances=2 --max-instances=10 --project=helio-493120
```

### (f) After the validation window: delete the connector

Only after the owner-agreed validation window with prod healthy on direct egress and no rollback criterion met:

```bash
gcloud compute networks vpc-access connectors delete helio-vpc-connector --region=us-west1 --project=helio-493120
```

- VERIFY: the E2 Instance Core billing line drops to $0; `connectors list` no longer shows it.
- ROLLBACK: the re-provision command above (then the fix-forward in (e)).
- Post-cutover CD check: after the next `cd-backend.yml` deploy, `gcloud run revisions describe <new revision> --format="yaml(metadata.annotations)"` must show the `run.googleapis.com/network-interfaces` annotation and no `run.googleapis.com/vpc-access-connector`.

### CD trace (design Decision 6)

`cd-backend.yml` calls `google-github-actions/deploy-cloudrun@v3` with `image` and `flags`
(`--update-env-vars`, `--update-secrets`, `--max-instances=2`, `--no-cpu-throttling`; no network flags), which the action passes to
`gcloud run deploy`. `gcloud run deploy` carries forward template settings it is not told to change. Empirical evidence:
live revision 00083 was created by `helio-github-sa` via CD and still carries the `vpc-access-connector` and egress
annotations. Conclusion: a CD deploy preserves direct egress and cannot reintroduce the connector. No CD change;
the post-cutover describe check above is the residual verification.

### Pre-existing oddities (noted, not fixed here)

- A stale `cutover-verify` tag points at revision 00055.
- The template still carries a stale `run.googleapis.com/cloudsql-instances` annotation from the pre-HEL-749 path.

## Always-allocated CPU: `--no-cpu-throttling` (HEL-1245)

Both deploy paths (`.github/workflows/cd-backend.yml` `flags`, and `infra/deploy-backend.sh`) pass
`--no-cpu-throttling`, so Cloud Run allocates CPU for the instance's whole lifetime rather than only while a
request is in flight.

**Why.** The backend does real work between requests: the pipeline scheduler tick, the dataset-write auto-run
debounce, and the product-event rollups all run in-process on timers. With request-based CPU allocation
(throttling on, the default) the container is frozen between requests, so those timers stall and then fire
together on thaw. REST-source scheduled runs were intermittently failing with
`Response entity was not subscribed after 1 second` because Pekko's 1s subscription timer fired on thaw before
the driver's continuation ran. See HEL-1245 for the evidence.

**Billing trade-off.** Always-allocated CPU is billed for the full instance lifetime, not just request time, so
cost rises. The owner accepted this. Note `--min-instances=0` is unchanged: with no instance alive nothing runs, so
scheduled runs still depend on an instance existing (for example kept warm by traffic).

**Prod verification.** The flag only takes effect once deployed. Confirm with
`gcloud run services describe helio-backend --region=us-west1 --project=helio-493120` and check the template shows
`cpu-throttling: false` (annotation `run.googleapis.com/cpu-throttling: 'false'`).

**Guard.** `npm run check:cloud-run-cpu` (CI and pre-commit) fails if either file loses the flag.

## Container memory: `--memory=3Gi` (HEL-1961, HEL-578)

Both backend deploy paths (`.github/workflows/cd-backend.yml`'s `flags:` and `infra/deploy-backend.sh`) pass `--memory=3Gi` (with
`--cpu=1`, which Cloud Run allows up to 4 GiB). The `Dockerfile` sets `-XX:MaxRAMPercentage=50.0` and
`-XX:InitialRAMPercentage=33.3`, so the JVM heap is 1,536 MB (initial 1,024 MB), the same as the 2 GiB at 75% it replaces.
The default-limit REST read pools are sized on that heap: a 384 MB parse pool and a 256 MB body pool (`SourceReadLimits`). Before
HEL-1961 the container was 1 GiB (768 MB heap).

HEL-578 raised the container from 2 GiB to 3 GiB without raising the heap, because the object-format parse layer decodes a Parquet
object in a short-lived child JVM (`-Xmx256m`, 64 MiB direct, 96 MiB metaspace, 32 MiB code cache, a 128 MiB zstd window, stacks and
libraries: a 640 MiB ceiling, 158 MiB measured on an honest file and 292 MiB on a hostile one). At 2 GiB the 512 MiB outside the heap had to hold
all of the parent's own non-heap memory too, so a child did not fit and the kernel would have killed the container; at 3 GiB the
parent keeps 896 MiB outside the heap with a child running. Cloud Run carries a revision's memory to later revisions unless a deploy
changes it, so the value reaches production with the next release through the workflow that actually deploys; nothing was
changed in production by this change. **Guard.** `npm run check:cloud-run-cpu` (CI and pre-commit) fails if either file lacks exactly
one `--memory=3Gi`, if the two differ, or if the memory times the Dockerfile's `MaxRAMPercentage` is not 1,536 MiB, so neither can move
alone. Cost: a larger billed instance (3 GiB instead of 2 GiB).

## Client address keying: `RATE_LIMIT_TRUSTED_PROXY_HOPS` (HEL-837)

Requests with no resolving credential, and the sign-up, sign-in and Google start routes, are limited per client address. On Cloud Run
the address is read from `X-Forwarded-For`: the entry `N` from the END of the joined header, where `N` is `RATE_LIMIT_TRUSTED_PROXY_HOPS`
(`1` in both deploy paths). That Cloud Run appends exactly one entry, the connecting address, is an ASSUMPTION: Google does not
document it for direct `run.app` traffic, and the check below is what verifies it. Values: `1`..`5`; unset or `0` uses the TCP peer off
Cloud Run (loopback and private peers are never limited), and on Cloud Run (`K_SERVICE` set) disables per-address limits with one ERROR at
start-up; `off` turns per-address limits off (WARN at start-up).
The count changes only if a proxy is added in front of Cloud Run (a load balancer adds two entries): set it to match, then check as below.

**Post-deploy check** (after any deploy, and after any change to the count). The addresses below are public, forged on purpose.

1. Logs: search Cloud Logging for `RATE_LIMIT_TRUSTED_PROXY_HOPS` in the new revision's start-up logs (a working setting logs nothing; a
   missing, invalid or `off` setting logs one line naming the variable, never an address), and for `Client address topology confirmed`
   within about 10 minutes of normal traffic. There must be no ERROR. `N` counts from the END of the header. An ERROR `shorter than ...`
   means the count is too HIGH (it reaches past the proxy's entries, or the proxy sends no header). A WARN `more entries than ...` or an
   ERROR `at least half of the last N requests` (read `longer`) means a proxy was added, so the count is too LOW; a flood of padded
   requests looks the same. An ERROR `the trusted X-Forwarded-For entry is not a public address` means the count may be wrong (it
   lands on a private or malformed entry); such requests are not limited. A confirmed line never cancels an ERROR.
2. Key check, from network A (use `curl -4`): send empty-body `POST /api/auth/register` requests until TEN IN A ROW are `429` (an
   empty-body sign-up that is not limited answers `401`). It is a FAILURE if ten in a row are not reached by 100 calls (about 30 calls
   on one instance, 50-70 on two: 20 sign-ups per hour per instance, then ten refusals). No account is created; this uses A's sign-up
   budget for an hour. Not reaching it means the key is wrong or limits are off.
3. Forged entries, from A again: send ten more, each with a different forged PUBLIC `X-Forwarded-For` (for example
   `198.51.100.1`, `198.51.100.2`, ...). All ten must be `429`. Any other status (normally `401`) means the key follows an entry the
   caller supplies: the count is too HIGH (or the proxy sends no header). Repeat once before deciding on `off`: a new instance may
   have started with an empty budget.
4. From network B (another connection, such as a phone off Wi-Fi), send ten of the same requests: NONE may be `429`. A `429` means
   everyone shares one key, an address a proxy in front of Cloud Run added: the count is too LOW (a proxy was added).

If a failure persists, set the correct count; as a last resort set `RATE_LIMIT_TRUSTED_PROXY_HOPS=off`, which keeps every other limit and
drops only the per-address ones. Lengths alone are not proof: only steps 2 to 4 test the key.

The log lines carry counts only (configured, shortest, longest, requests, longer, limited), never an address. An MFA sign-in costs two
`sign_in` units (password step, then code step).

## Rolling back a bad Firebase Hosting deploy

Firebase Hosting keeps a full history of deploys and supports one-click rollback.

1. Go to the [Firebase console](https://console.firebase.google.com/project/helio-493120/hosting/sites)
2. Click the **Hosting** tab → **Release history**
3. Find the last good release and click **Rollback**

That's it — no rebuild required, Firebase re-serves the previous bundle instantly.

## MCP connector: `VITE_MCP_ORIGIN` and the `helio-mcp` service (HEL-1709)

The consent page at `/connect/mcp` talks to the separate `helio-mcp` Cloud Run service
(`https://mcp.helioapp.dev`; deploy and setup steps in `helio-mcp/README.md`, script
`infra/deploy-mcp.sh`).

- **`VITE_MCP_ORIGIN`** (build-time, set in `.github/workflows/cd-frontend.yml` to
  `https://mcp.helioapp.dev`) is the only origin the consent page reads pending requests from and
  posts the new token to. Unset, the page reports that connectors are unavailable and mints nothing.
- `frontend/firebase.json` sends `Content-Security-Policy: frame-ancestors 'none'` and
  `X-Frame-Options: DENY` for `/connect/**`, and the service worker never answers `/connect/*`
  navigations from its precache (`pwaConfig.ts`), so those headers always apply.
- The `helio-mcp` service is deployed separately from the backend and the frontend; a frontend
  release does not deploy it, and rolling back one does not roll back the other.

## Frontend security headers and CSP reports (HEL-1859)

`frontend/firebase.json` serves every route with: an enforced `Content-Security-Policy: frame-ancestors 'none'`,
`X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`, `Referrer-Policy: strict-origin-when-cross-origin` (`no-referrer` on
the pages whose URL carries a token: share viewer, connector completion, email verification, password reset, OAuth callback; the list is
`frontend/src/hosting/tokenPages.json`), a `Permissions-Policy` (camera, microphone, geolocation, payment, usb off; clipboard and
fullscreen untouched) and the full content policy in **`Content-Security-Policy-Report-Only`** (it is NOT enforced: enforcing is
HEL-2167). Firebase applies every matching block in order and the last value of a key wins, so the global `**` block is first.
CI (`npm run check:hosting-headers`, after the build) and the frontend deploy (right after Build, before the artifact image is
pushed) fail when a header is missing or weakened, a script hash does not match the built html, or `VITE_API_BASE_URL` /
`VITE_MCP_ORIGIN` are not in `connect-src`. The script hashes in `firebase.json` are of the inline scripts in the four html files:
after editing one, run `npm --prefix frontend run build` and `node scripts/check-hosting-headers.mjs --print-hashes` and paste the list.
The check also refuses any HTML element in those four pages that is not in `ALLOWED_ELEMENTS` (`scripts/lib/hosting-headers.cjs`): a new element
must be added there (only if it cannot run script), and every script must load from a path on the site itself (`/...`).

**Order of a release: backend first, then frontend.** The policy reports to `https://api.helioapp.dev/api/csp-reports`; a frontend
released before the backend that has that route has its early reports refused (they are lost, nothing else breaks).

### Post-deploy check (run after the frontend deploy)

Each line must print the expected value. `-D -` prints the headers; `-o /dev/null` drops the body.

```bash
H=https://helioapp.dev
for p in / /home /dashboards/x /privacy /terms /connect/mcp /sw.js; do
  echo "== $p"; curl -s -o /dev/null -D - "$H$p" | grep -i -E '^(content-security-policy|x-frame-options|x-content-type-options|referrer-policy|permissions-policy)'
done
# expect for each: content-security-policy: frame-ancestors 'none'; content-security-policy-report-only: default-src 'self'; ...
#   x-frame-options: DENY; x-content-type-options: nosniff; referrer-policy: strict-origin-when-cross-origin; permissions-policy: camera=(), ...
for p in "/dashboards/x/panels?token=t" /verify-email /reset-password /connectors/complete /auth/callback; do
  echo "== $p"; curl -s -o /dev/null -D - "$H$p" | grep -i '^referrer-policy'
done
# expect exactly: referrer-policy: no-referrer   (once. If it prints strict-origin-when-cross-origin, live hosting resolves
# one key from two blocks FIRST-wins, not last-wins: move the global block after the token blocks and re-run; design.md D1.)
curl -s -o /dev/null -D - "$H/connect/mcp" | grep -i -E '^(content-security-policy|x-frame-options)'   # unchanged from before
curl -s -o /dev/null -w '%{http_code}\n' -X POST -H 'Content-Type: application/csp-report' --data '{}' https://api.helioapp.dev/api/csp-reports   # 204
```

### Reading the reports

Logs only: no table, no read endpoint. One JSON line per violation, message `csp_violation`, fields `cspDirective`,
`cspBlocked` (a keyword such as `inline`, `eval`, `data`, or the blocked origin only), `cspRoute` (a fixed route pattern or `other`),
`cspDisposition` (`report`/`enforce`) and `cspLikelySource` (`extension` or `page`). Cloud Logging query:

```
resource.type="cloud_run_revision" resource.labels.service_name="helio-backend"
jsonPayload.message="csp_violation" jsonPayload.cspLikelySource="page"
```

Group by `jsonPayload.cspDirective` and `jsonPayload.cspBlocked`. At most 60 lines a minute per instance are written; the first
report over that in a minute writes one WARN `csp_violation_budget_reached`, so a burst of that line means reports were dropped.
Each client address may also post at most `CSP_REPORT_IP_LIMIT` reports (default 20) per 60 s: the 21st gets `429` with `Retry-After`
and writes no `csp_violation` line, which browsers ignore (every other answer stays `204`). The count is HEL-837's per-address
resolution (`RATE_LIMIT_TRUSTED_PROXY_HOPS`), is spent before the body is read, and is separate from the anonymous, sign-up, sign-in and
Google start budgets. A refusal writes one WARN a window, `Address limit 'csp_report' refused its first request of a window` (no
address). The topology line's `limited=` also sums those first refusals although report requests are never in its `requests=`.
**Browser-extension noise:** an extension that injects inline code reports `inline` against the page itself and cannot be told
apart by one line; the filter above removes extension schemes. The rule: Helio's own code raises zero violations in the e2e walk
(`e2e/hel1859-security-headers*.spec.ts`), so a `page` violation seen in the logs is either a real regression (reproduce it in a clean
browser profile) or an extension. Anyone can post a forged report: the lines are bounded and carry only enumerated values, but they
are hints, not evidence. Privacy: nothing of a report but those five values is logged (no URL path, query, referrer, script sample,
IP address, user id or user agent).

### Enforcing later (HEL-2167)

HEL-2167 moves the Report-Only value into the enforcing `Content-Security-Policy`. That is more than a header move: the check and
several tests are written for today's shape and must change with it, and an installed service worker keeps replaying the old
headers until `app.html` changes (also on a rollback). The complete checklist is below, and the same text is in
`openspec/changes/archive/2026-12-16-frontend-security-headers/design.md` ("What HEL-2167 must change to enforce").

1. **Read the reports first** (query above): enforce only after a full week of `cspLikelySource="page"` lines is empty or fully
   explained. Extension noise: a content script that injects inline code reports `inline` against the page itself; reproduce a
   line in a clean browser profile, and compare with the e2e walk (zero violations for Helio's own code). Never read a report as
   evidence of an attack: anyone can post one.
2. **Which key moves:** in `frontend/firebase.json`, block `source: "**"`, the value of `Content-Security-Policy-Report-Only`
   moves into `Content-Security-Policy`, joined with `frame-ancestors 'none'` in ONE value (`<policy>; frame-ancestors 'none'`);
   the `Content-Security-Policy-Report-Only` entry is removed (or kept at the same value to keep reporting while enforcing). The
   `/connect/**` block sets `Content-Security-Policy` alone, so it must carry the full joined value too or drop that key.
3. **The policy string** is that Report-Only value, byte for byte (its four script hashes are recomputed from `dist` by
   `scripts/check-hosting-headers.mjs`; never hand-copy a hash). Do not change it in the same release.
4. **Checks and tests.** In `scripts/check-hosting-headers.mjs`, setting `REPORT_ONLY = false` ALONE only turns off the assertion
   that the enforcing header is exactly `frame-ancestors 'none'`: nothing then checks the enforcing header at all (a config with no
   content policy enforced, or an enforced `script-src * 'unsafe-inline'`, passes), and a config that removes the Report-Only header
   fails with "Content-Security-Policy-Report-Only is missing". HEL-2167 must therefore: (a) add an assertion that, on every route
   type, the enforcing header is the joined policy with `frame-ancestors 'none'`; (b) make the "Report-Only is missing" failure
   conditional on `REPORT_ONLY`; (c) read the policy for the directive, hash, origin (`connect-src`, `report-uri`) and `form-action`
   checks from the enforcing header instead of Report-Only; (d) add selftest mutations for these (`scripts/check-hosting-headers.selftest.mjs`,
   whose "the content policy enforced" case must be replaced). Two gaps of today's check belong in the same change: it reads the
   policy's content on `/home` only (a later block with a looser policy for one route type passes, so check every route type), and
   it accepts an empty `Permissions-Policy` value (require a non-empty one, ideally the exact value). Tests that assert today's shape and fail until changed:
   `frontend/src/hosting/hostingHeaders.test.ts` (enforcing header exactly `frame-ancestors 'none'`, Report-Only defined, the policy read from
   Report-Only, "is not also enforced") and `frontend/src/landing/verifyEmailHeaders.test.ts` (enforcing header exactly
   `frame-ancestors 'none'`, the preview's report origin read from the Report-Only header). The header-equality assertions in
   `e2e/hel1859-security-headers.spec.ts` compare the served headers with `firebase.json`, so they follow it unchanged; the walks
   (`securitypolicyviolation` fires in both modes) are reused, but once enforced "no violation" means "nothing is blocked", so run them. If Report-Only is kept beside the enforced policy, each violation is reported twice (two of the 20 reports per address), and the report-delivery test in `e2e/hel1859-security-headers.spec.ts` ("a report reaches the API origin...") then fails, because it expects exactly one report; adjust it or drop the Report-Only header. The font script test (`frontend/src/landing/fontPromotePlugin.test.ts`) reads the policy from whichever header holds `script-src`, so it needs no change.
5. **Installed service workers:** the precache is keyed on the CONTENT of `app.html`, not on headers, and a worker answers
   navigations with the headers stored with the precached copy, so a header-only change does not reach installed users. Change
   `app.html` in that release (or fold the header block into the precache revision) and test that a controlled page is served the
   new header after the update.
6. **Local `http:` images:** `img-src https:` makes a panel image typed as `http://...` a violation (Chrome upgrades it to https
   today); enforcing blocks one that cannot be upgraded. Check the logs for `img-src` with an `http` host before enforcing.
7. **`form-action`** stays out (the MCP consent form is redirected to client-chosen hosts, and Chromium applies `form-action` to the
   redirect); the check fails if it appears without that decision being revisited.
8. **Roll back** by moving the value back to `Content-Security-Policy-Report-Only` (leaving `frame-ancestors 'none'` alone in the
   enforcing header), reverting the check and test changes of item 4, and deploying the frontend. That alone does not reach users with
   an installed worker: it keeps replaying the headers stored with its precached `app.html`, so those users stay on the enforced policy.
   The rollback release needs a NEW change to the content of `app.html`, different from the enforcing release's and from every version
   already shipped with the enforced header, or a precache
   revision that includes the headers. Nothing in the backend changes.

## Publishing helio-mcp to npm (HEL-1561)

The stdio server is published as the npm package `helio-mcp` (user-facing docs: `docs/helio-mcp-npm.md`). It is
versioned independently of the app (semver; first version `0.1.0`) and published by
`.github/workflows/publish-helio-mcp.yml` on a `helio-mcp-v<version>` tag, a namespace that cannot collide with the
app's `v*` release tags (`npm run check:workflow-tag-namespaces` proves it in CI). No release, CD or MCP deploy runs.

One-time setup (the owner): add an npm automation token as the repository secret `NPM_TOKEN`, and confirm the
production API origin `https://api.helioapp.dev` (the package's default base URL).

To release:

1. Bump `version` in `helio-mcp/package.json` in a PR and merge it.
2. Tag the merge commit and push: `git tag helio-mcp-v<version> <merge-sha> && git push origin helio-mcp-v<version>`.
3. The workflow refuses to publish unless the tag version equals `package.json`'s `version` and the commit is on
   `main`; then it runs typecheck, tests and the tarball check (`npm run check:helio-mcp-pack`) and runs
   `npm publish --provenance --access public`. A failed run publishes nothing; a version already on npm cannot be
   republished, so bump again.

Provenance needs the public repository and the `repository` field in `helio-mcp/package.json`. If it fails, drop the
one `--provenance` flag in the workflow.

## When to use each

| Scenario                                   | Action                                       |
| ------------------------------------------ | -------------------------------------------- |
| Bad backend deploy (app crash, DB errors)  | Cloud Run traffic split to previous revision |
| Bad frontend deploy (broken UI, JS errors) | Firebase console rollback                    |
| Both broken after a release                | Roll back backend first, then frontend       |
