import { FolderPlus } from "lucide-react";
import { useState, type FormEvent, type ReactNode } from "react";

import { FolderCreateForm } from "../../../shared/folders/FolderCreateForm";
import { ICON_SIZE } from "../../../shared/ui/iconSize";
import type { ResourceFoldersController } from "./useResourceFolders";
import "./FolderCreateControl.css";

/** The open/closed state and inline form for creating a folder. `form` is null while closed. A failed create keeps the
 *  form open with the message (a duplicate name is the usual one). */
export function useFolderCreateForm(folderState: ResourceFoldersController, idPrefix: string) {
  const [open, setOpen] = useState(false);
  const [name, setName] = useState("");
  const [error, setError] = useState<string | null>(null);

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const trimmed = name.trim();
    if (trimmed.length === 0) return;
    try {
      await folderState.createFolder(trimmed);
      setName("");
      setError(null);
      setOpen(false);
    } catch (err) {
      setError(typeof err === "string" ? err : "Failed to create folder.");
    }
  }

  const form: ReactNode = open ? (
    <FolderCreateForm
      inputId={`${idPrefix}-folder-name`}
      onSubmit={handleSubmit}
      name={name}
      setName={setName}
      error={error}
    />
  ) : null;

  return {
    open,
    toggle: () => {
      setOpen((value) => !value);
      setError(null);
    },
    form,
  };
}

/** The "New folder" button and its inline form, for an overview page's toolbar. */
export function FolderCreateControl({
  folderState,
  idPrefix,
  size = "sm",
}: {
  folderState: ResourceFoldersController;
  /** Unique per surface: the overview page and the context list can both be on screen. */
  idPrefix: string;
  /** Match the primary button beside it: "sm" for Pipelines and Sources, "md" for Connectors. */
  size?: "sm" | "md";
}) {
  const { open, toggle, form } = useFolderCreateForm(folderState, idPrefix);
  return (
    <div className="folder-create-control">
      <button
        type="button"
        className={`folder-create-control__btn${size === "md" ? " folder-create-control__btn--md" : ""}`}
        onClick={toggle}
      >
        <FolderPlus size={ICON_SIZE.sm} aria-hidden="true" />
        {open ? "Cancel new folder" : "New folder"}
      </button>
      {form}
    </div>
  );
}
