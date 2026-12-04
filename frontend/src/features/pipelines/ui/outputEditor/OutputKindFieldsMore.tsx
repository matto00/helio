import { Select, Textarea, type SelectOption } from "../../../../shared/ui/index";
import { MetricValueEditor } from "../../../panels/ui/editors/MetricValueEditor";
import { BoundOrLiteralField } from "../../../panels/ui/editors/BoundOrLiteralField";
import type { BoundOrLiteralState } from "../../../panels/ui/editors/useBoundOrLiteralState";
import { compareOptions } from "./compareOptions";

export const METRIC_FORMAT_OPTIONS: SelectOption[] = [
  { value: "number", label: "Number" },
  { value: "integer", label: "Integer" },
  { value: "currency", label: "Currency ($)" },
  { value: "percent", label: "Percent (%)" },
  { value: "duration", label: "Duration" },
  { value: "durationMs", label: "Duration (ms)" },
];

interface MetricKindFieldsProps {
  fieldOptions: SelectOption[];
  fieldValue: string;
  onFieldChange: (v: string) => void;
  reduceValue: string;
  onReduceChange: (v: string) => void;
  labelState: BoundOrLiteralState;
  unitState: BoundOrLiteralState;
  /** HEL-876 — numeric display style; `"number"` matches the pre-HEL-876
   *  default rendering. */
  formatValue: string;
  onFormatChange: (v: string) => void;
  /** HEL-1275 — `"none"` or a `config.compare` token. */
  compareValue: string;
  onCompareChange: (v: string) => void;
}

export function MetricKindFields({
  fieldOptions,
  fieldValue,
  onFieldChange,
  reduceValue,
  onReduceChange,
  labelState,
  unitState,
  formatValue,
  onFormatChange,
  compareValue,
  onCompareChange,
}: MetricKindFieldsProps) {
  return (
    <>
      <MetricValueEditor
        fieldOptions={fieldOptions}
        fieldValue={fieldValue}
        onFieldChange={onFieldChange}
        reduceValue={reduceValue}
        onReduceChange={onReduceChange}
      />
      <div className="output-editor-sheet__data-section">
        <label className="output-editor-sheet__data-label" htmlFor="output-metric-format">
          Format
        </label>
        <Select
          id="output-metric-format"
          ariaLabel="Format"
          value={formatValue}
          onChange={onFormatChange}
          options={METRIC_FORMAT_OPTIONS}
        />
      </div>
      <div className="output-editor-sheet__data-section">
        <span className="output-editor-sheet__data-label">Compare</span>
        <Select
          ariaLabel="Compare"
          value={compareValue}
          onChange={onCompareChange}
          options={compareOptions(compareValue)}
        />
      </div>
      <div className="output-editor-sheet__data-section">
        <span className="output-editor-sheet__data-label">Label &amp; Unit</span>
        <BoundOrLiteralField
          label="Label"
          mode={labelState.mode}
          onModeChange={labelState.setMode}
          fieldOptions={fieldOptions}
          fieldValue={labelState.fieldValue}
          onFieldChange={labelState.setFieldValue}
          literalValue={labelState.literalValue}
          onLiteralChange={labelState.setLiteralValue}
          literalPlaceholder="e.g. Revenue"
        />
        <BoundOrLiteralField
          label="Unit"
          mode={unitState.mode}
          onModeChange={unitState.setMode}
          fieldOptions={fieldOptions}
          fieldValue={unitState.fieldValue}
          onFieldChange={unitState.setFieldValue}
          literalValue={unitState.literalValue}
          onLiteralChange={unitState.setLiteralValue}
          literalPlaceholder="e.g. $, %, ms"
        />
      </div>
    </>
  );
}

interface MarkdownKindFieldsProps {
  content: string;
  onContentChange: (value: string) => void;
}

/** A markdown Output's Content is the literal `config.content` only
 *  (HEL-1139): `OutputBindingSpec.Markdown` declares no fieldMapping slots
 *  (the backend 400s `fieldMapping.content`) and the renderer never reads a
 *  binding. Data-bound narrative text is HEL-921's planned `insight` kind. */
export function MarkdownKindFields({ content, onContentChange }: MarkdownKindFieldsProps) {
  return (
    <div className="output-editor-sheet__data-section">
      <div className="panel-detail-modal__mapping-row panel-detail-modal__mapping-row--align-top">
        <span className="panel-detail-modal__mapping-label">Content</span>
        <Textarea
          value={content}
          onChange={(e) => onContentChange(e.target.value)}
          placeholder="# Hello&#10;Write your markdown here…"
          aria-label="Content text"
          rows={12}
        />
      </div>
    </div>
  );
}

interface SimpleMappingFieldsProps {
  title: string;
  slots: { key: string; label: string }[];
  fieldMapping: Record<string, string>;
  onFieldChange: (slotKey: string, value: string) => void;
  fieldOptions: SelectOption[];
}

/** Collection/Timeline kinds (task 5.1's lighter-weight slots) -- a generic
 *  per-slot field-mapping loop, mirroring `FieldMappingSlots` but inlined
 *  here rather than reused directly since neither kind renders through
 *  `PANEL_SLOTS` any more (that map is keyed by `PanelType`, not
 *  `OutputKind`). */
export function SimpleMappingFields({
  title,
  slots,
  fieldMapping,
  onFieldChange,
  fieldOptions,
}: SimpleMappingFieldsProps) {
  return (
    <div className="output-editor-sheet__data-section">
      <span className="output-editor-sheet__data-label">{title}</span>
      {slots.map((slot) => (
        <div key={slot.key} className="output-editor-sheet__mapping-row">
          <label className="output-editor-sheet__mapping-label" htmlFor={`output-slot-${slot.key}`}>
            {slot.label}
          </label>
          <Select
            id={`output-slot-${slot.key}`}
            ariaLabel={`${slot.label} field`}
            value={fieldMapping[slot.key] ?? ""}
            onChange={(v) => onFieldChange(slot.key, v)}
            placeholder="— None —"
            options={fieldOptions}
          />
        </div>
      ))}
    </div>
  );
}
