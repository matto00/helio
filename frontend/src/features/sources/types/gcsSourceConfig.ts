// HEL-564: the config of a Google Cloud Storage source. One object (`bucket` + `objectKey`) read through the user's own service-account key.
// The key is write-only: a response carries the key's `clientEmail` and `hasServiceAccountKey` instead. `dataSource.ts` re-exports these.

/** The formats a stored object can be read as (the backend's `ObjectFormat`); absent means "by the object's extension". */
export type GcsObjectFormat = "csv" | "json" | "ndjson" | "parquet";

/** HEL-583: absent means `objectKey` names one object; otherwise it is a prefix or a glob pattern and every matching
 *  object is read. */
export type ObjectMatch = "prefix" | "glob";

export interface GcsSourceConfig {
  bucket: string;
  objectKey: string;
  objectMatch?: ObjectMatch;
  format?: GcsObjectFormat;
  rowCap?: number;
  clientEmail: string;
  hasServiceAccountKey: boolean;
}

/** The request body's config: the response config's fields except the two read-only ones, plus the write-only key. */
export type GcsSourceConfigBody = Omit<GcsSourceConfig, "clientEmail" | "hasServiceAccountKey"> & {
  serviceAccountKey: string;
};
