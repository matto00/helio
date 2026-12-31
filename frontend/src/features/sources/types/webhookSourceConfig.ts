// HEL-604: an incoming webhook source and its credential, mirroring schemas/sources/webhook-*.schema.json.
// `dataSource.ts` re-exports the config.

/** HEL-2271: a service that signs its deliveries. */
export type WebhookService = "github" | "stripe";

/** HEL-606: what a delivery does to the stored rows. */
export type WebhookSyncMode = "replace" | "incremental";

/** HEL-609: which of two rows with one key is kept. */
export type WebhookRowKeep = "first" | "last";

export interface WebhookRowKey {
  /** Column names as flattened, e.g. `data.object.id`. */
  columns: string[];
  keep: WebhookRowKeep;
}

/** HEL-609: what a row key and the skip setting left out, replaced or could not compare. */
export interface WebhookDedupeStatus {
  leftOutRows: number;
  replacedRows: number;
  rowsWithoutKey: number;
  repeatedDeliveries: number;
  deliveriesWithoutId: number;
  /** Since when delivery ids are remembered; present only while repeats are skipped. */
  repeatsKnownSince?: string;
  /** The last delivery that added nothing because its rows or id were known. */
  lastUnchangedAt?: string;
  /** HEL-2320: the key columns that have never had a value, while the source holds rows. */
  keyColumnsWithoutValue?: string[];
}

/** The source's config. It holds no secret. */
export interface WebhookSourceConfig {
  /** Dot-separated path to the rows inside each delivery; absent means the whole body. */
  rootSelector?: string;
  /** Present only when deliveries add their rows; absent means each delivery replaces them. */
  syncMode?: "incremental";
  /** HEL-2271: set at create for a signed source; absent means the source takes an ingest token. */
  service?: WebhookService;
  /** HEL-609: only with `incremental`. */
  rowKey?: WebhookRowKey;
  /** HEL-609: present only when on. */
  skipRepeatedDeliveries?: true;
}

/** What the source holds now. `droppedRows` counts the older rows dropped since the last replacing delivery. */
export interface WebhookStoredRows {
  rowCount: number;
  byteCount: number;
  droppedRows: number;
  lastDroppedAt?: string;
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
  /** Always sent by this server; optional so a page served against an older one still renders. */
  stored?: WebhookStoredRows;
  lastResult?: WebhookLastResult;
  /** When a delivery was last refused by the per-source limit. */
  lastLimitedAt?: string;
  /** HEL-609: sent while either duplicate setting is on, and while a delivery that added nothing is on record. */
  dedupe?: WebhookDedupeStatus;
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

/** The row cap of a source in `incremental` mode, as the server enforces it (`StoredRowsCap.Default`). */
export const WEBHOOK_STORED_ROW_CAP = 10_000;

export const WEBHOOK_CAP_NOTE = `Keeps the newest rows, up to ${WEBHOOK_STORED_ROW_CAP.toLocaleString("en-US")}; fewer when the rows are large.`;
