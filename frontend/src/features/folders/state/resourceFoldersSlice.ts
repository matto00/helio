import {
  createAsyncThunk,
  createSlice,
  type PayloadAction,
  type ThunkAction,
  type UnknownAction,
} from "@reduxjs/toolkit";

import { clearAuth } from "../../auth/state/authSlice";
import { extractErrorMessage } from "../../../services/extractErrorMessage";
import {
  createResourceFolder as createRequest,
  deleteResourceFolder as deleteRequest,
  fetchResourceFolders as fetchRequest,
  moveResourceToFolder as moveRequest,
  updateResourceFolder as updateRequest,
} from "../services/resourceFolderService";
import type { ResourceFolder, ResourceKind } from "../types/resourceFolder";

export interface ResourceFoldersKindState {
  folders: ResourceFolder[];
  /** itemId -> folderId. */
  assignments: Record<string, string>;
  status: "idle" | "loading" | "succeeded" | "failed";
  error: string | null;
}

export type ResourceFoldersState = Record<ResourceKind, ResourceFoldersKindState>;

const emptyKind = (): ResourceFoldersKindState => ({
  folders: [],
  assignments: {},
  status: "idle",
  error: null,
});

const initialState = (): ResourceFoldersState => ({
  source: emptyKind(),
  pipeline: emptyKind(),
  connector: emptyKind(),
});

type FoldersRoot = { resourceFolders: ResourceFoldersState };
type FoldersThunk = ThunkAction<Promise<void>, FoldersRoot, unknown, UnknownAction>;

export const fetchResourceFolders = createAsyncThunk<
  Awaited<ReturnType<typeof fetchRequest>>,
  ResourceKind,
  { state: FoldersRoot; rejectValue: string }
>(
  "resourceFolders/fetch",
  async (kind, { rejectWithValue }) => {
    try {
      return await fetchRequest(kind);
    } catch (err) {
      return rejectWithValue(extractErrorMessage(err, "Failed to load folders."));
    }
  },
  {
    condition: (kind, { getState }) => {
      const { status } = getState().resourceFolders[kind];
      return status === "idle" || status === "failed";
    },
  },
);

export const createResourceFolder = createAsyncThunk<
  { kind: ResourceKind; folder: ResourceFolder },
  { kind: ResourceKind; name: string },
  { rejectValue: string }
>("resourceFolders/create", async ({ kind, name }, { rejectWithValue }) => {
  try {
    return { kind, folder: await createRequest(kind, name) };
  } catch (err) {
    return rejectWithValue(extractErrorMessage(err, "Failed to create folder."));
  }
});

export const renameResourceFolder = createAsyncThunk<
  { kind: ResourceKind; folder: ResourceFolder },
  { kind: ResourceKind; folderId: string; name: string },
  { rejectValue: string }
>("resourceFolders/rename", async ({ kind, folderId, name }, { rejectWithValue }) => {
  try {
    return { kind, folder: await updateRequest(kind, folderId, { name }) };
  } catch (err) {
    return rejectWithValue(extractErrorMessage(err, "Failed to rename folder."));
  }
});

export const deleteResourceFolder = createAsyncThunk<
  { kind: ResourceKind; folderId: string },
  { kind: ResourceKind; folderId: string },
  { rejectValue: string }
>("resourceFolders/delete", async ({ kind, folderId }, { rejectWithValue }) => {
  try {
    await deleteRequest(kind, folderId);
    return { kind, folderId };
  } catch (err) {
    return rejectWithValue(extractErrorMessage(err, "Failed to delete folder."));
  }
});

const resourceFoldersSlice = createSlice({
  name: "resourceFolders",
  initialState,
  reducers: {
    /** Optimistic collapse (and its rollback). */
    collapsedSet(
      state,
      action: PayloadAction<{ kind: ResourceKind; folderId: string; collapsed: boolean }>,
    ) {
      const { kind, folderId, collapsed } = action.payload;
      const folder = state[kind].folders.find((f) => f.id === folderId);
      if (folder) folder.collapsed = collapsed;
    },
    /** Optimistic filing (and its rollback); `folderId: null` unfiles. */
    assignmentSet(
      state,
      action: PayloadAction<{ kind: ResourceKind; itemId: string; folderId: string | null }>,
    ) {
      const { kind, itemId, folderId } = action.payload;
      if (folderId === null) delete state[kind].assignments[itemId];
      else state[kind].assignments[itemId] = folderId;
    },
  },
  extraReducers: (builder) => {
    builder
      .addCase(clearAuth, () => initialState())
      .addCase(fetchResourceFolders.pending, (state, action) => {
        state[action.meta.arg].status = "loading";
        state[action.meta.arg].error = null;
      })
      .addCase(fetchResourceFolders.fulfilled, (state, action) => {
        const target = state[action.meta.arg];
        target.status = "succeeded";
        target.folders = action.payload.folders;
        target.assignments = Object.fromEntries(
          action.payload.assignments.map((a) => [a.itemId, a.folderId]),
        );
      })
      .addCase(fetchResourceFolders.rejected, (state, action) => {
        state[action.meta.arg].status = "failed";
        state[action.meta.arg].error = action.payload ?? "Failed to load folders.";
      })
      .addCase(createResourceFolder.fulfilled, (state, action) => {
        state[action.payload.kind].folders.push(action.payload.folder);
      })
      .addCase(renameResourceFolder.fulfilled, (state, action) => {
        const folders = state[action.payload.kind].folders;
        const index = folders.findIndex((f) => f.id === action.payload.folder.id);
        if (index !== -1) folders[index] = action.payload.folder;
      })
      .addCase(deleteResourceFolder.fulfilled, (state, action) => {
        const target = state[action.payload.kind];
        target.folders = target.folders.filter((f) => f.id !== action.payload.folderId);
        for (const [itemId, folderId] of Object.entries(target.assignments)) {
          if (folderId === action.payload.folderId) delete target.assignments[itemId];
        }
      });
  },
});

export const resourceFoldersReducer = resourceFoldersSlice.reducer;
const { collapsedSet, assignmentSet } = resourceFoldersSlice.actions;

/** Optimistic: flips the flag now and puts it back (rejecting with the message) when the save fails. */
export function setResourceFolderCollapsed(
  kind: ResourceKind,
  folderId: string,
  collapsed: boolean,
): FoldersThunk {
  return async (dispatch) => {
    dispatch(collapsedSet({ kind, folderId, collapsed }));
    try {
      await updateRequest(kind, folderId, { collapsed });
    } catch (err) {
      dispatch(collapsedSet({ kind, folderId, collapsed: !collapsed }));
      throw extractErrorMessage(err, "Failed to save folder state.");
    }
  };
}

/** Optimistic move (`folderId: null` unfiles): the previous filing is read from state, restored when the save fails,
 *  and the failure rejects with the message to show. */
export function moveResourceToFolder(
  kind: ResourceKind,
  itemId: string,
  folderId: string | null,
): FoldersThunk {
  return async (dispatch, getState) => {
    const previous = getState().resourceFolders[kind].assignments[itemId] ?? null;
    dispatch(assignmentSet({ kind, itemId, folderId }));
    try {
      await moveRequest(kind, itemId, folderId);
    } catch (err) {
      dispatch(assignmentSet({ kind, itemId, folderId: previous }));
      throw extractErrorMessage(err, "Failed to move item.");
    }
  };
}
