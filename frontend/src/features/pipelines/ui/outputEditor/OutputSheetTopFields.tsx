import type { Dispatch, SetStateAction } from "react";

import { Select, TextField, type SelectOption } from "../../../../shared/ui/index";
import type { OutputKind } from "../../types/output";
import { CREATABLE_KIND_OPTIONS } from "./outputKinds";
import { PICK_STEP_HINT, type OutputSheetDraft } from "./outputSheetDraft";

// The sheet's top-level fields group (Name, Step, Kind and the draft hint), extracted verbatim from
// `OutputEditorSheet.tsx` as a presentational component: it owns no state and calls no hooks.
interface OutputSheetTopFieldsProps {
  name: string;
  setName: Dispatch<SetStateAction<string>>;
  isCreate: boolean;
  nodeStepId: string | undefined;
  setNodeStepId: Dispatch<SetStateAction<string | undefined>>;
  draft: OutputSheetDraft | undefined;
  stepOptions: SelectOption[];
  needsStepPick: boolean;
  kind: OutputKind;
  setKind: Dispatch<SetStateAction<OutputKind>>;
  kindHintId: string;
  hint: string | null;
}

export function OutputSheetTopFields({
  name,
  setName,
  isCreate,
  nodeStepId,
  setNodeStepId,
  draft,
  stepOptions,
  needsStepPick,
  kind,
  setKind,
  kindHintId,
  hint,
}: OutputSheetTopFieldsProps) {
  return (
    <div className="output-editor-sheet__group">
      <div className="output-editor-sheet__data-section">
        <label className="output-editor-sheet__data-label" htmlFor="output-name">
          Name
        </label>
        <TextField
          id="output-name"
          value={name}
          onChange={(e) => setName(e.target.value)}
          placeholder="Untitled output"
        />
      </div>

      {isCreate && (
        <div className="output-editor-sheet__data-section">
          <label className="output-editor-sheet__data-label" htmlFor="output-step">
            Step
          </label>
          <Select
            id="output-step"
            ariaLabel="Target step"
            value={nodeStepId ?? ""}
            onChange={(v) => {
              const next = v === "" ? undefined : v;
              setNodeStepId(next);
              draft?.onNodeChange(next);
            }}
            options={stepOptions}
          />
          {needsStepPick && <p className="output-editor-sheet__field-hint">{PICK_STEP_HINT}</p>}
        </div>
      )}

      <div className="output-editor-sheet__data-section">
        <label className="output-editor-sheet__data-label" htmlFor="output-kind">
          Kind
        </label>
        <Select
          id="output-kind"
          ariaLabel="Output kind"
          value={kind}
          onChange={(v) => setKind(v as OutputKind)}
          options={CREATABLE_KIND_OPTIONS}
          disabled={!isCreate}
          ariaDescribedBy={isCreate ? undefined : kindHintId}
        />
        {!isCreate && (
          <p id={kindHintId} className="output-editor-sheet__field-hint">
            An Output&apos;s kind can&apos;t be changed after it&apos;s created. Create a new Output
            for a different kind.
          </p>
        )}
      </div>
      {hint !== null && (
        <p className="output-editor-sheet__draft-hint" role="status">
          {hint}
        </p>
      )}
    </div>
  );
}
