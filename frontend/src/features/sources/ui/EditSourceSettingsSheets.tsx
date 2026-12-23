// HEL-2227 D8: the Google Sheets half of the edit-settings form. The server derives a Sheets source's whole request from `parameters`
// (spreadsheetId, tab, range) and refuses an edit of a derived key, so this form edits those three and the two read limits, nothing else.
// Every control reports through `form.set`; the patch (the whole parameters map) is built by `editSourceSettings.ts`.

import { FormField } from "../../../shared/ui/FormField";
import { TextField } from "../../../shared/ui/TextField";
import type { EditSourceSettingsForm } from "../editSettings/useEditSourceSettings";
import { RestReadLimitsField } from "./forms/RestReadLimitsField";

interface EditSourceSettingsSheetsProps {
  form: EditSourceSettingsForm;
  errors: Record<string, string>;
}

const FIELDS = [
  {
    key: "spreadsheetId",
    label: "Spreadsheet",
    placeholder: "Spreadsheet ID or URL",
    hint: "Paste the ID or the address of the spreadsheet.",
  },
  { key: "tab", label: "Tab", placeholder: "Sheet1", hint: undefined },
  {
    key: "range",
    label: "Range",
    placeholder: "A1:D10",
    hint: "In A1 notation, for example A1:D10.",
  },
] as const;

export function EditSourceSettingsSheets({ form, errors }: EditSourceSettingsSheetsProps) {
  const { state, set } = form;
  return (
    <>
      {FIELDS.map((f) => {
        const id = `edit-source-sheets-${f.key}`;
        return (
          <FormField
            key={f.key}
            label={f.label}
            htmlFor={id}
            hint={f.hint}
            error={errors[f.key]}
            errorId={`${id}-error`}
          >
            <TextField
              id={id}
              value={state.parameters[f.key] ?? ""}
              onChange={(e) => set("parameters", { ...state.parameters, [f.key]: e.target.value })}
              placeholder={f.placeholder}
              aria-label={f.label}
              aria-invalid={errors[f.key] ? true : undefined}
              aria-describedby={errors[f.key] ? `${id}-error` : undefined}
            />
          </FormField>
        );
      })}

      <RestReadLimitsField
        rowCap={state.rowCap}
        maxResponseBytes={state.maxResponseBytes}
        rateLimit={state.rateLimit}
        errors={errors}
        onRowCap={(v) => set("rowCap", v)}
        onMaxResponseBytes={(v) => set("maxResponseBytes", v)}
        onRateLimit={(next) => set("rateLimit", next)}
        hideRateLimit
      />
    </>
  );
}
