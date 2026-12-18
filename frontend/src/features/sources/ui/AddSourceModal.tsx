import { useRef, useState } from "react";

import "./AddSourceModal.css";
import { useAppDispatch } from "../../../hooks/reduxHooks";
import { useToast } from "../../toasts/hooks/useToast";
import { CsvForm } from "./forms/CsvForm";
import { ImageSourceForm } from "./forms/ImageSourceForm";
import { InferredFieldsTable } from "./InferredFieldsTable";
import type { EditableField } from "./InferredFieldsTable";
import { PdfSourceForm } from "./forms/PdfSourceForm";
import { RestApiForm } from "./forms/RestApiForm";
import { SourceBrandPicker } from "./SourceBrandPicker";
import { StaticSourceForm } from "./forms/StaticSourceForm";
import { SqlTab } from "./forms/SqlTab";
import { BigQueryForm } from "./forms/BigQueryForm";
import { TextSourceForm } from "./forms/TextSourceForm";
import { InlineError } from "../../../shared/chrome/InlineError";
import { Modal } from "../../../shared/ui/Modal";
import { TextField } from "../../../shared/ui/TextField";
import { useConnectorBrands } from "../hooks/useConnectorBrands";
import { useRestSourceForm } from "../hooks/useRestSourceForm";

import type { SourceType, Step } from "./AddSourceModalTypes";
import { useAddSourceModalHandlers } from "./useAddSourceModalHandlers";

/** HEL-516 evaluation-1.md CR2 — the modal's accessible name, exported so any collision guard
 *  that needs to detect "is an `AddSourceModal` already open" (currently only
 *  `CreateCommandActions.tsx`'s nested-instance check, design.md Decision 7) reads it from here
 *  rather than re-typing the literal — rewording this label can't silently turn that guard into
 *  a no-op. */
export const ADD_SOURCE_MODAL_ARIA_LABEL = "Add data source";

interface AddSourceModalProps {
  onClose: () => void;
  /** HEL-908 task 7.1 — invoked with the newly-created source's id right
   *  before `onClose`, so a caller composing this modal into a larger flow
   *  (the new-pipeline entry's "Create a new source" path) can chain the
   *  next step (`POST /api/pipelines` with `roots: [{ sourceId }]`)
   *  without re-deriving it from `sources.selectedSourceId`. Every one of
   *  this component's 7 create call sites already funnels through
   *  `finishCreate` (see its own doc comment), so this fires uniformly
   *  regardless of which source kind was created. */
  onCreated?: (sourceId: string) => void;
}

export function AddSourceModal({ onClose, onCreated }: AddSourceModalProps) {
  const dispatch = useAppDispatch();
  const { push: pushToast } = useToast();

  const [step, setStep] = useState<Step>("configure");
  const brands = useConnectorBrands();
  const [brandId, setBrandId] = useState("rest_api");
  // The brand's kind is validated server-side against the same kind set SourceType enumerates (ConnectorBrandRegistrySpec
  // pins brand kinds to the connector-types registry), so the narrowing needs no runtime guard.
  const sourceType = (brands.find((b) => b.id === brandId)?.kind ?? "rest_api") as SourceType;
  const [name, setName] = useState("");
  const restForm = useRestSourceForm();
  const [csvFile, setCsvFile] = useState<File | null>(null);
  const [fields, setFields] = useState<EditableField[]>([]);
  const [isLoading, setIsLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  // F-052: only one of the per-source-type "Source name" fields below is ever
  // mounted at once (they're mutually exclusive on `sourceType`), so a single
  // ref/invalid pair can serve all of them.
  const [nameInvalid, setNameInvalid] = useState(false);
  const nameInputRef = useRef<HTMLInputElement>(null);

  const {
    handleNameChange,
    handlePreview,
    handleCreate,
    handleCreateStatic,
    handleSqlSave,
    handleBigQuerySave,
    handleCreateText,
    handleCreatePdf,
    handleCreateImage,
    handleFieldChange,
  } = useAddSourceModalHandlers({
    dispatch,
    pushToast,
    onClose,
    onCreated,
    name,
    setName,
    nameInvalid,
    setNameInvalid,
    nameInputRef,
    setError,
    setIsLoading,
    setStep,
    setFields,
    fields,
    sourceType,
    restForm,
    csvFile,
  });

  const title = step === "configure" ? "Add data source" : "Preview schema";

  // Footer for the configure step (non-dataset, non-SQL, non-text, non-pdf,
  // non-image — those render their own self-contained form + footer since
  // they skip the configure -> preview schema-inference step).
  const configureFooter =
    step === "configure" &&
    sourceType !== "dataset" &&
    sourceType !== "sql" &&
    sourceType !== "bigquery" &&
    sourceType !== "text" &&
    sourceType !== "pdf" &&
    sourceType !== "image" ? (
      <>
        <button type="button" className="ui-modal-btn ui-modal-btn--secondary" onClick={onClose}>
          Cancel
        </button>
        <button
          type="submit"
          form="add-source-configure-form"
          className="ui-modal-btn ui-modal-btn--primary"
          disabled={isLoading || (sourceType === "rest_api" && !restForm.connector)}
        >
          {isLoading ? "Loading…" : "Preview schema"}
        </button>
      </>
    ) : null;

  const previewFooter =
    step === "preview" ? (
      <>
        <button
          type="button"
          className="ui-modal-btn ui-modal-btn--secondary"
          onClick={() => {
            setStep("configure");
            setError(null);
          }}
        >
          Back
        </button>
        <button
          type="submit"
          form="add-source-preview-form"
          className="ui-modal-btn ui-modal-btn--primary"
          disabled={isLoading}
        >
          {isLoading ? "Creating…" : "Create source"}
        </button>
      </>
    ) : null;

  const footer = configureFooter ?? previewFooter ?? undefined;

  return (
    <Modal
      open
      title={title}
      size="md"
      ariaLabel={ADD_SOURCE_MODAL_ARIA_LABEL}
      onClose={onClose}
      footer={footer}
    >
      {step === "configure" ? (
        <div className="add-source-modal__stack">
          <SourceBrandPicker brands={brands} value={brandId} onChange={setBrandId} />
          {sourceType === "dataset" ? (
            <div className="add-source-modal__stack">
              <div className="add-source-modal__field">
                <label className="add-source-modal__label" htmlFor="source-name-static">
                  Source name
                </label>
                <TextField
                  ref={nameInputRef}
                  id="source-name-static"
                  value={name}
                  onChange={handleNameChange}
                  placeholder="e.g. Reference table"
                  aria-label="Source name"
                  aria-invalid={nameInvalid}
                />
              </div>
              <StaticSourceForm
                name={name}
                onSubmit={(columns, rows) => void handleCreateStatic(columns, rows)}
                isLoading={isLoading}
                error={error}
                onCancel={onClose}
              />
            </div>
          ) : sourceType === "text" ? (
            <div className="add-source-modal__stack">
              <div className="add-source-modal__field">
                <label className="add-source-modal__label" htmlFor="source-name-text">
                  Source name
                </label>
                <TextField
                  ref={nameInputRef}
                  id="source-name-text"
                  value={name}
                  onChange={handleNameChange}
                  placeholder="e.g. Release notes"
                  aria-label="Source name"
                  aria-invalid={nameInvalid}
                />
              </div>
              <TextSourceForm
                onSubmit={(mode, file, textUrl) => void handleCreateText(mode, file, textUrl)}
                isLoading={isLoading}
                error={error}
                onCancel={onClose}
              />
            </div>
          ) : sourceType === "pdf" ? (
            <div className="add-source-modal__stack">
              <div className="add-source-modal__field">
                <label className="add-source-modal__label" htmlFor="source-name-pdf">
                  Source name
                </label>
                <TextField
                  ref={nameInputRef}
                  id="source-name-pdf"
                  value={name}
                  onChange={handleNameChange}
                  placeholder="e.g. Quarterly report"
                  aria-label="Source name"
                  aria-invalid={nameInvalid}
                />
              </div>
              <PdfSourceForm
                onSubmit={(mode, file, pdfUrl) => void handleCreatePdf(mode, file, pdfUrl)}
                isLoading={isLoading}
                error={error}
                onCancel={onClose}
              />
            </div>
          ) : sourceType === "image" ? (
            <div className="add-source-modal__stack">
              <div className="add-source-modal__field">
                <label className="add-source-modal__label" htmlFor="source-name-image">
                  Source name
                </label>
                <TextField
                  ref={nameInputRef}
                  id="source-name-image"
                  value={name}
                  onChange={handleNameChange}
                  placeholder="e.g. Product photo"
                  aria-label="Source name"
                  aria-invalid={nameInvalid}
                />
              </div>
              <ImageSourceForm
                onSubmit={(mode, file, imageUrl) => void handleCreateImage(mode, file, imageUrl)}
                isLoading={isLoading}
                error={error}
                onCancel={onClose}
              />
            </div>
          ) : (
            <form
              id="add-source-configure-form"
              className="add-source-modal__form"
              onSubmit={(e) => void handlePreview(e)}
            >
              <div className="add-source-modal__field">
                <label className="add-source-modal__label" htmlFor="source-name">
                  Source name
                </label>
                <TextField
                  ref={nameInputRef}
                  id="source-name"
                  value={name}
                  onChange={handleNameChange}
                  placeholder="e.g. Sales API"
                  aria-label="Source name"
                  aria-invalid={nameInvalid}
                />
              </div>

              {sourceType === "sql" ? (
                <SqlTab
                  name={name.trim()}
                  onSave={(n, cfg, inferred) => void handleSqlSave(n, cfg, inferred)}
                  isSaving={isLoading}
                />
              ) : sourceType === "bigquery" ? (
                <BigQueryForm name={name.trim()} onSave={handleBigQuerySave} isSaving={isLoading} />
              ) : sourceType === "rest_api" ? (
                <RestApiForm form={restForm} />
              ) : (
                <CsvForm onFileChange={(e) => setCsvFile(e.target.files?.[0] ?? null)} />
              )}

              <InlineError error={error} />
            </form>
          )}
        </div>
      ) : (
        <form
          id="add-source-preview-form"
          className="add-source-modal__form"
          onSubmit={(e) => void handleCreate(e)}
        >
          <p className="add-source-modal__preview-hint">
            Review the inferred fields. You can edit display names and data types before creating.
          </p>

          <InferredFieldsTable
            fields={fields}
            onFieldChange={handleFieldChange}
            sourceKind={sourceType === "csv" ? "csv" : "rest_api"}
          />

          <InlineError error={error} />
        </form>
      )}
    </Modal>
  );
}
