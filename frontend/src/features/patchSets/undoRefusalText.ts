/** What the user reads when the server refuses an undo (HEL-2176). The server's reasons are written for agents and API
 *  callers: they carry edit numbers, internal kind names and ids. This keeps the human detail (what blocks the undo, by
 *  the user's own names) and drops everything else; a reason that needs an internal token falls back to a plain sentence. */

const PREFIX = /edit \d+(?: \([A-Za-z]+ [a-z]+\))?: /g;
const QUOTED = /"[^"]*"/g;
// An internal token left after the prefixes are stripped: a kind field, a UUID, an edit number, a camelCase identifier.
const INTERNAL =
  /target\.kind|[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}|\bedit \d+|\b[a-z]+[A-Z][A-Za-z]*\b|\bjournal\b|restore failed|structurally unrecoverable|create API/;

const CHANGED_SINCE =
  "Nothing was undone: something this change touched has been edited or removed since.";
const NOT_AVAILABLE = "Nothing was undone: this change is no longer available to undo.";
const GENERIC = "Couldn't undo this change. Try again.";

function sentence(text: string): string {
  const trimmed = text.trim().replace(/[.\s]+$/, "");
  return `${trimmed.charAt(0).toUpperCase()}${trimmed.slice(1)}.`;
}

/** The sentence to show for an undo the server refused with `status` and `serverMessage`. */
export function undoRefusalText(status: number | undefined, serverMessage: string | null): string {
  if (status === 404) return NOT_AVAILABLE;
  if (status !== 409 || !serverMessage) return GENERIC;
  const remainder = serverMessage.replace(PREFIX, "").trim();
  if (remainder === "" || INTERNAL.test(remainder.replace(QUOTED, ""))) return CHANGED_SINCE;
  return `Nothing was undone: ${sentence(remainder)}`;
}
