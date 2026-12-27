// HEL-604: an incoming webhook source and its ingest token, mirroring schemas/sources/webhook-*.schema.json.
// `dataSource.ts` re-exports the config.

/** HEL-606: what a delivery does to the stored rows. */
export type WebhookSyncMode = "replace" | "incremental";

/** The source's config. It holds no secret. */
export interface WebhookSourceConfig {
  /** Dot-separated path to the rows inside each delivery; absent means the whole body. */
  rootSelector?: string;
  /** Present only when deliveries add their rows; absent means each delivery replaces them. */
  syncMode?: "incremental";
}

/** What the source holds now. `droppedRows` counts the older rows dropped since the last replacing delivery. */
export interface WebhookStoredRows {
  rowCount: number;
  byteCount: number;
  droppedRows: number;
  lastDroppedAt?: string;
}

/** `GET /api/data-sources/:id/ingest-token`. Never the token or its hash. */
export interface WebhookTokenStatus {
  active: boolean;
  createdAt?: string;
  lastUsedAt?: string;
  lastDelivery?: { receivedAt: string; rowCount: number };
  /** Always sent by this server; optional so a page served against an older one still renders. */
  stored?: WebhookStoredRows;
}

/** The 201 of a token create: the only response that carries the token. */
export interface WebhookTokenCreated {
  token: string;
  createdAt: string;
}

/** The row cap of a source in `incremental` mode, as the server enforces it (`StoredRowsCap.Default`). */
export const WEBHOOK_STORED_ROW_CAP = 10_000;

export const WEBHOOK_REPEAT_NOTE =
  "If a sender repeats a delivery, for example after a timeout, its rows are added twice.";

export const WEBHOOK_CAP_NOTE = `Keeps the newest rows, up to ${WEBHOOK_STORED_ROW_CAP.toLocaleString("en-US")}; fewer when the rows are large.`;
