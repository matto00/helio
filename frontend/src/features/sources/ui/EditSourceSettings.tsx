// HEL-1907 D8: the "Edit settings" form of a REST, SQL, Cloud Storage, S3, BigQuery or Snowflake source. It sends exactly the keys whose controls the user touched (a cleared
// optional control as null); an untouched save sends nothing. Before any data-shaping change it asks for confirmation, naming how many
// pipelines read the source, because the server then re-reads the source and re-detects its column types. A `fetchError` (edit saved,
// previous schema kept) and a `400` are shown on the form. A re-read's `rowCapNotice` becomes a sticky warning toast (HEL-2235), because
// the form closes on success. BigQuery and Snowflake bill for reads, so their column reads (a confirmed save, "Re-read columns") run one
// at a time per source and are kept outside the form (HEL-2321, `columnReadsSlice.ts`).

import { useEffect, useRef, useState } from "react";

import { useAppDispatch, useAppSelector } from "../../../hooks/reduxHooks";
import { extractErrorMessage } from "../../../services/extractErrorMessage";
import { InlineError } from "../../../shared/chrome/InlineError";
import { ConfirmInline } from "../../../shared/ui/ConfirmInline";
import { useToast } from "../../toasts/hooks/useToast";
import {
  isEditableSource,
  isShapingPatch,
  type EditableSource,
} from "../editSettings/editSourceSettings";
import {
  COLUMN_READ,
  isWarehouseSource,
  rereadCost,
  type WarehouseSource,
} from "../editSettings/editWarehouseSettings";
import { useEditSourceSettings } from "../editSettings/useEditSourceSettings";
import { useRestSourceKind } from "../editSettings/useRestSourceKind";
import { useSqlStoredRows } from "../editSettings/useSqlStoredRows";
import { useColumnReadState } from "../hooks/useColumnReadState";
import { patchSourceConfig } from "../services/sourceConfigEditService";
import { columnOutcomeDismissed, readColumns, saveAndReadColumns } from "../state/columnReadsSlice";
import { fetchSourceReferences, fetchSources } from "../state/sourcesSlice";
import { sourceSampleDropped } from "../state/sourceSamplesSlice";
import type { SourceConfigPatch } from "../types/sourceConfigEdit";
import { messageOf } from "../utils/requestMessage";
import { rowCapNoticeToast } from "../utils/rowCapNoticeToast";
import { ColumnReadNotice } from "./ColumnReadNotice";
import { EditSourceSettingsObject } from "./EditSourceSettingsObject";
import { EditSourceSettingsRest } from "./EditSourceSettingsRest";
import { EditSourceSettingsSql } from "./EditSourceSettingsSql";
import { EditSourceSettingsWarehouse } from "./EditSourceSettingsWarehouse";
import { SqlRowsConfirm } from "./sql/SqlRowsConfirm";
import { SqlStoredRowsChoice } from "./sql/SqlStoredRowsChoice";
import { SQL_SYNC_TEXT } from "../types/sqlSync";
import "./EditSourceSettings.css";

interface EditSourceSettingsProps {
  source: EditableSource;
  onClose: () => void;
  /** An edit was saved (with or without a `fetchError`): anything read with the old settings is stale. */
  onSaved?: () => void;
}

export function EditSourceSettings({ source, onClose, onSaved }: EditSourceSettingsProps) {
  const dispatch = useAppDispatch();
  const { push: pushToast } = useToast();
  const form = useEditSourceSettings(source);
  // HEL-2227 D8: Save waits (REST only) until the connector list says whether this is a Sheets source.
  const kind = useRestSourceKind(source);
  const references = useAppSelector((s) => s.sources.references[source.id]);
  const referencesStatus = useAppSelector((s) => s.sources.referencesStatus);
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [pending, setPending] = useState<SourceConfigPatch | null>(null);
  const sqlRows = useSqlStoredRows(source, form.state, form.touched);
  // HEL-2279: whether rows go, or are kept, is read from the form when the save is sent and is never copied.
  const keepsRows = sqlRows.rowsInQuestion !== null && !sqlRows.clearsWithQuery;
  // The question before an edit removes stored rows, and the patch it is about.
  const [removal, setRemoval] = useState<{ patch: SourceConfigPatch; label: string } | null>(null);
  // A change of what decides the stored rows closes an open confirmation and ends a save that is still counting them.
  const rowsEdits = useRef(0);
  useEffect(() => {
    rowsEdits.current += 1;
    setPending(null);
    setRemoval(null);
  }, [sqlRows.rowsEdit]);
  const saveRef = useRef<HTMLButtonElement>(null);
  const focusSave = useRef(false);
  const [saving, setSaving] = useState(false);
  const [saveError, setSaveError] = useState<string | null>(null);
  const [fetchError, setFetchError] = useState<string | null>(null);

  const warehouse = isWarehouseSource(source) ? source : null;
  const columns = useColumnReadState(source.id);
  const running = warehouse ? columns.running : undefined;
  const busy = saving || running !== undefined;
  const [confirmingReread, setConfirmingReread] = useState(false);
  const rereadRef = useRef<HTMLButtonElement>(null);
  const focusReread = useRef(false);

  // A save or read of a billed source can end after this form is gone; `onClose` then belongs to whatever form is open.
  const mounted = useRef(true);
  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
    };
  }, []);

  // The "saved, but could not be read" notice belongs to the save it came from: touching the form again retires it.
  useEffect(() => {
    if (form.touched.size === 0) return;
    setFetchError(null);
    dispatch(columnOutcomeDismissed(source.id));
  }, [dispatch, source.id, form.touched]);

  // An open confirmation would start a second read once one is running (started elsewhere).
  useEffect(() => {
    if (running === undefined) return;
    setPending(null);
    setConfirmingReread(false);
  }, [running]);

  useEffect(() => {
    if (confirmingReread || !focusReread.current) return;
    focusReread.current = false;
    rereadRef.current?.focus();
  }, [confirmingReread]);

  useEffect(() => {
    if (referencesStatus === "idle") void dispatch(fetchSourceReferences());
  }, [dispatch, referencesStatus]);

  const pipelineCount = references
    ? references.pipelines.length + references.hiddenPipelineCount
    : 0;

  function saved(rowCapNotice: string | undefined) {
    const toast = rowCapNoticeToast(rowCapNotice);
    if (toast) pushToast(toast);
    // The other kinds' forms do not follow the stored values, so one opened again during its save must still close.
    if (mounted.current || !warehouse) onClose();
  }

  /** A confirmed save of a billed source: its column read is part of it, and `columns` keeps how it ended. */
  async function sendBilled(billed: WarehouseSource, patch: SourceConfigPatch) {
    try {
      const done = await dispatch(saveAndReadColumns(billed, patch, onSaved));
      // The notice shows a failed read, and the touched controls stay touched, so confirming again really looks again.
      if (!done || done.outcome.kind === "savedUnread") return;
      // This form closes, so there is nothing left to tell; a form that has gone leaves the outcome for the next one.
      if (mounted.current) dispatch(columnOutcomeDismissed(billed.id));
      saved(done.result.rowCapNotice);
    } catch (err) {
      if (!mounted.current) return;
      dispatch(columnOutcomeDismissed(billed.id));
      setSaveError(messageOf(err));
    }
  }

  useEffect(() => {
    if (removal !== null || !focusSave.current) return;
    focusSave.current = false;
    saveRef.current?.focus();
  }, [removal]);

  async function send(patch: SourceConfigPatch, clear = false) {
    setPending(null);
    setRemoval(null);
    setSaveError(null);
    setFetchError(null);
    dispatch(columnOutcomeDismissed(source.id));
    if (warehouse && isShapingPatch(patch, source.type)) return sendBilled(warehouse, patch);
    setSaving(true);
    try {
      const result = await (clear
        ? patchSourceConfig(source.id, patch, true)
        : patchSourceConfig(source.id, patch));
      // HEL-2316: rows read with the old settings are no longer this source's, whether or not the re-read worked.
      dispatch(sourceSampleDropped(source.id));
      onSaved?.();
      void dispatch(fetchSources());
      void dispatch(fetchSourceReferences());
      if (result.fetchError) {
        setFetchError(result.fetchError);
        if (!warehouse && isEditableSource(result.source)) form.rebase(result.source);
      } else {
        saved(result.rowCapNotice);
      }
    } catch (err) {
      setSaveError(messageOf(err));
    } finally {
      setSaving(false);
    }
  }

  function reread(billed: WarehouseSource) {
    setConfirmingReread(false);
    setSaveError(null);
    setFetchError(null);
    focusReread.current = true;
    void dispatch(readColumns(billed, "reread"));
  }

  function handleSave() {
    const { patch, errors: found } = form.build(kind === "sheets");
    setErrors(found);
    setSaveError(null);
    if (Object.keys(found).length > 0) return;
    if (Object.keys(patch).length === 0) {
      onClose();
      return;
    }
    if (sqlRows.removes || sqlRows.recounts) void askAboutRows(patch);
    else proceed(patch);
  }

  function proceed(patch: SourceConfigPatch) {
    if (isShapingPatch(patch, source.type)) setPending(patch);
    else void send(patch);
  }

  /** HEL-2279: rows are asked about by the number stored now; with none, the save is like any other. */
  async function askAboutRows(patch: SourceConfigPatch) {
    setSaving(true);
    const asked = rowsEdits.current;
    try {
      if (sqlRows.removes) {
        const label = await sqlRows.removalQuestion();
        if (asked !== rowsEdits.current) return;
        if (label === null) proceed(patch);
        else setRemoval({ patch, label });
      } else if (!(await sqlRows.questionCameDue()) && asked === rowsEdits.current) {
        proceed(patch);
      }
    } catch (err) {
      setSaveError(extractErrorMessage(err, SQL_SYNC_TEXT.readFailed));
    } finally {
      setSaving(false);
    }
  }

  const usedBy =
    pipelineCount > 0
      ? ` ${pipelineCount} ${pipelineCount === 1 ? "pipeline reads" : "pipelines read"} this source and will use the new settings on the next run.`
      : "";

  const confirmLabel =
    (isWarehouseSource(source)
      ? COLUMN_READ[source.type].confirm
      : keepsRows
        ? SQL_SYNC_TEXT.columnsAddedConfirm
        : "Changing this re-reads the source and re-detects its column types.") + usedBy;

  return (
    <section className="edit-source-settings" aria-label="Edit settings">
      <h4 className="eyebrow edit-source-settings__title">Edit settings</h4>
      {source.type === "sql" ? (
        <EditSourceSettingsSql
          source={source}
          form={form}
          errors={errors}
          storedRowsChoice={
            sqlRows.rowsInQuestion === null ? null : (
              <SqlStoredRowsChoice
                rows={sqlRows.rowsInQuestion}
                value={sqlRows.choice}
                onChange={sqlRows.setChoice}
                takeFocus={sqlRows.focusQuestion}
                onFocused={sqlRows.questionFocused}
              />
            )
          }
        />
      ) : source.type === "gcs" || source.type === "s3" ? (
        <EditSourceSettingsObject source={source} form={form} errors={errors} />
      ) : isWarehouseSource(source) ? (
        <EditSourceSettingsWarehouse source={source} form={form} errors={errors} />
      ) : (
        <EditSourceSettingsRest source={source} form={form} errors={errors} kind={kind} />
      )}
      <InlineError error={saveError} variant="banner" />
      <InlineError
        error={fetchError ? `Saved, but the source could not be read: ${fetchError}` : null}
        variant="banner"
      />
      {warehouse && (
        <ColumnReadNotice outcome={columns.outcome} hasColumns={source.inferredSchema.length > 0} />
      )}
      {removal ? (
        <SqlRowsConfirm
          label={removal.label + usedBy}
          onConfirm={() => void send(removal.patch, true)}
          onCancel={() => {
            focusSave.current = true;
            setRemoval(null);
          }}
        />
      ) : pending && !running ? (
        <ConfirmInline
          label={confirmLabel}
          confirmLabel="Save and re-read"
          cancelLabel="Back to editing"
          onConfirm={() => void send(pending, sqlRows.clearsWithQuery)}
          onCancel={() => setPending(null)}
        />
      ) : warehouse && confirmingReread && !running ? (
        <ConfirmInline
          label={
            rereadCost(warehouse) +
            (form.unsaved ? " It uses the saved settings, not your unsaved changes." : "")
          }
          confirmLabel="Re-read columns"
          cancelLabel="Back to editing"
          ignoreRepeatClicks
          onConfirm={() => reread(warehouse)}
          onCancel={() => {
            focusReread.current = true;
            setConfirmingReread(false);
          }}
        />
      ) : (
        <div className="edit-source-settings__actions">
          <button
            ref={saveRef}
            type="button"
            className="edit-source-settings__save"
            disabled={busy || kind === "loading"}
            onClick={handleSave}
          >
            {saving || running === "save" ? "Saving…" : "Save settings"}
          </button>
          <button
            type="button"
            className="edit-source-settings__cancel"
            disabled={saving}
            onClick={onClose}
          >
            {fetchError || columns.outcome?.kind === "savedUnread" ? "Close" : "Cancel"}
          </button>
          {warehouse && (
            // `aria-disabled`, not `disabled`: a disabled button drops the focus to the page body.
            <button
              ref={rereadRef}
              type="button"
              className="edit-source-settings__cancel"
              aria-disabled={busy || undefined}
              onClick={busy ? undefined : () => setConfirmingReread(true)}
            >
              {running === "reread" ? "Re-reading…" : "Re-read columns"}
            </button>
          )}
        </div>
      )}
    </section>
  );
}
