import { kindNoun, typePhrase, type ResourceKind } from "./kinds";
import type { NameIndex } from "./nameIndex";

/** "the Sales overview dashboard" for a name and a kind; "the Orders pipeline" when the name already ends with the
 *  kind's noun as a whole word (case-insensitive), so the noun is never doubled. */
export function namedPhrase(name: string, kind: ResourceKind): string {
  const noun = kindNoun(kind);
  const trimmed = name.trim();
  const endsWithNoun =
    trimmed.toLowerCase().endsWith(noun.toLowerCase()) &&
    (trimmed.length === noun.length || /\s/.test(trimmed.charAt(trimmed.length - noun.length - 1)));
  return endsWithNoun ? `the ${trimmed}` : `the ${trimmed} ${noun}`;
}

/** "the Sales overview dashboard" when the id resolves to a name, else the type phrase ("a dashboard"). Never the id. */
export function resourceLabel(ref: { kind: ResourceKind; id: string }, index: NameIndex): string {
  const name = index.get(ref.id)?.name;
  return name === undefined ? typePhrase(ref.kind) : namedPhrase(name, ref.kind);
}

/** Just the name ("Sales overview") when the id resolves to one, else the type phrase. For prose that already carries
 *  its own article and noun ("the dashboard <id>"), where a full label would double them. */
export function resourceBareName(
  ref: { kind: ResourceKind; id: string },
  index: NameIndex,
): string {
  return index.get(ref.id)?.name ?? typePhrase(ref.kind);
}
