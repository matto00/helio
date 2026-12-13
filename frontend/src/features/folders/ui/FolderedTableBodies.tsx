import { Fragment, useState, type HTMLAttributes, type ReactNode } from "react";

import { InlineError } from "../../../shared/chrome/InlineError";
import { FolderHeader } from "../../../shared/folders/FolderHeader";
import { MovePicker } from "../../../shared/folders/MovePicker";
import { useFolderDrag } from "../../../shared/folders/useFolderDrag";
import type { ResourceFoldersController } from "./useResourceFolders";
import "./FolderedTableBodies.css";

/** What a row renderer gets besides its item: drag wiring for the `<tr>`, and the "Move to" opener for its actions. */
export interface FolderedRowContext {
  dragProps: HTMLAttributes<HTMLElement> | undefined;
  /** False when the user has no folder yet (the control would have nowhere to go). */
  canMove: boolean;
  startMove: () => void;
}

interface FolderedTableBodiesProps<T extends { id: string; name: string }> {
  /** Absent: the plain single body, as before folders existed. */
  folderState?: ResourceFoldersController;
  /** Already sorted by the table's active column; the order is kept inside every group. */
  rows: T[];
  /** Columns of the table, so a header, move or error row spans them all. */
  colSpan: number;
  /** Plural noun for the folder delete warning, e.g. "pipelines". */
  itemNoun: string;
  /** The row(s) of one item; spread `dragProps` on the `<tr>` and call `startMove` from the actions cell. */
  renderRow: (item: T, context: FolderedRowContext) => ReactNode;
}

/** The `<tbody>` set of a foldered overview table (HEL-2035): one body per folder in creation order (a header row
 *  spanning every column, then its rows), then Unfiled; with no folders a single plain body, exactly as before folders
 *  existed. Rows can be dragged onto a folder header or Unfiled, and "Move to" opens the shared picker under the row. */
export function FolderedTableBodies<T extends { id: string; name: string }>({
  folderState,
  rows,
  colSpan,
  itemNoun,
  renderRow,
}: FolderedTableBodiesProps<T>) {
  const folders = folderState?.folders ?? [];
  const folderOf = folderState?.folderOf ?? (() => null);
  const actionError = folderState?.actionError ?? null;
  const [movingId, setMovingId] = useState<string | null>(null);
  const drag = useFolderDrag((itemId, folderId) => void folderState?.move(itemId, folderId));
  const canMove = folderState !== undefined && folders.length > 0;
  const clearActionError = () => folderState?.clearActionError();
  const move = (itemId: string, folderId: string | null) => folderState?.move(itemId, folderId);
  const setCollapsed = (folderId: string, collapsed: boolean) =>
    folderState?.setCollapsed(folderId, collapsed);

  function renderItem(item: T): ReactNode {
    return (
      <Fragment key={item.id}>
        {renderRow(item, {
          dragProps: canMove ? drag.itemProps(item.id) : undefined,
          canMove,
          startMove: () => {
            clearActionError();
            setMovingId(item.id);
          },
        })}
        {movingId === item.id && (
          <tr className="folder-table__extra-row">
            <td className="folder-table__header-cell" colSpan={colSpan}>
              <div className="folder-table__pin folder-table__pin--extra">
                <MovePicker
                  folders={folders}
                  currentFolderId={folderOf(item.id)}
                  itemId={item.id}
                  itemName={item.name}
                  label={`Move ${item.name} to folder`}
                  onPick={(folderId) => {
                    setMovingId(null);
                    return move(item.id, folderId);
                  }}
                  onCancel={() => setMovingId(null)}
                />
              </div>
            </td>
          </tr>
        )}
        {actionError?.itemId === item.id && (
          <tr className="folder-table__extra-row">
            <td className="folder-table__header-cell" colSpan={colSpan}>
              <div className="folder-table__pin folder-table__pin--extra">
                <InlineError error={actionError.message} />
              </div>
            </td>
          </tr>
        )}
      </Fragment>
    );
  }

  if (!canMove) return <tbody>{rows.map(renderItem)}</tbody>;

  const unfiled = rows.filter((row) => folderOf(row.id) === null);
  return (
    <>
      {folders.map((folder) => {
        const inFolder = rows.filter((row) => folderOf(row.id) === folder.id);
        return (
          <tbody
            key={folder.id}
            aria-label={`Folder ${folder.name}`}
            className={drag.isOver(folder.id) ? "folder-table__body--drop" : undefined}
            {...drag.targetProps(folder.id)}
          >
            <tr className="folder-table__header-row">
              <td className="folder-table__header-cell" colSpan={colSpan}>
                <div className="folder-table__pin">
                  <FolderHeader
                    name={folder.name}
                    moveFolderId={folder.id}
                    count={inFolder.length}
                    expanded={!folder.collapsed}
                    itemNoun={itemNoun}
                    onToggle={(collapsed) => setCollapsed(folder.id, collapsed)}
                    onRename={(name) => folderState!.renameFolder(folder.id, name)}
                    onDelete={() => folderState!.deleteFolder(folder.id)}
                  />
                </div>
              </td>
            </tr>
            {actionError?.itemId === folder.id && (
              <tr className="folder-table__extra-row">
                <td className="folder-table__header-cell" colSpan={colSpan}>
                  <div className="folder-table__pin folder-table__pin--extra">
                    <InlineError error={actionError.message} />
                  </div>
                </td>
              </tr>
            )}
            {!folder.collapsed && inFolder.map(renderItem)}
          </tbody>
        );
      })}
      {(unfiled.length > 0 || drag.dragging) && (
        <tbody
          aria-label="Unfiled"
          className={drag.isOver(null) ? "folder-table__body--drop" : undefined}
          {...drag.targetProps(null)}
        >
          <tr className="folder-table__header-row">
            <td className="folder-table__header-cell" colSpan={colSpan}>
              <div className="folder-table__pin">
                <h3 className="dashboard-list__folder-static-title">
                  <span className="dashboard-list__folder-name">Unfiled</span>
                  <span className="dashboard-list__folder-count">{unfiled.length}</span>
                </h3>
              </div>
            </td>
          </tr>
          {unfiled.map(renderItem)}
        </tbody>
      )}
    </>
  );
}
