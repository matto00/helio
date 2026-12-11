// HEL-2035, the client half of the resource-folder wire seam: the requests the service sends equal the committed request
// fixtures, and the responses the real routes write (the committed response fixtures, written by
// `ResourceFolderSeamSpec`) are what the service hands back, for each of the three kinds.
import { readFileSync } from "fs";
import { resolve } from "path";

import { httpClient } from "../../../services/httpClient";
import {
  createResourceFolder,
  deleteResourceFolder,
  fetchResourceFolders,
  moveResourceToFolder,
  updateResourceFolder,
} from "./resourceFolderService";
import { RESOURCE_KINDS, type ResourceKind } from "../types/resourceFolder";

jest.mock("../../../services/httpClient", () => ({
  httpClient: {
    get: jest.fn(),
    post: jest.fn(),
    patch: jest.fn(),
    put: jest.fn(),
    delete: jest.fn(),
  },
}));
const http = jest.mocked(httpClient);

function fixture(name: string): unknown {
  return JSON.parse(
    readFileSync(
      resolve(__dirname, "../../../../../shared-test-fixtures/resource-folders", name),
      "utf8",
    ),
  );
}

const ITEM_PATH: Record<ResourceKind, string> = {
  source: "/api/data-sources",
  pipeline: "/api/pipelines",
  connector: "/api/connectors",
};

describe("resourceFolderService", () => {
  beforeEach(() => jest.resetAllMocks());

  it.each(RESOURCE_KINDS)("lists %s folders from the real route's body", async (kind) => {
    http.get.mockResolvedValue({ data: fixture("list-response.json") });
    await expect(fetchResourceFolders(kind)).resolves.toEqual(fixture("list-response.json"));
    expect(http.get).toHaveBeenCalledWith(`/api/${kind}-folders`);
  });

  it.each(RESOURCE_KINDS)("creates a %s folder with the fixture request body", async (kind) => {
    http.post.mockResolvedValue({ data: fixture("create-response.json") });
    const created = await createResourceFolder(kind, "Finance");
    expect(http.post).toHaveBeenCalledWith(`/api/${kind}-folders`, fixture("create-request.json"));
    expect(created).toEqual(fixture("create-response.json"));
  });

  it.each(RESOURCE_KINDS)("updates a %s folder with the fixture request body", async (kind) => {
    http.patch.mockResolvedValue({ data: fixture("update-response.json") });
    await updateResourceFolder(kind, "f-1", { name: "Finance", collapsed: true });
    expect(http.patch).toHaveBeenCalledWith(
      `/api/${kind}-folders/f-1`,
      fixture("update-request.json"),
    );
  });

  it.each(RESOURCE_KINDS)("deletes a %s folder", async (kind) => {
    http.delete.mockResolvedValue({});
    await deleteResourceFolder(kind, "f-1");
    expect(http.delete).toHaveBeenCalledWith(`/api/${kind}-folders/f-1`);
  });

  it.each(RESOURCE_KINDS)("files and unfiles a %s on its own item route", async (kind) => {
    http.put.mockResolvedValue({});
    await moveResourceToFolder(kind, "i-1", "{{FOLDER_1}}");
    expect(http.put).toHaveBeenLastCalledWith(
      `${ITEM_PATH[kind]}/i-1/folder`,
      fixture("move-request.json"),
    );
    await moveResourceToFolder(kind, "i-1", null);
    expect(http.put).toHaveBeenLastCalledWith(
      `${ITEM_PATH[kind]}/i-1/folder`,
      fixture("unfile-request.json"),
    );
  });
});
