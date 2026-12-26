// HEL-604: an incoming webhook source and its credential, mirroring schemas/sources/webhook-*.schema.json.
// `dataSource.ts` re-exports the config.

/** HEL-2271: a service that signs its deliveries. */
export type WebhookService = "github" | "stripe";

/** The source's config. It holds no secret. */
export interface WebhookSourceConfig {
  /** Dot-separated path to the rows inside each delivery; absent means the whole body. */
  rootSelector?: string;
  /** HEL-2271: set at create for a signed source; absent means the source takes an ingest token. */
  service?: WebhookService;
}

/** What became of the last verified delivery of a signed source. */
export interface WebhookLastResult {
  result: "stored" | "setup_check" | "refused";
  at: string;
  /** For `refused`: the fixed text the sender got. */
  reason?: string;
}

/** `GET /api/data-sources/:id/ingest-token`, for both kinds. Never a token, a secret or a hash. */
export interface WebhookTokenStatus {
  active: boolean;
  createdAt?: string;
  lastUsedAt?: string;
  lastDelivery?: { receivedAt: string; rowCount: number };
  lastResult?: WebhookLastResult;
  /** When a delivery was last refused by the per-source limit. */
  lastLimitedAt?: string;
}

/** The 201 of a token create: the only response that carries the token. */
export interface WebhookTokenCreated {
  token: string;
  createdAt: string;
}

/** The 201 of setting a signing secret. `secret` is present only when Helio made it, and only here. */
export interface WebhookSigningSecretStored {
  createdAt: string;
  secret?: string;
}
