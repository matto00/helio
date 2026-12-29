// HEL-2316: the object-source half of the edit-settings form's pure core (Cloud Storage and Amazon S3 share their config names). Only what
// is read inside the bucket is editable: the bucket, region, endpoint and key decide where the stored key is used.

import type { SourceConfigPatch } from "../types/sourceConfigEdit";
import type { GcsSource, S3Source } from "../types/dataSource";
import { missingPathMessage, type FilesToRead, type ReadWhich } from "../ui/forms/ObjectPathFields";

export interface ObjectEditState {
  objectKey: string;
  filesToRead: FilesToRead;
  readWhich: ReadWhich;
  /** `""` = by the object's extension. */
  format: string;
}

export const EMPTY_OBJECT_STATE: ObjectEditState = {
  objectKey: "",
  filesToRead: "",
  readWhich: "",
  format: "",
};

export function isObjectSourceType(type: string): boolean {
  return type === "gcs" || type === "s3";
}

export function initObjectState(source: GcsSource | S3Source): ObjectEditState {
  const c = source.config;
  return {
    objectKey: c.objectKey,
    filesToRead: c.objectMatch ?? "",
    readWhich: c.refreshMode === "newest" ? "newest" : "",
    format: c.format ?? "",
  };
}

/** The patch keys of the touched object controls (the row cap is the caller's). "One file" clears the match, and with it a stored mode:
 *  the server refuses `newest` without a match, so a mode picked before choosing one file is never sent. */
export function buildObjectPatch(
  source: GcsSource | S3Source,
  state: ObjectEditState,
  touched: ReadonlySet<string>,
): { patch: SourceConfigPatch; errors: Record<string, string> } {
  const patch: SourceConfigPatch = {};
  const errors: Record<string, string> = {};
  if (touched.has("objectKey")) {
    const key = state.objectKey.trim();
    if (key === "") errors.objectKey = missingPathMessage(state.filesToRead);
    else patch.objectKey = key;
  }
  if (touched.has("filesToRead")) patch.objectMatch = state.filesToRead || null;
  if (state.filesToRead === "") {
    const clears = touched.has("filesToRead") || touched.has("readWhich");
    if (clears && source.config.refreshMode) patch.refreshMode = null;
  } else if (touched.has("readWhich")) {
    patch.refreshMode = state.readWhich || null;
  }
  if (touched.has("format")) patch.format = state.format || null;
  return { patch, errors };
}
