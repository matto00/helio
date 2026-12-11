import type { Dispatch, FormEvent, SetStateAction } from "react";

import { InlineError } from "../chrome/InlineError";
import { TextField } from "../ui/TextField";

interface FolderCreateFormProps {
  onSubmit: (event: FormEvent<HTMLFormElement>) => Promise<void>;
  name: string;
  setName: Dispatch<SetStateAction<string>>;
  error: string | null;
  /** Unique per list so two forms never share a label target. */
  inputId: string;
}

/** The "New folder" form, shared by every folder list. */
export function FolderCreateForm({
  onSubmit,
  name,
  setName,
  error,
  inputId,
}: FolderCreateFormProps) {
  return (
    <form className="dashboard-list__create" onSubmit={onSubmit}>
      <label className="dashboard-list__create-label" htmlFor={inputId}>
        Folder name
      </label>
      <TextField
        id={inputId}
        className="dashboard-list__create-input"
        type="text"
        value={name}
        onChange={(event) => setName(event.target.value)}
        placeholder="Daily"
        aria-label="Folder name"
        autoFocus
      />
      <button
        type="submit"
        className="dashboard-list__create-submit"
        disabled={name.trim().length === 0}
      >
        Create folder
      </button>
      <InlineError error={error} variant="banner" />
    </form>
  );
}
