// HEL-604: an incoming webhook source and its ingest token, mirroring schemas/sources/webhook-*.schema.json.
// `dataSource.ts` re-exports the config.

/** The source's config. It holds no secret. */
export interface WebhookSourceConfig {
  /** Dot-separated path to the rows inside each delivery; absent means the whole body. */
  rootSelector?: string;
}

/** `GET /api/data-sources/:id/ingest-token`. Never the token or its hash. */
export interface WebhookTokenStatus {
  active: boolean;
  createdAt?: string;
  lastUsedAt?: string;
  lastDelivery?: { receivedAt: string; rowCount: number };
}

/** The 201 of a token create: the only response that carries the token. */
export interface WebhookTokenCreated {
  token: string;
  createdAt: string;
}
