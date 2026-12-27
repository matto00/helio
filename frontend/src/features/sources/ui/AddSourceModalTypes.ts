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
  | "s3"
  | "snowflake"
  | "webhook";
export type Step = "configure" | "preview";
