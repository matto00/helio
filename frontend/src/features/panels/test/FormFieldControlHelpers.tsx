import { FormFieldControl } from "../ui/form/FormFieldControl";
import type { DatasetFieldResponse } from "../../sources/types/dataSource";
import type { FormFieldSpec } from "../types/panel";
import type { FormFieldValue } from "../ui/form/useFormPanelValues";

export function Harness({
  field,
  declared,
  issue,
  initialValue = "",
  error = null,
}: {
  field: FormFieldSpec;
  declared?: DatasetFieldResponse;
  issue?: string | null;
  initialValue?: FormFieldValue;
  error?: string | null;
}) {
  return (
    <FormFieldControl
      field={field}
      declared={declared}
      issue={issue}
      value={initialValue}
      error={error}
      onChange={() => {}}
      onBlur={() => {}}
    />
  );
}
