// HEL-2279: what happens to the stored rows when the query of an incremental SQL source changed. Keeping them is chosen first.

import { useEffect, useRef } from "react";

import "./SqlSync.css";
import { FormField, SegmentedRadioGroup } from "../../../../shared/ui/index";
import { SQL_SYNC_TEXT as TEXT, storedRowsQuestion } from "../../types/sqlSync";

export type StoredRowsChoice = "keep" | "remove";

const OPTIONS = [
  { value: "keep", label: TEXT.keepRows },
  { value: "remove", label: TEXT.removeRows },
] as const;

interface SqlStoredRowsChoiceProps {
  rows: number;
  value: StoredRowsChoice;
  onChange: (value: StoredRowsChoice) => void;
  /** Move the focus to the checked choice, then report it with `onFocused`. */
  takeFocus: boolean;
  onFocused: () => void;
}

export function SqlStoredRowsChoice({
  rows,
  value,
  onChange,
  takeFocus,
  onFocused,
}: SqlStoredRowsChoiceProps) {
  const question = storedRowsQuestion(rows);
  const ref = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (!takeFocus) return;
    ref.current?.querySelector<HTMLButtonElement>('[aria-checked="true"]')?.focus();
    onFocused();
  }, [takeFocus, onFocused]);

  return (
    <div ref={ref} className="sql-sync">
      <FormField label={question}>
        <SegmentedRadioGroup label={question} options={OPTIONS} value={value} onChange={onChange} />
      </FormField>
    </div>
  );
}
