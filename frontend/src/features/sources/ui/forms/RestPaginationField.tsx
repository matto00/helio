// HEL-1899 D3: the add-source REST form's optional paging section. Purely presentational over
// `useRestSourceForm`'s pagination state; every rule lives in `pagination/restPagination.ts`.

import { useEffect, useId } from "react";

import { FormField } from "../../../../shared/ui/FormField";
import { Select } from "../../../../shared/ui/Select";
import { TextField } from "../../../../shared/ui/TextField";
import {
  MAX_REQUESTS_FIELD,
  REST_PAGINATION_STYLES,
  type RestPaginationFieldSpec,
  type RestPaginationFormState,
  type RestPaginationStyle,
} from "../../pagination/restPagination";
import "./RestPaginationField.css";

const NONE = "";
const STYLE_OPTIONS = [
  { value: NONE, label: "None" },
  ...REST_PAGINATION_STYLES.map((s) => ({ value: s.style, label: s.label })),
];

interface RestPaginationFieldProps {
  state: RestPaginationFormState;
  errors: Record<string, string>;
  /** Set by a failed validation: focus this field (which also scrolls it into view). */
  focusRequest: { field: string; nonce: number } | null;
  onStyleChange: (style: "" | RestPaginationStyle) => void;
  onValueChange: (name: string, value: string) => void;
}

export function RestPaginationField({
  state,
  errors,
  focusRequest,
  onStyleChange,
  onValueChange,
}: RestPaginationFieldProps) {
  const baseId = useId();
  const spec = REST_PAGINATION_STYLES.find((s) => s.style === state.style);
  const styleId = `${baseId}-style`;
  const styleHintId = `${baseId}-style-hint`;

  useEffect(() => {
    if (focusRequest) document.getElementById(`${baseId}-${focusRequest.field}`)?.focus();
  }, [focusRequest, baseId]);

  function renderField(f: RestPaginationFieldSpec) {
    const id = `${baseId}-${f.name}`;
    const errorId = `${id}-error`;
    const hintId = `${id}-hint`;
    const error = errors[f.name];
    const describedBy = error ? errorId : f.hint ? hintId : undefined;
    return (
      <FormField
        key={f.name}
        label={f.label}
        htmlFor={id}
        optional={!f.required}
        hint={f.hint}
        error={error}
        errorId={errorId}
        hintId={hintId}
      >
        <TextField
          id={id}
          type="text"
          // Integers are text, not type=number: a number input hides malformed text ("5-") as an
          // empty value, so validation would silently drop it. The strict decimal rule shows the error.
          inputMode={f.kind === "integer" ? "numeric" : undefined}
          value={state.values[f.name] ?? ""}
          onChange={(e) => onValueChange(f.name, e.target.value)}
          placeholder={f.placeholder}
          aria-label={f.label}
          aria-invalid={error ? true : undefined}
          aria-describedby={describedBy}
        />
      </FormField>
    );
  }

  return (
    <fieldset className="rest-pagination-field">
      <legend className="eyebrow rest-pagination-field__legend">Pagination</legend>
      <FormField label="Style" htmlFor={styleId} hint={spec?.help} hintId={styleHintId}>
        <Select
          id={styleId}
          value={state.style}
          options={STYLE_OPTIONS}
          onChange={(v) => onStyleChange(v as "" | RestPaginationStyle)}
          ariaLabel="Pagination style"
          ariaDescribedBy={spec?.help ? styleHintId : undefined}
        />
      </FormField>
      {spec && (
        <>
          {spec.fields.map(renderField)}
          {renderField(MAX_REQUESTS_FIELD)}
        </>
      )}
    </fieldset>
  );
}
