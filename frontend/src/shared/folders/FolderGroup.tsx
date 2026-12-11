import type { HTMLAttributes, ReactNode } from "react";

import { InlineError } from "../chrome/InlineError";
import { FolderHeader, type FolderHeaderProps } from "./FolderHeader";

interface FolderGroupProps extends Omit<FolderHeaderProps, "dropProps"> {
  /** Drop-target wiring from `useFolderDrag().targetProps(folderId)`; the whole group accepts a drop. */
  dropProps?: HTMLAttributes<HTMLElement>;
  /** True while a dragged item is over this group (visible drop state). */
  isDropTarget?: boolean;
  /** A failed write on this folder (e.g. its collapse), shown under the header whether or not it is expanded. */
  error?: string | null;
  children: ReactNode;
}

/** One folder in a context list: its header and, when expanded, its rows. Shared by the dashboards list and the
 *  sources and pipelines lists so every folder looks and behaves the same. */
export function FolderGroup({
  dropProps,
  isDropTarget = false,
  error = null,
  children,
  ...header
}: FolderGroupProps) {
  return (
    <section
      className={`dashboard-list__folder${isDropTarget ? " dashboard-list__folder--drop" : ""}`}
      aria-label={`Folder ${header.name}`}
      {...dropProps}
    >
      <FolderHeader {...header} />
      <InlineError error={error} />
      {header.expanded && children}
    </section>
  );
}

interface UnfiledGroupProps {
  count: number;
  dropProps?: HTMLAttributes<HTMLElement>;
  isDropTarget?: boolean;
  children: ReactNode;
}

/** The "Unfiled" group below the folders: a static title with the count, and a drop target that unfiles. */
export function UnfiledGroup({
  count,
  dropProps,
  isDropTarget = false,
  children,
}: UnfiledGroupProps) {
  return (
    <section
      className={`dashboard-list__folder${isDropTarget ? " dashboard-list__folder--drop" : ""}`}
      aria-label="Unfiled"
      {...dropProps}
    >
      <h3 className="dashboard-list__folder-static-title">
        <span className="dashboard-list__folder-name">Unfiled</span>
        <span className="dashboard-list__folder-count">{count}</span>
      </h3>
      {children}
    </section>
  );
}
