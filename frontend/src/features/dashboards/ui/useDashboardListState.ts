import {
  useEffect,
  useRef,
  useState,
  type ChangeEvent,
  type FormEvent,
  type KeyboardEvent,
} from "react";

import {
  createDashboard,
  deleteDashboard,
  duplicateDashboard,
  exportDashboard,
  importDashboard,
  renameDashboard,
} from "../state/dashboardsSlice";
import { useAppSelector } from "../../../hooks/reduxHooks";
import { useBuildOwnDashboardAction } from "../hooks/useBuildOwnDashboardAction";
import { useInFlightGuard } from "../../../hooks/useInFlightGuard";
import type { DashboardSnapshot } from "../types/dashboard";
import {
  createDashboardFolder,
  fetchDashboardFolders,
  moveDashboardToFolder,
} from "../state/dashboardFoldersSlice";
import { useShareDialog } from "../state/shareDialogContext";
import type { AppDispatch } from "../../../store/store";

export function useDashboardListState(dispatch: AppDispatch) {
  const { items, selectedDashboardId, status, error } = useAppSelector((state) => state.dashboards);
  const {
    folders,
    assignments,
    error: foldersError,
  } = useAppSelector((state) => state.dashboardFolders);
  const [isCreateMode, setIsCreateMode] = useState(false);
  const [isFolderCreateMode, setIsFolderCreateMode] = useState(false);
  const [folderName, setFolderName] = useState("");
  const [folderCreateError, setFolderCreateError] = useState<string | null>(null);
  const [movingId, setMovingId] = useState<string | null>(null);
  const [name, setName] = useState("");
  const [isSaving, setIsSaving] = useState(false);
  const [createError, setCreateError] = useState<string | null>(null);
  const [confirmDeleteId, setConfirmDeleteId] = useState<string | null>(null);
  const [editingId, setEditingId] = useState<string | null>(null);
  const [editingName, setEditingName] = useState("");
  const [editingError, setEditingError] = useState<string | null>(null);
  const [renameStatus, setRenameStatus] = useState<"idle" | "saving">("idle");
  // Shared failure surface for Duplicate/Export/Delete (F-031) — none of
  // these has its own dedicated error slot the way rename's inline input
  // does, so a single per-dashboard {id, message} keeps the three from
  // silently swallowing a rejected dispatch.
  const [actionError, setActionError] = useState<{ dashboardId: string; message: string } | null>(
    null,
  );
  const [filterQuery, setFilterQuery] = useState("");
  // HEL-1782: a footer row while the user owns no dashboard (every listed one is shared with them).
  const buildOwn = useBuildOwnDashboardAction();
  const currentUserId = useAppSelector((state) => state.auth?.currentUser?.id ?? null);
  // HEL-590 (evaluation-1.md CR4): opens the dialog via shell-level context rather than local
  // state + a locally-rendered `DashboardShareDialog` -- see `shareDialogContext.tsx`'s docstring
  // for why (this component's DOM subtree is hidden entirely below the desktop breakpoint).
  const shareDialog = useShareDialog();
  const cancelledRef = useRef(false);

  useEffect(() => {
    void dispatch(fetchDashboardFolders());
  }, [dispatch]);

  async function handleCreateFolder(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const trimmed = folderName.trim();
    if (trimmed.length === 0) return;
    setFolderCreateError(null);
    try {
      await dispatch(createDashboardFolder({ name: trimmed })).unwrap();
      setFolderName("");
      setIsFolderCreateMode(false);
    } catch (err) {
      setFolderCreateError(typeof err === "string" ? err : "Failed to create folder.");
    }
  }

  async function handleMove(dashboardId: string, folderId: string | null) {
    setMovingId(null);
    setActionError(null);
    try {
      await dispatch(moveDashboardToFolder({ dashboardId, folderId })).unwrap();
    } catch {
      setActionError({ dashboardId, message: "Failed to move dashboard." });
    }
  }
  const { isPending: isDuplicatePending, guardedRun: guardedDuplicateRun } =
    useInFlightGuard<string>();

  async function handleCreateDashboard(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const normalizedName = name.trim();
    if (normalizedName.length === 0) {
      return;
    }

    setIsSaving(true);
    setCreateError(null);
    try {
      await dispatch(createDashboard({ name: normalizedName })).unwrap();
      setName("");
      setIsCreateMode(false);
    } catch (err) {
      // HEL-548 D6a — bind the thunk's own (now-specific, D6) rejection
      // message instead of a hardcoded generic string, matching every other
      // `.unwrap()` catch in this file.
      setCreateError(typeof err === "string" ? err : "Failed to create dashboard.");
    } finally {
      setIsSaving(false);
    }
  }

  function startEditing(dashboardId: string, currentName: string) {
    setConfirmDeleteId(null);
    setEditingId(dashboardId);
    setEditingName(currentName);
    setEditingError(null);
    setRenameStatus("idle");
    cancelledRef.current = false;
  }

  function cancelEditing() {
    cancelledRef.current = true;
    setEditingId(null);
    setEditingError(null);
    setRenameStatus("idle");
  }

  async function commitRename(dashboardId: string) {
    if (cancelledRef.current) return;
    const trimmed = editingName.trim();
    if (trimmed.length === 0) {
      setEditingError("Name must not be blank.");
      return;
    }
    setRenameStatus("saving");
    setEditingError(null);
    try {
      await dispatch(renameDashboard({ dashboardId, name: trimmed })).unwrap();
      setEditingId(null);
      setRenameStatus("idle");
    } catch (err) {
      // Keep the row in edit mode (matches SidebarItemList.onRename's
      // contract elsewhere in the app) so the failure is visible next to the
      // input instead of the box just quietly closing (F-031).
      setRenameStatus("idle");
      setEditingError(typeof err === "string" ? err : "Failed to rename dashboard.");
    }
  }

  function handleRenameKeyDown(event: KeyboardEvent<HTMLInputElement>, dashboardId: string) {
    if (event.key === "Enter") {
      void commitRename(dashboardId);
    } else if (event.key === "Escape") {
      cancelEditing();
    }
  }

  async function handleDeleteDashboard(dashboardId: string) {
    setActionError(null);
    try {
      await dispatch(deleteDashboard(dashboardId)).unwrap();
      setConfirmDeleteId(null);
    } catch {
      // Leave the Confirm/Cancel row open on failure (instead of closing it
      // as if the delete had succeeded) and surface the error inline so a
      // rejected delete isn't silently swallowed (F-031).
      setActionError({ dashboardId, message: "Failed to delete dashboard." });
    }
  }

  async function handleDuplicateDashboard(dashboardId: string) {
    setActionError(null);
    try {
      await dispatch(duplicateDashboard(dashboardId)).unwrap();
    } catch {
      setActionError({ dashboardId, message: "Failed to duplicate dashboard." });
    }
  }

  async function handleExportDashboard(dashboardId: string, dashboardName: string) {
    setActionError(null);
    try {
      await dispatch(exportDashboard({ dashboardId, dashboardName })).unwrap();
    } catch {
      setActionError({ dashboardId, message: "Failed to export dashboard." });
    }
  }

  async function handleImportFile(event: ChangeEvent<HTMLInputElement>) {
    const file = event.target.files?.[0];
    if (!file) return;

    setIsSaving(true);
    setCreateError(null);

    const reader = new FileReader();
    reader.onload = async (e) => {
      try {
        const text = e.target?.result as string;
        const snapshot = JSON.parse(text) as DashboardSnapshot;
        await dispatch(importDashboard(snapshot)).unwrap();
        setIsCreateMode(false);
      } catch (err) {
        setCreateError(typeof err === "string" ? err : "Failed to import dashboard.");
      } finally {
        setIsSaving(false);
        // Reset input so the same file can be re-selected
        event.target.value = "";
      }
    };
    reader.onerror = () => {
      setCreateError("Failed to read the selected file.");
      setIsSaving(false);
    };
    reader.readAsText(file);
  }

  return {
    items,
    selectedDashboardId,
    status,
    error,
    folders,
    assignments,
    foldersError,
    isCreateMode,
    setIsCreateMode,
    isFolderCreateMode,
    setIsFolderCreateMode,
    folderName,
    setFolderName,
    folderCreateError,
    setFolderCreateError,
    movingId,
    setMovingId,
    name,
    setName,
    isSaving,
    createError,
    setCreateError,
    confirmDeleteId,
    setConfirmDeleteId,
    editingId,
    editingName,
    setEditingName,
    editingError,
    setEditingError,
    renameStatus,
    actionError,
    setActionError,
    filterQuery,
    setFilterQuery,
    buildOwn,
    currentUserId,
    shareDialog,
    handleCreateFolder,
    handleMove,
    isDuplicatePending,
    guardedDuplicateRun,
    handleCreateDashboard,
    startEditing,
    commitRename,
    handleRenameKeyDown,
    handleDeleteDashboard,
    handleDuplicateDashboard,
    handleExportDashboard,
    handleImportFile,
  };
}
