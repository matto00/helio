// HEL-1907 D8: the "Edit settings" form of a REST, SQL, Cloud Storage or S3 source. It sends exactly the keys whose controls the user touched (a cleared
// optional control as null); an untouched save sends nothing. Before any data-shaping change it asks for confirmation, naming how many
// pipelines read the source, because the server then re-reads the source and re-detects its column types. A `fetchError` (edit saved,
// previous schema kept) and a `400` are shown on the form. A re-read's `rowCapNotice` becomes a sticky warning toast (HEL-2235), because
// the form closes on success.

import { isAxiosError } from "axios";
import { useEffect, useState } from "react";

import { useAppDispatch, useAppSelector } from "../../../hooks/reduxHooks";
import { InlineError } from "../../../shared/chrome/InlineError";
import { ConfirmInline } from "../../../shared/ui/ConfirmInline";
import { useToast } from "../../toasts/hooks/useToast";
import {
  isEditableSource,
  isShapingPatch,
  type EditableSource,
} from "../editSettings/editSourceSettings";
import { useEditSourceSettings } from "../editSettings/useEditSourceSettings";
import { useRestSourceKind } from "../editSettings/useRestSourceKind";
import { patchSourceConfig } from "../services/sourceConfigEditService";
import { fetchSourceReferences, fetchSources } from "../state/sourcesSlice";
import { sourceSampleDropped } from "../state/sourceSamplesSlice";
import type { SourceConfigPatch } from "../types/sourceConfigEdit";
import { rowCapNoticeToast } from "../utils/rowCapNoticeToast";
import { EditSourceSettingsObject } from "./EditSourceSettingsObject";
import { EditSourceSettingsRest } from "./EditSourceSettingsRest";
import { EditSourceSettingsSql } from "./EditSourceSettingsSql";
import "./EditSourceSettings.css";

interface EditSourceSettingsProps {
  source: EditableSource;
  onClose: () => void;
  /** An edit was saved (with or without a `fetchError`): anything read with the old settings is stale. */
  onSaved?: () => void;
}

function messageOf(err: unknown): string {
  if (isAxiosError(err)) {
    const data = err.response?.data as { message?: unknown; error?: unknown } | undefined;
    if (typeof data?.message === "string" && data.message) return data.message;
    if (typeof data?.error === "string" && data.error) return data.error;
  }
  return err instanceof Error && err.message ? err.message : "Failed to save the settings.";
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
  const [saving, setSaving] = useState(false);
  const [saveError, setSaveError] = useState<string | null>(null);
  const [fetchError, setFetchError] = useState<string | null>(null);

  // The "saved, but could not be read" notice belongs to the save it came from: touching the form again retires it.
  useEffect(() => {
    if (form.touched.size > 0) setFetchError(null);
  }, [form.touched]);

  useEffect(() => {
    if (referencesStatus === "idle") void dispatch(fetchSourceReferences());
  }, [dispatch, referencesStatus]);

  const pipelineCount = references
    ? references.pipelines.length + references.hiddenPipelineCount
    : 0;

  async function send(patch: SourceConfigPatch) {
    setPending(null);
    setSaving(true);
    setSaveError(null);
    setFetchError(null);
    try {
      const result = await patchSourceConfig(source.id, patch);
      // HEL-2316: rows read with the old settings are no longer this source's, whether or not the re-read worked.
      dispatch(sourceSampleDropped(source.id));
      onSaved?.();
      void dispatch(fetchSources());
      void dispatch(fetchSourceReferences());
      if (result.fetchError) {
        setFetchError(result.fetchError);
        if (isEditableSource(result.source)) form.rebase(result.source);
      } else {
        const toast = rowCapNoticeToast(result.rowCapNotice);
        if (toast) pushToast(toast);
        onClose();
      }
    } catch (err) {
      setSaveError(messageOf(err));
    } finally {
      setSaving(false);
    }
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
    if (isShapingPatch(patch, source.type)) setPending(patch);
    else void send(patch);
  }

  const confirmLabel =
    "Changing this re-reads the source and re-detects its column types." +
    (pipelineCount > 0
      ? ` ${pipelineCount} ${pipelineCount === 1 ? "pipeline reads" : "pipelines read"} this source and will use the new settings on the next run.`
      : "");

  return (
    <section className="edit-source-settings" aria-label="Edit settings">
      <h4 className="eyebrow edit-source-settings__title">Edit settings</h4>
      {source.type === "sql" ? (
        <EditSourceSettingsSql source={source} form={form} errors={errors} />
      ) : source.type === "gcs" || source.type === "s3" ? (
        <EditSourceSettingsObject source={source} form={form} errors={errors} />
      ) : (
        <EditSourceSettingsRest source={source} form={form} errors={errors} kind={kind} />
      )}
      <InlineError error={saveError} variant="banner" />
      <InlineError
        error={fetchError ? `Saved, but the source could not be read: ${fetchError}` : null}
        variant="banner"
      />
      {pending ? (
        <ConfirmInline
          label={confirmLabel}
          confirmLabel="Save and re-read"
          cancelLabel="Back to editing"
          onConfirm={() => void send(pending)}
          onCancel={() => setPending(null)}
        />
      ) : (
        <div className="edit-source-settings__actions">
          <button
            type="button"
            className="edit-source-settings__save"
            disabled={saving || kind === "loading"}
            onClick={handleSave}
          >
            {saving ? "Saving…" : "Save settings"}
          </button>
          <button
            type="button"
            className="edit-source-settings__cancel"
            disabled={saving}
            onClick={onClose}
          >
            {fetchError ? "Close" : "Cancel"}
          </button>
        </div>
      )}
    </section>
  );
}
