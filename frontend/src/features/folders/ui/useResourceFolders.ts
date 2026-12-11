import { useCallback, useEffect, useMemo, useState } from "react";

import { useAppDispatch, useAppSelector } from "../../../hooks/reduxHooks";
import {
  createResourceFolder,
  deleteResourceFolder,
  fetchResourceFolders,
  moveResourceToFolder,
  renameResourceFolder,
  setResourceFolderCollapsed,
} from "../state/resourceFoldersSlice";
import type { ResourceKind } from "../types/resourceFolder";

export interface ResourceFolderActionError {
  /** The item whose move failed, or the folder whose collapse failed (ids never collide, both are UUIDs). */
  itemId: string;
  message: string;
}

/** One kind's folders for a list: loads them once, resolves an item's folder (a filing whose folder no longer exists
 *  counts as unfiled) and wraps every write. A failed move or collapse rolls back in the slice and surfaces here. */
export function useResourceFolders(kind: ResourceKind) {
  const dispatch = useAppDispatch();
  const state = useAppSelector((root) => root.resourceFolders[kind]);
  const [actionError, setActionError] = useState<ResourceFolderActionError | null>(null);

  useEffect(() => {
    void dispatch(fetchResourceFolders(kind));
  }, [dispatch, kind]);

  const folderIds = useMemo(() => new Set(state.folders.map((f) => f.id)), [state.folders]);
  const folderOf = useCallback(
    (itemId: string): string | null => {
      const folderId = state.assignments[itemId];
      return folderId !== undefined && folderIds.has(folderId) ? folderId : null;
    },
    [state.assignments, folderIds],
  );

  const createFolder = useCallback(
    async (name: string) => {
      await dispatch(createResourceFolder({ kind, name })).unwrap();
    },
    [dispatch, kind],
  );
  const renameFolder = useCallback(
    async (folderId: string, name: string) => {
      await dispatch(renameResourceFolder({ kind, folderId, name })).unwrap();
    },
    [dispatch, kind],
  );
  const deleteFolder = useCallback(
    async (folderId: string) => {
      await dispatch(deleteResourceFolder({ kind, folderId })).unwrap();
    },
    [dispatch, kind],
  );
  const setCollapsed = useCallback(
    (folderId: string, collapsed: boolean) => {
      setActionError(null);
      dispatch(setResourceFolderCollapsed(kind, folderId, collapsed)).catch((message: unknown) =>
        setActionError({
          itemId: folderId,
          message: typeof message === "string" ? message : "Failed to save folder state.",
        }),
      );
    },
    [dispatch, kind],
  );
  const move = useCallback(
    async (itemId: string, folderId: string | null) => {
      setActionError(null);
      try {
        await dispatch(moveResourceToFolder(kind, itemId, folderId));
      } catch (message) {
        setActionError({
          itemId,
          message: typeof message === "string" ? message : "Failed to move item.",
        });
      }
    },
    [dispatch, kind],
  );

  return {
    kind,
    folders: state.folders,
    status: state.status,
    error: state.error,
    folderOf,
    createFolder,
    renameFolder,
    deleteFolder,
    setCollapsed,
    move,
    actionError,
    clearActionError: () => setActionError(null),
  };
}

export type ResourceFoldersController = ReturnType<typeof useResourceFolders>;
