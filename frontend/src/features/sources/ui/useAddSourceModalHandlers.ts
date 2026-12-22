import type { ChangeEvent, Dispatch, FormEvent, RefObject, SetStateAction } from "react";

import {
  createStaticSource,
  createSqlSource,
  createBigQuerySource,
  fetchSources,
  setSelectedSourceId,
} from "../state/sourcesSlice";
import type { AppDispatch } from "../../../store/store";
import type { useToast } from "../../toasts/hooks/useToast";
import type { BigQuerySourceConfigBody, InferredField, StaticColumn } from "../types/dataSource";
import {
  createImageSourceUpload,
  createImageSourceUrl,
  createRestSource,
  createTextSourceUpload,
  createTextSourceUrl,
  createPdfSourceUpload,
  createPdfSourceUrl,
  inferFromCsv,
  inferFromJson,
  type SqlSourceConfig,
} from "../services/dataSourceService";
import type { ImageIngestMode } from "./forms/ImageSourceForm";
import type { EditableField } from "./InferredFieldsTable";
import type { PdfIngestMode } from "./forms/PdfSourceForm";
import type { TextIngestMode } from "./forms/TextSourceForm";
import type { useRestSourceForm } from "../hooks/useRestSourceForm";
import { createCsvFromFields, describeCsvTooLarge } from "../utils/csvSourceCreate";
import { rowCapNoticeToast } from "../utils/rowCapNoticeToast";
import type { SourceType, Step } from "./AddSourceModalTypes";

// The create/preview handlers of `AddSourceModal`, extracted verbatim from its body as one helper hook
// (no state of its own): every parameter is a value the component already owns, under the same name.
interface AddSourceModalHandlersParams {
  dispatch: AppDispatch;
  pushToast: ReturnType<typeof useToast>["push"];
  onClose: () => void;
  onCreated: ((sourceId: string) => void) | undefined;
  name: string;
  setName: Dispatch<SetStateAction<string>>;
  nameInvalid: boolean;
  setNameInvalid: Dispatch<SetStateAction<boolean>>;
  nameInputRef: RefObject<HTMLInputElement | null>;
  setError: Dispatch<SetStateAction<string | null>>;
  setIsLoading: Dispatch<SetStateAction<boolean>>;
  setStep: Dispatch<SetStateAction<Step>>;
  setFields: Dispatch<SetStateAction<EditableField[]>>;
  fields: EditableField[];
  sourceType: SourceType;
  restForm: ReturnType<typeof useRestSourceForm>;
  csvFile: File | null;
}

export function useAddSourceModalHandlers({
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
}: AddSourceModalHandlersParams) {
  function handleNameChange(event: ChangeEvent<HTMLInputElement>) {
    setName(event.target.value);
    if (nameInvalid) setNameInvalid(false);
  }

  function flagNameInvalid(message: string) {
    setError(message);
    setNameInvalid(true);
    nameInputRef.current?.focus();
  }

  // F-008: every create handler ends the same way once the source exists —
  // refetch the list, select the new source so it's not silently buried, and
  // toast. Centralized here so none of the 7 call sites can drift again.
  //
  // HEL-535 D6 — the two thunk-dispatched paths (createStaticSource,
  // createSqlSource) already get a success toast from toastListeners.ts's
  // `.fulfilled` entry; without `{ toast: false }` those two would toast
  // twice per create (this function's own push, plus the listener's) while
  // the other five (direct service calls, no thunk, no listener) would only
  // ever get this one. Wording matches the listener's exactly ('created.'),
  // so the five direct-service paths and the two thunk paths read identically.
  function finishCreate(created: { id: string }, options: { toast?: boolean } = {}) {
    void dispatch(fetchSources());
    dispatch(setSelectedSourceId(created.id));
    if (options.toast !== false) {
      pushToast({ variant: "success", message: `Data source "${name.trim()}" created.` });
    }
    onCreated?.(created.id);
    onClose();
  }

  // HEL-2225: a create answer's `rowCapNotice` stays as a warning after the modal closes. No-op when the answer carries none.
  function pushRowCapNotice(notice: string | undefined) {
    const toast = rowCapNoticeToast(notice);
    if (toast) pushToast(toast);
  }

  async function handlePreview(event: FormEvent) {
    event.preventDefault();
    if (!name.trim()) {
      flagNameInvalid("Name is required.");
      return;
    }

    setIsLoading(true);
    setError(null);

    try {
      let inferred: InferredField[];
      if (sourceType === "rest_api") {
        // HEL-827: a Connector is required before save/test is enabled — the
        // UI never emits a create/preview request carrying a bare `url` with
        // no `connectorId` (retirement of the dual-support bare-url path).
        if (!restForm.connector) {
          setError("A Connector is required.");
          setIsLoading(false);
          return;
        }
        if (!restForm.endpoint.trim()) {
          setError("Endpoint path is required.");
          setIsLoading(false);
          return;
        }
        if (!restForm.validatePagination()) {
          setIsLoading(false);
          return;
        }
        inferred = await inferFromJson(restForm.buildRestSourceConfig());
      } else {
        if (!csvFile) {
          setError("CSV file is required.");
          setIsLoading(false);
          return;
        }
        inferred = await inferFromCsv(csvFile);
      }

      setFields(inferred.map((f) => ({ ...f })));
      setStep("preview");
    } catch (err: unknown) {
      setError(
        describeCsvTooLarge(err) ??
          "Failed to infer schema. Check the source configuration and try again.",
      );
    } finally {
      setIsLoading(false);
    }
  }

  async function handleCreate(event: FormEvent) {
    event.preventDefault();
    setIsLoading(true);
    setError(null);

    try {
      if (sourceType === "rest_api") {
        // Belt-and-braces: the form is locked after preview, so this only fires if that ever changes.
        if (!restForm.validatePagination()) {
          setIsLoading(false);
          return;
        }
        const { source, rowCapNotice } = await createRestSource(
          name.trim(),
          restForm.buildRestSourceConfig(),
          fields,
        );
        finishCreate(source);
        pushRowCapNotice(rowCapNotice);
      } else {
        // HEL-893: `createCsvFromFields` forces every field to `string`, so the UI can never
        // submit a non-string CSV type override even if the disabled Select is bypassed.
        const created = await createCsvFromFields(name.trim(), csvFile!, fields);
        finishCreate(created);
      }
    } catch (err: unknown) {
      setError(describeCsvTooLarge(err) ?? "Failed to create source.");
    } finally {
      setIsLoading(false);
    }
  }

  async function handleCreateStatic(columns: StaticColumn[], rows: unknown[][]) {
    if (!name.trim()) {
      flagNameInvalid("Name is required.");
      return;
    }
    setIsLoading(true);
    setError(null);
    try {
      const created = await dispatch(
        createStaticSource({ name: name.trim(), columns, rows }),
      ).unwrap();
      finishCreate(created, { toast: false });
    } catch {
      setError("Failed to create static source.");
    } finally {
      setIsLoading(false);
    }
  }

  async function handleSqlSave(
    sourceName: string,
    config: SqlSourceConfig,
    _inferredFields: InferredField[],
  ) {
    setIsLoading(true);
    setError(null);
    try {
      const created = await dispatch(createSqlSource({ name: sourceName, config })).unwrap();
      finishCreate(created, { toast: false });
    } catch (err: unknown) {
      const msg =
        typeof err === "string" && err
          ? err
          : err instanceof Error
            ? err.message
            : "Failed to create SQL source.";
      setError(msg);
    } finally {
      setIsLoading(false);
    }
  }

  // HEL-527: the key travels in `config` once; the form clears its copy after this resolves either way.
  async function handleBigQuerySave(sourceName: string, config: BigQuerySourceConfigBody) {
    setIsLoading(true);
    setError(null);
    try {
      const action = await dispatch(createBigQuerySource({ name: sourceName, config }));
      // Not `.unwrap()`: it drops the action's `meta`, where the create answer's `rowCapNotice` rides.
      if (createBigQuerySource.fulfilled.match(action)) {
        finishCreate(action.payload, { toast: false });
        pushRowCapNotice(action.meta.rowCapNotice);
      } else if (createBigQuerySource.rejected.match(action)) {
        throw action.payload || action.error.message || "Failed to create BigQuery source.";
      }
    } catch (err: unknown) {
      setError(
        typeof err === "string" && err
          ? err
          : err instanceof Error
            ? err.message
            : "Failed to create BigQuery source.",
      );
    } finally {
      setIsLoading(false);
    }
  }

  async function handleCreateText(mode: TextIngestMode, file: File | null, textUrl: string) {
    if (!name.trim()) {
      flagNameInvalid("Name is required.");
      return;
    }
    if (mode === "upload" && !file) {
      setError("A .txt or .md file is required.");
      return;
    }
    if (mode === "url" && !textUrl.trim()) {
      setError("URL is required.");
      return;
    }
    setIsLoading(true);
    setError(null);
    try {
      const created =
        mode === "upload"
          ? await createTextSourceUpload(name.trim(), file!)
          : await createTextSourceUrl(name.trim(), textUrl.trim());
      finishCreate(created);
    } catch {
      setError("Failed to create text source.");
    } finally {
      setIsLoading(false);
    }
  }

  async function handleCreatePdf(mode: PdfIngestMode, file: File | null, pdfUrl: string) {
    if (!name.trim()) {
      flagNameInvalid("Name is required.");
      return;
    }
    if (mode === "upload" && !file) {
      setError("A .pdf file is required.");
      return;
    }
    if (mode === "url" && !pdfUrl.trim()) {
      setError("URL is required.");
      return;
    }
    setIsLoading(true);
    setError(null);
    try {
      const created =
        mode === "upload"
          ? await createPdfSourceUpload(name.trim(), file!)
          : await createPdfSourceUrl(name.trim(), pdfUrl.trim());
      finishCreate(created);
    } catch {
      setError("Failed to create PDF source.");
    } finally {
      setIsLoading(false);
    }
  }

  async function handleCreateImage(mode: ImageIngestMode, file: File | null, imageUrl: string) {
    if (!name.trim()) {
      flagNameInvalid("Name is required.");
      return;
    }
    if (mode === "upload" && !file) {
      setError("An image file is required.");
      return;
    }
    if (mode === "url" && !imageUrl.trim()) {
      setError("URL is required.");
      return;
    }
    setIsLoading(true);
    setError(null);
    try {
      const created =
        mode === "upload"
          ? await createImageSourceUpload(name.trim(), file!)
          : await createImageSourceUrl(name.trim(), imageUrl.trim());
      finishCreate(created);
    } catch {
      setError("Failed to create image source.");
    } finally {
      setIsLoading(false);
    }
  }

  function handleFieldChange(index: number, key: keyof EditableField, value: string | boolean) {
    setFields((prev) => prev.map((f, i) => (i === index ? { ...f, [key]: value } : f)));
  }

  return {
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
  };
}
