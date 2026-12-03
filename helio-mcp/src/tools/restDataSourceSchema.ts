/**
 * Zod schema for `create_rest_data_source` (`write.ts`), split into its own small module —
 * mirrors `metricSchemas.ts`'s extraction precedent — so a unit test can import just this
 * narrow surface without pulling `write.ts`'s full ~20-tool Zod-schema surface into the
 * compile graph (pathologically expensive under this repo's root `tsconfig.json`/ts-jest
 * combination — see `write.test.ts`).
 *
 * HEL-982: `queryParams` accepts either the legacy object encoding (unique keys) OR the ordered
 * `{name, value}[]` array encoding the backend now emits and dual-reads (HEL-844). The array
 * branch is listed first (design.md D2) purely so a malformed-array error message points at the
 * array branch; the two branches are structurally disjoint (an object's values are strings, an
 * array's elements are `{name, value}` objects) so branch order has no effect on which inputs
 * are accepted. Neither branch is transformed — see `helioApi.ts`/`pipelinesHandlers.ts` D3.
 *
 * HEL-828 design.md Decision 4: this schema carries NO `url`/credential field that is ever
 * forwarded to the backend — `connectorId` is required, everything else is an optional
 * REST-request shaping field. The exported schema is `.strict()` (skeptic-final-1.md round 1):
 * ANY unrecognized key — not just the 5 named ones below — fails the parse, so a caller
 * instructed to "pass the API key inline" has nowhere to put it, under any name, and a bare
 * `url` is rejected rather than silently discarded.
 *
 * Evaluation-1.md (cycle 2): a caller instructed to "pass the API key inline" doesn't merely
 * get silently ignored — `auth`/`apiKey`/`token`/`password`/`credential` are explicit,
 * always-rejecting fields on this schema, so the tool call FAILS LOUDLY with a message naming
 * `connectorId` as the correct way to supply credentials. Silently stripping an unrecognized
 * key (Zod's default `z.object` behavior) would let an agent believe it configured auth when
 * it did not, and the source would silently fail to authenticate later, far from the actual
 * mistake — the same defect class as HEL-843's `jsonPath` silent-failure bug. These 5 named
 * refines are kept even under `.strict()` (a known key still reaches its own `.refine` before
 * the unknown-key check runs) because they give a better, connectorId-naming error message than
 * `.strict()`'s generic "unrecognized key" error would for the obvious names.
 */

import { z } from "zod";
import { rejectCredentialField } from "./credentialDenylist.js";

const CREDENTIAL_REJECT_OPTS = {
  toolName: "create_rest_data_source",
  alternative: "Pass connectorId instead.",
};

// HEL-982 design.md D2: array branch first (error-message steering only -- the two branches are
// structurally disjoint). `.strict()` on the pair object rejects `{name, value, extra}` loudly
// rather than silently narrowing, matching this schema's existing loud-rejection posture.
const queryParamPairSchema = z.object({ name: z.string(), value: z.string() }).strict();
const queryParamsInputSchema = z.union([
  z.array(queryParamPairSchema),
  z.record(z.string(), z.string()),
]);

// HEL-1013: a discriminated union on `style`, each variant `.strict()` so an unknown key inside `pagination` fails
// loudly (the backend rejects it too). Bounds mirror the backend validation and `schemas/sources`.
const maxRequestsSchema = z.number().int().min(1).max(100);
const nameSchema = z.string().min(1);
export const restPaginationSchema = z.discriminatedUnion("style", [
  z.object({ style: z.literal("link"), maxRequests: maxRequestsSchema.optional() }).strict(),
  z
    .object({
      style: z.literal("next_url"),
      nextUrlPath: nameSchema,
      maxRequests: maxRequestsSchema.optional(),
    })
    .strict(),
  z
    .object({
      style: z.literal("cursor"),
      cursorPath: nameSchema,
      cursorParam: nameSchema,
      maxRequests: maxRequestsSchema.optional(),
    })
    .strict(),
  z
    .object({
      style: z.literal("page"),
      pageParam: nameSchema.optional(),
      startPage: z.number().int().min(0).max(1000000).optional(),
      pageSizeParam: nameSchema.optional(),
      pageSize: z.number().int().min(1).max(10000).optional(),
      maxRequests: maxRequestsSchema.optional(),
    })
    .strict(),
  z
    .object({
      style: z.literal("offset"),
      limit: z.number().int().min(1).max(10000),
      offsetParam: nameSchema.optional(),
      limitParam: nameSchema.optional(),
      maxRequests: maxRequestsSchema.optional(),
    })
    .strict(),
]);

// HEL-597: `.strict()` so an unknown key inside `rateLimit` fails loudly (the backend rejects it too). Bounds mirror
// the backend validation and `schemas/sources`.
export const restRateLimitSchema = z
  .object({
    maxRetries: z.number().int().min(0).max(10).optional(),
    maxWaitSeconds: z.number().int().min(1).max(120).optional(),
    retryOn503: z.boolean().optional(),
    minIntervalMs: z.number().int().min(0).max(60000).optional(),
  })
  .strict();

/** HEL-1012: per-source row cap (default 1000, ceiling 25000) and 2xx body limit (default 8 MiB, ceiling 16 MiB); bounds mirror the backend, which
 *  rejects anything out of range with a 400 and never clamps. */
export const rowCapSchema = z.number().int().min(1).max(25000);
export const maxResponseBytesSchema = z.number().int().min(1).max(16777216);

export const createRestDataSourceInputSchema = {
  name: z.string().min(1),
  connectorId: z
    .string({
      // zod 3 `required_error`: the custom message only for a missing value; a wrong type keeps zod's default.
      error: (issue) =>
        issue.input === undefined
          ? "connectorId is required — call list_connectors to obtain one, or create_connector " +
            "if none exist yet."
          : undefined,
    })
    .min(1, {
      message:
        "connectorId is required — call list_connectors to obtain one, or create_connector " +
        "if none exist yet.",
    }),
  endpoint: z.string().optional(),
  method: z.string().optional(),
  queryParams: queryParamsInputSchema.optional(),
  headers: z.record(z.string(), z.string()).optional(),
  body: z.string().optional(),
  bodyContentType: z.string().optional(),
  rootSelector: z.string().optional(),
  pagination: restPaginationSchema.optional(),
  rateLimit: restRateLimitSchema.optional(),
  rowCap: rowCapSchema.optional(),
  maxResponseBytes: maxResponseBytesSchema.optional(),
  // Explicit, always-rejecting fields (evaluation-1.md cycle 2) — loud, not silent, with a
  // connectorId-naming message better than .strict()'s generic unrecognized-key error.
  auth: rejectCredentialField("auth", CREDENTIAL_REJECT_OPTS),
  apiKey: rejectCredentialField("apiKey", CREDENTIAL_REJECT_OPTS),
  token: rejectCredentialField("token", CREDENTIAL_REJECT_OPTS),
  password: rejectCredentialField("password", CREDENTIAL_REJECT_OPTS),
  credential: rejectCredentialField("credential", CREDENTIAL_REJECT_OPTS),
};

// .strict() (skeptic-final-1.md round 1): closes the gap the 5-name denylist above leaves open
// — an unlisted credential-shaped key (e.g. secret/bearer/authorization/apiSecret/accessToken)
// or a bare url is now rejected too, not silently dropped.
export const createRestDataSourceSchema = z.object(createRestDataSourceInputSchema).strict();

/** HEL-597: the REST source tool description's `rateLimit` paragraph. */
export const REST_RATE_LIMIT_DESCRIPTION =
  "`rateLimit` (HEL-597) tunes how a pipeline run, dry run, source sample or pipeline preview copes with a rate-limited API: " +
  "`{maxRetries?, maxWaitSeconds?, retryOn503?, minIntervalMs?}`. By default (also when omitted) an HTTP 429 is retried up to 3 times, " +
  "honoring `Retry-After` (or exponential backoff with jitter), for at most 60 s of waiting per request, and never past a paged read's 120 s budget; " +
  "an exhausted or refused retry fails with a curated message. `maxRetries: 0` turns retrying off, `retryOn503: true` also retries 503, and " +
  "`minIntervalMs` spaces the starts of one read's requests (it paces a single read; concurrent runs are not coordinated). " +
  "Creating, inferring, testing and previewing the source never retry or throttle.";

/** HEL-1012: the REST source tool description's `rowCap` / `maxResponseBytes` paragraph. */
export const REST_READ_LIMITS_DESCRIPTION =
  "`rowCap` (HEL-1012, 1..25000, default 1000) raises how many rows a pipeline run reads from this source; a run cut at the cap reports it on " +
  "`truncatedReads[].rowCap`. `maxResponseBytes` (1..16777216, default 8 MiB) raises the largest single response body the source accepts; a " +
  "value above the default also refuses a body holding more than 750,000 JSON values, and only one such large read runs at a time per server " +
  "(a busy server fails the read: retry shortly). A value out of range is a 400, never clamped.";
