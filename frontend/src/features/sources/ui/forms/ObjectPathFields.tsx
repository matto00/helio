// HEL-583: the "Files to read" choice and the path field of the Cloud Storage and S3 forms. One file is one object, as
// before; a prefix or a pattern reads every matching object as one source, which needs a list permission the hint names.

import { FormField, Select, TextField } from "../../../../shared/ui/index";
import type { ObjectMatch, ObjectRefreshMode } from "../../types/gcsSourceConfig";

/** The form's choice: the empty string is "one file", sent as no `objectMatch` at all. */
export type FilesToRead = "" | ObjectMatch;

/** HEL-587: of a prefix's or pattern's files, which are read: the empty string is all of them, sent as no
 *  `refreshMode` at all. */
export type ReadWhich = "" | ObjectRefreshMode;

const FILES_TO_READ_OPTIONS = [
  { value: "", label: "One file" },
  { value: "prefix", label: "All files under a prefix" },
  { value: "glob", label: "Files matching a pattern" },
];

const READ_WHICH_OPTIONS = [
  { value: "", label: "All matching files" },
  { value: "newest", label: "Only the newest file" },
];

/** The `objectMatch` and `refreshMode` a form sends for its two choices: neither for one file. */
export function fileChoiceConfig(
  filesToRead: FilesToRead,
  readWhich: ReadWhich,
): { objectMatch?: ObjectMatch; refreshMode?: ObjectRefreshMode } {
  if (filesToRead === "") return {};
  return { objectMatch: filesToRead, ...(readWhich ? { refreshMode: readWhich } : {}) };
}

const PATH_FIELD: Record<FilesToRead, { label: string; placeholder: string; missing: string }> = {
  "": {
    label: "Object path",
    placeholder: "exports/orders.csv",
    missing: "Enter the object path, e.g. exports/orders.csv.",
  },
  prefix: {
    label: "Prefix",
    placeholder: "exports/2026/",
    missing: "Enter the prefix, e.g. exports/2026/.",
  },
  glob: {
    label: "Pattern",
    placeholder: "exports/*.csv",
    missing: "Enter the pattern, e.g. exports/*.csv.",
  },
};

/** The message for an empty path field. */
export function missingPathMessage(filesToRead: FilesToRead): string {
  return PATH_FIELD[filesToRead].missing;
}

const GLOB_SYNTAX = "* matches within a folder, ** across folders, ? one character.";

function newestHint(filesToRead: ObjectMatch, listPermission: string): string {
  const where = filesToRead === "prefix" ? "under this prefix" : "matching the pattern";
  const syntax = filesToRead === "glob" ? `${GLOB_SYNTAX} ` : "";
  return (
    `${syntax}Only the newest file ${where} is read: the one written to the bucket last (of two written at the ` +
    "same time, the later name), so uploading an old file again makes it the newest. Empty files are skipped. " +
    `The key also needs ${listPermission} to list the bucket.`
  );
}

function hintFor(
  filesToRead: FilesToRead,
  readWhich: ReadWhich,
  listPermission: string,
  format: string,
): string {
  if (filesToRead === "") return "One file in the bucket, e.g. exports/orders.csv.";
  if (readWhich === "newest") return newestHint(filesToRead, listPermission);
  const what =
    filesToRead === "prefix" ? "Every file whose path starts with this is read." : GLOB_SYNTAX;
  const parquet =
    format === "parquet"
      ? " Parquet files are slow to read: match about 10 small files at most."
      : "";
  return `${what} The key also needs ${listPermission} to list the bucket.${parquet}`;
}

interface ObjectPathFieldsProps {
  /** Unique on the page: the Add source dialog and a source's edit form can both be mounted. */
  idPrefix: string;
  filesToRead: FilesToRead;
  onFilesToReadChange: (value: FilesToRead) => void;
  readWhich: ReadWhich;
  onReadWhichChange: (value: ReadWhich) => void;
  objectKey: string;
  onObjectKeyChange: (value: string) => void;
  error?: string | null;
  /** The vendor's permission to list a bucket. */
  listPermission: string;
  /** The form's chosen format, `""` for "by extension". */
  format: string;
}

export function ObjectPathFields({
  idPrefix,
  filesToRead,
  onFilesToReadChange,
  readWhich,
  onReadWhichChange,
  objectKey,
  onObjectKeyChange,
  error,
  listPermission,
  format,
}: ObjectPathFieldsProps) {
  const id = `${idPrefix}-object`;
  const errorId = `${id}-error`;
  const field = PATH_FIELD[filesToRead];
  return (
    <>
      <FormField label="Files to read" htmlFor={`${idPrefix}-files`}>
        <Select
          id={`${idPrefix}-files`}
          value={filesToRead}
          options={FILES_TO_READ_OPTIONS}
          onChange={(value) => onFilesToReadChange(value as FilesToRead)}
        />
      </FormField>
      {filesToRead !== "" && (
        <FormField label="Of these, read" htmlFor={`${idPrefix}-which`}>
          <Select
            id={`${idPrefix}-which`}
            value={readWhich}
            options={READ_WHICH_OPTIONS}
            onChange={(value) => onReadWhichChange(value as ReadWhich)}
          />
        </FormField>
      )}
      <FormField
        label={field.label}
        htmlFor={id}
        error={error}
        errorId={errorId}
        hint={hintFor(filesToRead, readWhich, listPermission, format)}
      >
        <TextField
          id={id}
          value={objectKey}
          aria-invalid={error ? true : undefined}
          aria-describedby={error ? errorId : undefined}
          onChange={(e) => onObjectKeyChange(e.target.value)}
          placeholder={field.placeholder}
          autoComplete="off"
        />
      </FormField>
    </>
  );
}
