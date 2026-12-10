export type PanelKind = "output" | "text" | "markdown" | "image" | "divider" | "form" | "group";

export type ImageFit = "contain" | "cover" | "fill";

export type DividerOrientation = "horizontal" | "vertical";

//
// Placement config for an output-kind panel. Mirrors backend
// `domain/panels/OutputPanel.scala`'s `OutputPanelConfig`.

// HEL-1189 design.md D2 — a single author-configured control on an `output` panel. `id` is
// CLIENT-generated (`crypto.randomUUID()`) at "Add control" time — the server persists it
// verbatim, never mints or rewrites it. `defaultValue`'s shape is fixed per `kind`: a single
// string for `text`/`dropdown`; `{min, max}` (each nullable) for `numeric-range`; `{from, to}`
// (each nullable, ISO-8601 date strings) for `date-range`.
export type OutputControlKind = "text" | "dropdown" | "numeric-range" | "date-range";

export interface OutputControlNumericRangeValue {
  min: number | null;
  max: number | null;
}

export interface OutputControlDateRangeValue {
  from: string | null;
  to: string | null;
}

export type OutputControlDefaultValue =
  | string
  | OutputControlNumericRangeValue
  | OutputControlDateRangeValue;

export interface OutputControlSpec {
  id: string;
  kind: OutputControlKind;
  column: string;
  label: string;
  defaultValue?: OutputControlDefaultValue;
  /** HEL-1189 design.md D5 — live-computed at READ time (`PanelResponse.fromDomain`'s
   *  `orphanedControlIds`), present only on a panel fetched via `GET /api/dashboards/:id/panels`
   *  (the app's one true panel-read path, authenticated AND public). Absent (`undefined`) on a
   *  panel object built from a create/update echo, which never computes it — never treat
   *  "absent" as "not orphaned" for a freshly-created control on such an object; it simply hasn't
   *  been read back yet. HEL-1190 (task 4.1) is this field's first real CONSUMER: the viewer
   *  control bar renders a control only when this is falsy — the author's own editor
   *  (`OutputControlsEditor.tsx`) recomputes orphan status live instead of trusting this
   *  potentially-stale snapshot, since it must react to an in-progress rebind. */
  orphaned?: boolean;
}

export interface OutputPanelConfig {
  outputId: string;
  /** Author-configured date-range/dropdown/numeric-range/text controls that parameterize the
   *  read (HEL-1189, leaf 2 of HEL-915). Absent/empty on a pre-existing panel. */
  controls: OutputControlSpec[];
}

export interface TextPanelConfig {
  content: string;
}

export interface MarkdownPanelConfig {
  content: string;
}

export interface ImagePanelConfig {
  imageUrl: string;
  imageFit: string;
  /** Optional static caption rendered as a strip beneath the image.
   *  Absent/blank hides it; send `null` to clear. HEL-318. */
  caption?: string | null;
}

export interface DividerPanelConfig {
  orientation: string;
  weight?: number | null;
  color?: string | null;
}

//
// Config for the `form`-kind panel (HEL-1083). Mirrors backend
// `domain/panels/FormPanel.scala`'s `FormPanelConfig`. A `form` panel writes
// rows into a `dataset`-kind data source rather than reading a materialized
// Output — it binds via `dataSourceId`, not `outputId`. `control` is a
// presentation vocabulary deliberately orthogonal to the dataset's own
// declared field type — a form field never re-declares its own data type.

export type FormFieldControl =
  | "text"
  | "textarea"
  | "number"
  | "date"
  | "select"
  | "checkbox"
  | "file"
  | "counter";

export interface FormFieldSpec {
  sourceField: string;
  control: FormFieldControl;
  label?: string;
  placeholder?: string;
  helpText?: string;
  /** Tighten-only: absent inherits the dataset declaration, `true` adds a
   *  form-level requirement. `false` is rejected by the backend as malformed. */
  required?: boolean;
  /** Prefill only — never changes what is stored for an omitted field. */
  initialValue?: unknown;
  /** Valid alongside `control: "number"` or `control: "counter"` (HEL-1088)
   *  — the counter's `+`/`-` increment size, defaulting to `1` when absent.
   *  Not valid for any other control. */
  step?: number;
  /** Required when `control` is `"select"`. */
  options?: unknown;
}

export interface FormSubmitSpec {
  /** Fixed to `"append"` — a form submit appends one row and never replaces
   *  the dataset's contents. */
  writeMode: "append";
  label?: string;
  resetOnSuccess?: boolean;
}

export interface FormPanelConfig {
  dataSourceId: string;
  fields: FormFieldSpec[];
  submit: FormSubmitSpec;
}

// HEL-2028: a `group` panel holds 2 to 8 member panels and lays them out by role. Mirrors backend
// `domain/panels/GroupPanel.scala` and `schemas/panels/panel.schema.json`'s `GroupConfig`; no member geometry is stored.
export type GroupRole = "hero" | "headline" | "body" | "detail" | "supporting";
export type GroupArrangement = "auto" | "stack" | "media-left" | "media-right" | "overlay";

export interface GroupMember {
  panelId: string;
  /** Absent = the default for the member's kind (`defaultGroupRoles`). */
  role?: GroupRole;
}

export interface GroupPanelConfig {
  members: GroupMember[];
  arrangement: GroupArrangement;
}

export type PanelConfig =
  | OutputPanelConfig
  | TextPanelConfig
  | MarkdownPanelConfig
  | ImagePanelConfig
  | DividerPanelConfig
  | FormPanelConfig
  | GroupPanelConfig;
