import type { ChangeEvent, Ref } from "react";

import { TextField } from "../../../shared/ui/TextField";

interface SourceNameFieldProps {
  /** The input id, one per source kind (`source-name-static`, `source-name-text`, ...): the label's `htmlFor` and the e2e hooks use it. */
  id: string;
  value: string;
  onChange: (e: ChangeEvent<HTMLInputElement>) => void;
  placeholder: string;
  invalid: boolean;
  inputRef: Ref<HTMLInputElement>;
}

/** The "Source name" field the dataset, text, PDF and image forms of the Add source modal share. */
export function SourceNameField({
  id,
  value,
  onChange,
  placeholder,
  invalid,
  inputRef,
}: SourceNameFieldProps) {
  return (
    <div className="add-source-modal__field">
      <label className="add-source-modal__label" htmlFor={id}>
        Source name
      </label>
      <TextField
        ref={inputRef}
        id={id}
        value={value}
        onChange={onChange}
        placeholder={placeholder}
        aria-label="Source name"
        aria-invalid={invalid}
      />
    </div>
  );
}
