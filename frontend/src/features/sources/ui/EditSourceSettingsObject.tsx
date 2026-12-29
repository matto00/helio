// HEL-2316: the Cloud Storage and S3 half of the edit-settings form: which files to read, the path, the format and the row cap. The
// bucket (for S3 also the region and endpoint) and the key decide where the stored key is used, so they are shown, never as inputs.

import { FormField, Select } from "../../../shared/ui/index";
import type { EditSourceSettingsForm } from "../editSettings/useEditSourceSettings";
import type { GcsSource, S3Source } from "../types/dataSource";
import { FORMAT_OPTIONS } from "./forms/objectFormatOptions";
import { ObjectPathFields } from "./forms/ObjectPathFields";
import { IntegerField } from "./forms/RestReadLimitsField";

interface EditSourceSettingsObjectProps {
  source: GcsSource | S3Source;
  form: EditSourceSettingsForm;
  errors: Record<string, string>;
}

function fixedRows(source: GcsSource | S3Source): Array<[string, string]> {
  if (source.type === "gcs") {
    return [
      ["Bucket", source.config.bucket],
      ["Service account", source.config.clientEmail],
    ];
  }
  const { bucket, region, endpoint } = source.config;
  return [
    ["Bucket", bucket],
    ["Region", region],
    ...(endpoint ? ([["Endpoint", endpoint]] as Array<[string, string]>) : []),
    ["Access key", "Stored"],
  ];
}

export function EditSourceSettingsObject({ source, form, errors }: EditSourceSettingsObjectProps) {
  const { state, set } = form;
  const formatId = `edit-${source.type}-format`;
  return (
    <>
      <div className="edit-source-settings__readonly">
        <span className="edit-source-settings__readonly-label">Location and key</span>
        <dl className="edit-source-settings__connection">
          {fixedRows(source).map(([label, value]) => (
            <div key={label} className="edit-source-settings__connection-row">
              <dt>{label}</dt>
              <dd>{value}</dd>
            </div>
          ))}
        </dl>
        <span className="edit-source-settings__readonly-hint">
          Fixed when the source is created, because they decide where the stored key is used. To
          change one, create a new source.
        </span>
      </div>

      <ObjectPathFields
        idPrefix={`edit-${source.type}`}
        filesToRead={state.filesToRead}
        onFilesToReadChange={(v) => set("filesToRead", v)}
        readWhich={state.readWhich}
        onReadWhichChange={(v) => set("readWhich", v)}
        objectKey={state.objectKey}
        onObjectKeyChange={(v) => set("objectKey", v)}
        error={errors.objectKey}
        listPermission={source.type === "gcs" ? "storage.objects.list" : "s3:ListBucket"}
        format={state.format}
      />
      <span className="edit-source-settings__readonly-hint">
        Another path reads other files in the same bucket with the stored key.
      </span>

      <FormField label="Format" htmlFor={formatId}>
        <Select
          id={formatId}
          value={state.format}
          options={FORMAT_OPTIONS}
          onChange={(v) => set("format", v)}
        />
      </FormField>

      <IntegerField
        label="Row cap"
        value={state.rowCap}
        placeholder="1000"
        hint="Most rows a run reads from this source (1 to 25000). Leave empty for the default."
        error={errors.rowCap}
        onChange={(v) => set("rowCap", v)}
      />
    </>
  );
}
