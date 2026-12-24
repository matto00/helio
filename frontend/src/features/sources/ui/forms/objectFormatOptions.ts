import type { SelectOption } from "../../../../shared/ui/index";

/** The format choices of an object-storage source form (Cloud Storage, Amazon S3). */
export const FORMAT_OPTIONS: SelectOption[] = [
  { value: "", label: "Detect from the file extension" },
  { value: "csv", label: "CSV" },
  { value: "json", label: "JSON" },
  { value: "ndjson", label: "NDJSON" },
  { value: "parquet", label: "Parquet" },
];
