import { configureStore } from "@reduxjs/toolkit";

import { clearAuth } from "../../auth/state/authSlice";
import * as folderService from "../services/resourceFolderService";
import {
  createResourceFolder,
  deleteResourceFolder,
  fetchResourceFolders,
  moveResourceToFolder,
  renameResourceFolder,
  resourceFoldersReducer,
  setResourceFolderCollapsed,
} from "./resourceFoldersSlice";

jest.mock("../services/resourceFolderService");
const service = jest.mocked(folderService);

const finance = { id: "f-1", name: "Finance", collapsed: false, createdAt: "2026-01-01T00:00:00Z" };
const ops = { id: "f-2", name: "Ops", collapsed: false, createdAt: "2026-01-02T00:00:00Z" };

function makeStore() {
  return configureStore({ reducer: { resourceFolders: resourceFoldersReducer } });
}

async function loaded() {
  service.fetchResourceFolders.mockResolvedValue({
    folders: [finance, ops],
    assignments: [{ itemId: "p-1", folderId: "f-1" }],
  });
  const store = makeStore();
  await store.dispatch(fetchResourceFolders("pipeline"));
  return store;
}

describe("resourceFoldersSlice", () => {
  beforeEach(() => jest.resetAllMocks());

  it("loads one kind and leaves the others untouched", async () => {
    const store = await loaded();
    const state = store.getState().resourceFolders;
    expect(state.pipeline.folders).toEqual([finance, ops]);
    expect(state.pipeline.assignments).toEqual({ "p-1": "f-1" });
    expect(state.pipeline.status).toBe("succeeded");
    expect(state.source.status).toBe("idle");
    expect(state.connector.folders).toEqual([]);
    expect(service.fetchResourceFolders).toHaveBeenCalledWith("pipeline");
  });

  it("does not refetch a loaded kind, but retries after a failure", async () => {
    const store = await loaded();
    await store.dispatch(fetchResourceFolders("pipeline"));
    expect(service.fetchResourceFolders).toHaveBeenCalledTimes(1);

    service.fetchResourceFolders.mockRejectedValueOnce(new Error("x"));
    await store.dispatch(fetchResourceFolders("source"));
    expect(store.getState().resourceFolders.source.status).toBe("failed");
    service.fetchResourceFolders.mockResolvedValueOnce({ folders: [], assignments: [] });
    await store.dispatch(fetchResourceFolders("source"));
    expect(store.getState().resourceFolders.source.status).toBe("succeeded");
  });

  it("creates and renames a folder under its own kind", async () => {
    const store = await loaded();
    service.createResourceFolder.mockResolvedValue({ ...finance, id: "f-9", name: "New" });
    await store.dispatch(createResourceFolder({ kind: "source", name: "New" }));
    expect(store.getState().resourceFolders.source.folders.map((f) => f.name)).toEqual(["New"]);
    expect(store.getState().resourceFolders.pipeline.folders).toHaveLength(2);

    service.updateResourceFolder.mockResolvedValue({ ...finance, name: "Money" });
    await store.dispatch(
      renameResourceFolder({ kind: "pipeline", folderId: "f-1", name: "Money" }),
    );
    expect(store.getState().resourceFolders.pipeline.folders[0].name).toBe("Money");
  });

  it("deleting a folder unfiles its items", async () => {
    const store = await loaded();
    service.deleteResourceFolder.mockResolvedValue();
    await store.dispatch(deleteResourceFolder({ kind: "pipeline", folderId: "f-1" }));
    expect(store.getState().resourceFolders.pipeline.folders).toEqual([ops]);
    expect(store.getState().resourceFolders.pipeline.assignments).toEqual({});
  });

  it("collapses optimistically and rolls back when the save fails", async () => {
    const store = await loaded();
    let release: () => void = () => {};
    service.updateResourceFolder.mockReturnValue(
      new Promise((_, reject) => {
        release = () => reject(new Error("nope"));
      }),
    );
    const pending = store.dispatch(setResourceFolderCollapsed("pipeline", "f-1", true));
    expect(store.getState().resourceFolders.pipeline.folders[0].collapsed).toBe(true);
    release();
    await expect(pending).rejects.toBe("Failed to save folder state.");
    expect(store.getState().resourceFolders.pipeline.folders[0].collapsed).toBe(false);
  });

  it("moves optimistically, unfiles with null, and restores the previous filing on failure", async () => {
    const store = await loaded();
    service.moveResourceToFolder.mockResolvedValue();
    await store.dispatch(moveResourceToFolder("pipeline", "p-1", "f-2"));
    expect(store.getState().resourceFolders.pipeline.assignments).toEqual({ "p-1": "f-2" });
    expect(service.moveResourceToFolder).toHaveBeenCalledWith("pipeline", "p-1", "f-2");
    await store.dispatch(moveResourceToFolder("pipeline", "p-1", null));
    expect(store.getState().resourceFolders.pipeline.assignments).toEqual({});

    service.moveResourceToFolder.mockRejectedValue(new Error("nope"));
    await expect(store.dispatch(moveResourceToFolder("pipeline", "p-1", "f-1"))).rejects.toBe(
      "Failed to move item.",
    );
    expect(store.getState().resourceFolders.pipeline.assignments).toEqual({});
  });

  it("resets every kind on sign-out", async () => {
    const store = await loaded();
    store.dispatch(clearAuth());
    const state = store.getState().resourceFolders;
    expect(state.pipeline).toEqual({ folders: [], assignments: {}, status: "idle", error: null });
  });
});
