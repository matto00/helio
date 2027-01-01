// HEL-2279: which rows a SQL source reads, shared by the add-source form and the edit form. Presentational: the form holds the values.

import "./SqlSync.css";
import { FormField, Select, SegmentedRadioGroup } from "../../../../shared/ui/index";
import { SQL_SYNC_TEXT as TEXT, type SqlSyncMode } from "../../types/sqlSync";

const MODE_OPTIONS = [
  { value: "replace", label: TEXT.allRows },
  { value: "incremental", label: TEXT.newRows },
] as const;

interface SqlSyncFieldsProps {
  idPrefix: string;
  dialect: string;
  mode: SqlSyncMode;
  onMode: (mode: SqlSyncMode) => void;
  column: string;
  onColumn: (column: string) => void;
  /** The query's columns; empty while they are not known. */
  columns: readonly string[];
  /** What the column select says while they are not: how this form gets them. */
  columnsUnknownText?: string;
  columnError?: string | null;
}

export function SqlSyncFields({
  idPrefix,
  dialect,
  mode,
  onMode,
  column,
  onColumn,
  columns,
  columnsUnknownText = TEXT.columnsUnknown,
  columnError,
}: SqlSyncFieldsProps) {
  const columnId = `${idPrefix}-cursor-column`;
  return (
    <div className="sql-sync">
      <FormField
        label={TEXT.modeLabel}
        hint={mode === "incremental" ? TEXT.newRowsHint : TEXT.allRowsHint}
      >
        <SegmentedRadioGroup
          label={TEXT.modeLabel}
          options={MODE_OPTIONS}
          value={mode}
          onChange={onMode}
        />
      </FormField>
      {mode === "incremental" && (
        <>
          <FormField
            label={TEXT.columnLabel}
            htmlFor={columnId}
            error={columnError}
            errorId={`${columnId}-error`}
            hint={TEXT.columnHint}
            hintId={`${columnId}-hint`}
          >
            <Select
              id={columnId}
              ariaLabel={TEXT.columnLabel}
              value={column}
              options={columns.map((name) => ({ value: name, label: name }))}
              onChange={onColumn}
              disabled={columns.length === 0}
              placeholder={columns.length === 0 ? columnsUnknownText : undefined}
              ariaInvalid={columnError ? true : undefined}
              ariaDescribedBy={`${columnId}-${columnError ? "error" : "hint"}`}
            />
          </FormField>
          <p className="sql-sync__note">{TEXT.limitsNote}</p>
          <p className="sql-sync__note">{TEXT.lateRowsNote}</p>
          {dialect === "mysql" && <p className="sql-sync__note">{TEXT.mysqlNote}</p>}
        </>
      )}
    </div>
  );
}
