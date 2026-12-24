export type SourceType =
  | "rest_api"
  | "csv"
  | "dataset"
  | "sql"
  | "text"
  | "pdf"
  | "image"
  | "bigquery"
  | "gcs"
  | "s3";
export type Step = "configure" | "preview";
