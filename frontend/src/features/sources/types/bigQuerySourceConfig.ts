// HEL-527: the config of a Google BigQuery source. Table mode sets `dataset` + `table`; query mode sets `query`. The
// service-account key is write-only: a response carries the key's `clientEmail` and `hasServiceAccountKey` instead.
// Split from `dataSource.ts`, which re-exports both types.
export interface BigQuerySourceConfig {
  projectId: string;
  dataset?: string;
  table?: string;
  query?: string;
  location?: string;
  rowCap?: number;
  clientEmail: string;
  hasServiceAccountKey: boolean;
}

/** The request body's config: the response config's fields except the two read-only ones, plus the write-only key. */
export type BigQuerySourceConfigBody = Omit<
  BigQuerySourceConfig,
  "clientEmail" | "hasServiceAccountKey"
> & {
  serviceAccountKey: string;
};
