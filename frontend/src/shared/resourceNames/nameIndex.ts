import type { ResourceKind } from "./kinds";

/** One known object: its id, kind, and (when it has one) its name. */
export interface NameEntry {
  id: string;
  kind: ResourceKind;
  name?: string;
}

/** The one lookup shape every function here takes: by id alone, plus the list of known ids. */
export interface NameIndex {
  get(id: string): { kind: ResourceKind; name?: string } | undefined;
  ids(): Iterable<string>;
}

/** Builds an index. The first non-empty name wins per id; a later entry may add a name to a kind-only entry. */
export function createNameIndex(entries: Iterable<NameEntry>): NameIndex {
  const map = new Map<string, { kind: ResourceKind; name?: string }>();
  for (const { id, kind, name } of entries) {
    const known = map.get(id);
    const cleaned = name !== undefined && name.trim() !== "" ? name : undefined;
    if (known === undefined) map.set(id, { kind, name: cleaned });
    else if (known.name === undefined && cleaned !== undefined) known.name = cleaned;
  }
  return { get: (id) => map.get(id), ids: () => map.keys() };
}

/** Composes indexes; the primary wins, each fallback fills in what is missing (a name added to a kind-only entry too). */
export function mergeNameIndexes(primary: NameIndex, ...fallbacks: NameIndex[]): NameIndex {
  const all = [primary, ...fallbacks];
  const ids = new Set<string>();
  for (const index of all) for (const id of index.ids()) ids.add(id);
  return {
    get(id) {
      let kind: ResourceKind | undefined;
      let name: string | undefined;
      for (const index of all) {
        const hit = index.get(id);
        if (hit === undefined) continue;
        kind ??= hit.kind;
        name ??= hit.name;
        if (name !== undefined) break;
      }
      return kind === undefined ? undefined : { kind, name };
    },
    ids: () => ids,
  };
}

export const EMPTY_NAME_INDEX: Readonly<NameIndex> = createNameIndex([]);
