import type { ObjectMatch } from "../types/gcsSourceConfig";

// HEL-583: how a Cloud Storage or S3 source's location reads in the list and the detail header. A single-object source
// (no `objectMatch`) is its bare URI, as before.
export function objectLocationText(
  scheme: "gs" | "s3",
  config: { bucket: string; objectKey: string; objectMatch?: ObjectMatch },
): string {
  const uri = `${scheme}://${config.bucket}/${config.objectKey}`;
  if (config.objectMatch === "prefix") return `${uri} (all files under this prefix)`;
  if (config.objectMatch === "glob") return `${uri} (pattern)`;
  return uri;
}
