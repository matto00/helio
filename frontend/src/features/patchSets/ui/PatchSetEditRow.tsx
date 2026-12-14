import {
  EMPTY_NAME_INDEX,
  changedFieldPaths,
  fieldLabel,
  kindFromWire,
  kindNoun,
  looksLikeRawId,
  namedPhrase,
  summaryFields,
  typePhrase,
  type NameIndex,
} from "../../../shared/resourceNames";
import { ReviewDetails } from "../../proposals/ui/ReviewDetails";
import type { EditPreview } from "../types/patchSet";
import { describeCreate } from "./createSummary";

const OP_WORDS: Readonly<Record<string, string>> = {
  create: "Create",
  update: "Update",
  delete: "Delete",
};

type Body = Record<string, unknown> | null | undefined;

const textOf = (value: unknown): string | undefined =>
  typeof value === "string" && value.trim() !== "" && !looksLikeRawId(value) ? value : undefined;

/** The item's name: from the previewed after/before, else the index for its id. */
function itemName(edit: EditPreview, index: NameIndex): string | undefined {
  const pick = (body: Body) => textOf(body?.name) ?? textOf(body?.title);
  const fromBody = pick(edit.after) ?? pick(edit.before);
  if (fromBody !== undefined) return fromBody;
  const id = edit.before?.id ?? edit.after?.id;
  return typeof id === "string" ? index.get(id)?.name : undefined;
}

/** "Update panel · Revenue by month": the operation as a word, the kind as a plain noun, and the item's name. */
function headerText(edit: EditPreview, index: NameIndex): string {
  const kind = kindFromWire(edit.kind);
  const noun = kind === undefined ? fieldLabel(edit.kind).toLowerCase() : kindNoun(kind);
  const op = OP_WORDS[edit.op] ?? fieldLabel(edit.op);
  const name = itemName(edit, index);
  return name === undefined ? `${op} ${noun}` : `${op} ${noun} · ${name}`;
}

function removalText(edit: EditPreview, index: NameIndex): string {
  const kind = kindFromWire(edit.kind);
  if (kind === undefined) return "Removes this item";
  const name = itemName(edit, index);
  return `Removes ${name === undefined ? typePhrase(kind) : namedPhrase(name, kind)}`;
}

/** One edit of a patch-set review: a readable header, its changes (before → after for an update, the new item's fields
 *  for a create, what a delete removes), impact hints, and a per-edit "Show details" with the raw before and after. */
export function PatchSetEditRow({
  edit,
  nameIndex = EMPTY_NAME_INDEX,
}: {
  edit: EditPreview;
  nameIndex?: NameIndex;
}) {
  const createLine = describeCreate(edit, nameIndex);
  const changed =
    edit.op === "update" ? changedFieldPaths(edit.before, edit.after, { index: nameIndex }) : [];
  const created =
    edit.op === "create"
      ? summaryFields(edit.after, { index: nameIndex, omit: ["name", "title"] })
      : [];

  return (
    <li className="patch-set-review__edit">
      <div className="patch-set-review__edit-head">
        <span className="patch-set-review__kind">{headerText(edit, nameIndex)}</span>
      </div>

      {createLine && <p className="patch-set-review__summary">{createLine}</p>}
      {edit.op === "delete" && (
        <p className="patch-set-review__summary">{removalText(edit, nameIndex)}</p>
      )}

      {edit.impact.length > 0 && (
        <ul className="patch-set-review__impact" aria-label={`Impact for edit ${edit.index + 1}`}>
          {edit.impact.map((hint, i) => (
            <li key={i} className="patch-set-review__impact-item" role="status">
              {hint}
            </li>
          ))}
        </ul>
      )}

      {edit.op === "update" && changed.length === 0 && (
        <p className="patch-set-review__summary">No visible changes</p>
      )}
      {changed.length > 0 && (
        <dl
          className="patch-set-review__changes"
          aria-label={`Changed fields for edit ${edit.index + 1}`}
        >
          {changed.map(({ path, label, before, after }) => (
            <div key={path.join("/")} className="patch-set-review__change-row">
              <dt className="patch-set-review__change-key">{label}</dt>
              <dd className="patch-set-review__change-values">
                <span className="patch-set-review__change-before">{before}</span>
                <span className="patch-set-review__change-arrow" aria-hidden="true">
                  →
                </span>
                <span className="patch-set-review__change-after">{after}</span>
              </dd>
            </div>
          ))}
        </dl>
      )}
      {created.length > 0 && (
        <dl
          className="patch-set-review__changes"
          aria-label={`New fields for edit ${edit.index + 1}`}
        >
          {created.map((row) => (
            <div key={row.key} className="patch-set-review__change-row">
              <dt className="patch-set-review__change-key">{row.label}</dt>
              <dd className="patch-set-review__change-values">
                <span className="patch-set-review__change-after">{row.value}</span>
              </dd>
            </div>
          ))}
        </dl>
      )}

      <ReviewDetails
        label={`Show details for edit ${edit.index + 1}`}
        blocks={[
          { label: "Before", value: edit.before ?? null },
          { label: "After", value: edit.after ?? null },
        ]}
      />
    </li>
  );
}
