import type { ObjectMatch, ObjectRefreshMode } from "../types/gcsSourceConfig";

// HEL-583: how a Cloud Storage or S3 source's location reads in the list and the detail header. A single-object source
// (no `objectMatch`) is its bare URI, as before.
export function objectLocationText(
  scheme: "gs" | "s3",
  config: {
    bucket: string;
    objectKey: string;
    objectMatch?: ObjectMatch;
    refreshMode?: ObjectRefreshMode;
  },
): string {
  const uri = `${scheme}://${config.bucket}/${config.objectKey}`;
  const newest = config.refreshMode === "newest";
  if (config.objectMatch === "prefix") {
    return `${uri} (${newest ? "newest file under this prefix" : "all files under this prefix"})`;
  }
  if (config.objectMatch === "glob") {
    return `${uri} (${newest ? "newest file matching this pattern" : "pattern"})`;
  }
  return uri;
}
