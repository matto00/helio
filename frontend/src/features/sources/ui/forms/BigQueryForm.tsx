// HEL-527: the Google BigQuery source form, rendered inside AddSourceModal for the BigQuery brand tile. A service-account
// key (pasted or read from a .json file) plus a project, read either from one table or by a read-only query. The key
// is sent once, with the request, and cleared from this form as soon as a save resolves; the server never returns it.

import { useRef, useState, type ChangeEvent } from "react";

import "./BigQueryForm.css";
import { DataGrid, SegmentedRadioGroup, TextField, Textarea } from "../../../../shared/ui/index";
import type { ColumnDef, SegmentedOption } from "../../../../shared/ui/index";
import { useAppDispatch } from "../../../../hooks/reduxHooks";
import { inferBigQuerySource } from "../../state/sourcesSlice";
import type { BigQuerySourceConfigBody, InferredField } from "../../types/dataSource";
import { TestConnectionAffordance } from "../TestConnectionAffordance";

const INFERRED_FIELD_COLUMNS: ColumnDef[] = [
  { key: "name", header: "Field name" },
  { key: "dataType", header: "Type" },
  { key: "nullable", header: "Nullable", render: (_row, value) => (value ? "yes" : "no") },
];

type ReadMode = "table" | "query";

const READ_MODES: readonly SegmentedOption<ReadMode>[] = [
  { value: "table", label: "A table" },
  { value: "query", label: "A query" },
];

interface BigQueryFormProps {
  name: string;
  isSaving: boolean;
  /** Resolves when the save settles (either way), so the form can drop the key it holds. */
  onSave: (name: string, config: BigQuerySourceConfigBody) => Promise<void>;
}

export function BigQueryForm({ name, isSaving, onSave }: BigQueryFormProps) {
  const dispatch = useAppDispatch();

  const [projectId, setProjectId] = useState("");
  const [mode, setMode] = useState<ReadMode>("table");
  const [dataset, setDataset] = useState("");
  const [table, setTable] = useState("");
  const [query, setQuery] = useState("");
  const [location, setLocation] = useState("");
  const [serviceAccountKey, setServiceAccountKey] = useState("");
  const keyFileRef = useRef<HTMLInputElement>(null);

  const [isInferring, setIsInferring] = useState(false);
  const [inferError, setInferError] = useState<string | null>(null);
  const [inferredFields, setInferredFields] = useState<InferredField[] | null>(null);

  function buildConfig(): BigQuerySourceConfigBody {
    const trimmedLocation = location.trim();
    return {
      projectId: projectId.trim(),
      serviceAccountKey,
      ...(mode === "table" ? { dataset: dataset.trim(), table: table.trim() } : { query }),
      ...(trimmedLocation ? { location: trimmedLocation } : {}),
    };
  }

  async function handleKeyFile(event: ChangeEvent<HTMLInputElement>) {
    const file = event.target.files?.[0];
    if (file) setServiceAccountKey(await file.text());
  }

  async function handleInfer() {
    setIsInferring(true);
    setInferError(null);
    setInferredFields(null);
    const result = await dispatch(inferBigQuerySource(buildConfig()));
    if (inferBigQuerySource.fulfilled.match(result)) {
      setInferredFields(result.payload);
    } else {
      setInferError(
        typeof result.payload === "string"
          ? result.payload
          : "Failed to read from BigQuery. Check your settings and try again.",
      );
    }
    setIsInferring(false);
  }

  /** Drops the key from the form: the text and the chosen file, so the input shows no file and choosing the same one fires `change`. */
  function clearKey() {
    setServiceAccountKey("");
    if (keyFileRef.current) keyFileRef.current.value = "";
  }

  async function handleSave() {
    try {
      await onSave(name, buildConfig());
    } finally {
      clearKey();
    }
  }

  return (
    <div className="bigquery-form">
      <div className="add-source-modal__field">
        <label className="add-source-modal__label" htmlFor="bq-project">
          Project ID
        </label>
        <TextField
          id="bq-project"
          type="text"
          value={projectId}
          onChange={(e) => setProjectId(e.target.value)}
          placeholder="my-gcp-project"
        />
      </div>

      <div className="add-source-modal__field">
        <label className="add-source-modal__label" htmlFor="bq-key">
          Service account key (JSON)
        </label>
        <Textarea
          id="bq-key"
          mono
          value={serviceAccountKey}
          onChange={(e) => setServiceAccountKey(e.target.value)}
          placeholder="Paste the key file's contents, or choose the file below"
          rows={4}
          autoComplete="off"
          spellCheck={false}
        />
        <input
          ref={keyFileRef}
          type="file"
          aria-label="Service account key file"
          className="add-source-modal__input"
          accept=".json,application/json"
          onChange={(e) => void handleKeyFile(e)}
        />
        <p className="add-source-modal__hint">
          Grant the service account read-only access (BigQuery Data Viewer and BigQuery Job User).
          The key is stored encrypted and is never shown again. Helio requests the read-only scope
          and refuses any query that is not a SELECT or that would scan more than 1 GiB.
        </p>
      </div>

      <div className="add-source-modal__field">
        <span className="add-source-modal__label">Read</span>
        <SegmentedRadioGroup
          label="BigQuery read mode"
          options={READ_MODES}
          value={mode}
          onChange={setMode}
        />
      </div>

      {mode === "table" ? (
        <>
          <div className="add-source-modal__field">
            <label className="add-source-modal__label" htmlFor="bq-dataset">
              Dataset
            </label>
            <TextField
              id="bq-dataset"
              type="text"
              value={dataset}
              onChange={(e) => setDataset(e.target.value)}
            />
          </div>
          <div className="add-source-modal__field">
            <label className="add-source-modal__label" htmlFor="bq-table">
              Table
            </label>
            <TextField
              id="bq-table"
              type="text"
              value={table}
              onChange={(e) => setTable(e.target.value)}
            />
          </div>
        </>
      ) : (
        <div className="add-source-modal__field">
          <label className="add-source-modal__label" htmlFor="bq-query">
            Query
          </label>
          <Textarea
            id="bq-query"
            mono
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            placeholder="SELECT * FROM `my-project.my_dataset.my_table` LIMIT 100"
            rows={4}
          />
        </div>
      )}

      <div className="add-source-modal__field">
        <label className="add-source-modal__label" htmlFor="bq-location">
          Location (optional)
        </label>
        <TextField
          id="bq-location"
          type="text"
          value={location}
          onChange={(e) => setLocation(e.target.value)}
          placeholder="US"
        />
      </div>

      <div className="add-source-modal__actions add-source-modal__actions--between add-source-modal__wrap">
        <div className="bigquery-form__actions-group add-source-modal__wrap">
          <button
            type="button"
            className="add-source-modal__btn add-source-modal__btn--secondary"
            onClick={() => void handleInfer()}
            disabled={isInferring || isSaving}
          >
            {isInferring ? "Reading…" : "Infer schema"}
          </button>
          <TestConnectionAffordance type="bigquery" buildConfig={buildConfig} />
        </div>
        <button
          type="button"
          className="add-source-modal__btn add-source-modal__btn--primary"
          onClick={() => void handleSave()}
          disabled={isSaving || isInferring || inferredFields === null}
        >
          {isSaving ? "Creating…" : "Create source"}
        </button>
      </div>

      {inferError && (
        <p className="add-source-modal__error" role="alert">
          {inferError}
        </p>
      )}

      {inferredFields !== null && inferredFields.length > 0 && (
        <div>
          <p className="add-source-modal__preview-hint">
            Connection successful — {inferredFields.length} field
            {inferredFields.length !== 1 ? "s" : ""} inferred:
          </p>
          <DataGrid
            variant="preview"
            rows={inferredFields as unknown as Record<string, unknown>[]}
            columns={INFERRED_FIELD_COLUMNS}
          />
        </div>
      )}

      {inferredFields !== null && inferredFields.length === 0 && (
        <p className="add-source-modal__empty">Connection succeeded but no fields were detected.</p>
      )}
    </div>
  );
}
