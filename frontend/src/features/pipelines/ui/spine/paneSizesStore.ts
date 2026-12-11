// HEL-2033 (design.md D4): the user's pipeline pane sizes, one set for every pipeline, in local storage per user. Storage
// can be missing, full or hold anything; a bad value reads as "no stored size" and never breaks the page.

export interface PaneSizes {
  spineWidth?: number;
  outputWidth?: number;
  disclosureOutputHeight?: number;
  editorHeight?: number;
}

const FIELDS: readonly (keyof PaneSizes)[] = [
  "spineWidth",
  "outputWidth",
  "disclosureOutputHeight",
  "editorHeight",
];

export function paneSizesKey(userId: string): string {
  return `helio.pipelinePaneSizes.${userId}`;
}

export function readPaneSizes(userId: string | null): PaneSizes {
  if (userId === null) return {};
  try {
    const parsed: unknown = JSON.parse(window.localStorage.getItem(paneSizesKey(userId)) ?? "null");
    if (typeof parsed !== "object" || parsed === null || Array.isArray(parsed)) return {};
    const source = parsed as Record<string, unknown>;
    const sizes: PaneSizes = {};
    for (const field of FIELDS) {
      const value = source[field];
      if (typeof value === "number" && Number.isFinite(value) && value > 0) sizes[field] = value;
    }
    return sizes;
  } catch {
    return {};
  }
}

/** Writes the whole set; an empty set removes the key. Failures (no storage, quota) are ignored. */
export function writePaneSizes(userId: string | null, sizes: PaneSizes): void {
  if (userId === null) return;
  try {
    const key = paneSizesKey(userId);
    if (Object.keys(sizes).length === 0) window.localStorage.removeItem(key);
    else window.localStorage.setItem(key, JSON.stringify(sizes));
  } catch {
    // The size still applies for this page session.
  }
}
