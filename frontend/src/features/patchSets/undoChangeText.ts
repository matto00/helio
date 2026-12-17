import {
  kindFromWire,
  looksLikeRawId,
  namedPhrase,
  typePhrase,
  type NameIndex,
} from "../../shared/resourceNames";
import type { Edit } from "./types/patchSet";

/** The user's own name for what `edit` targets, or `undefined` when none is known. A rename uses the NEW name on
 *  purpose: it is the name the user sees now when the undo did not restore it. A `create` edit has no `target.id`, so
 *  the index is only consulted when there is an id. A name that is really an id is never shown. */
function itemName(edit: Edit, nameIndex: NameIndex): string | undefined {
  const own = [edit.patch?.name, edit.patch?.title].find(
    (value): value is string => typeof value === "string" && value.trim() !== "",
  );
  const id = edit.target.id;
  const name = own ?? (id ? nameIndex.get(id)?.name : undefined);
  return name !== undefined && !looksLikeRawId(name) ? name : undefined;
}

/** One plain phrase for a change an undo did not undo (HEL-2179): "the change to the Sales panel", "adding a panel",
 *  "removing the Revenue Output". Never an id, a wire kind, an op word, a status or an edit number. A change whose edit
 *  is not in the patch set is "a change". */
export function describeUndoChange(edit: Edit | undefined, nameIndex: NameIndex): string {
  if (!edit) return "a change";
  const kind = kindFromWire(edit.target.kind);
  if (!kind) return "a change";
  const name = itemName(edit, nameIndex);
  const item = name === undefined ? typePhrase(kind) : namedPhrase(name, kind);
  if (edit.op === "update") return `the change to ${item}`;
  if (edit.op === "create") return `adding ${item}`;
  if (edit.op === "delete") return `removing ${item}`;
  return item;
}
