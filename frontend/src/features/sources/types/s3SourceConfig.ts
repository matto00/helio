// HEL-568: the config of an Amazon S3 source. One object (`bucket` + `objectKey`) in one region, read through the user's own access key.
// The key is write-only: a response carries `hasAccessKey` instead. `dataSource.ts` re-exports these.

import type { GcsObjectFormat, ObjectMatch, ObjectRefreshMode } from "./gcsSourceConfig";

/** The formats a stored object can be read as: the same four as a Cloud Storage object. */
export type S3ObjectFormat = GcsObjectFormat;

export interface S3SourceConfig {
  bucket: string;
  objectKey: string;
  objectMatch?: ObjectMatch;
  refreshMode?: ObjectRefreshMode;
  region: string;
  /** An S3-compatible service's https origin; absent means Amazon's own regional endpoint. */
  endpoint?: string;
  format?: S3ObjectFormat;
  rowCap?: number;
  hasAccessKey: boolean;
}

/** The request body's config: the response config's fields except the read-only flag, plus the two write-only key fields. */
export type S3SourceConfigBody = Omit<S3SourceConfig, "hasAccessKey"> & {
  accessKeyId: string;
  secretAccessKey: string;
};
