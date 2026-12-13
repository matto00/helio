import { httpClient } from "../../../services/httpClient";
import type { ResourceFolder, ResourceFolderList, ResourceKind } from "../types/resourceFolder";

/** The item collection each kind's move route hangs off (`PUT /api/<segment>/:id/folder`). */
const ITEM_SEGMENT: Record<ResourceKind, string> = {
  source: "data-sources",
  pipeline: "pipelines",
  connector: "connectors",
};

// eslint-disable-next-line no-restricted-syntax -- HEL-2117: passed to httpClient (axios applies the baseURL)
const foldersPath = (kind: ResourceKind) => `/api/${kind}-folders`;

export async function fetchResourceFolders(kind: ResourceKind): Promise<ResourceFolderList> {
  const response = await httpClient.get<ResourceFolderList>(foldersPath(kind));
  return response.data;
}

export async function createResourceFolder(
  kind: ResourceKind,
  name: string,
): Promise<ResourceFolder> {
  const response = await httpClient.post<ResourceFolder>(foldersPath(kind), { name });
  return response.data;
}

export async function updateResourceFolder(
  kind: ResourceKind,
  folderId: string,
  patch: { name?: string; collapsed?: boolean },
): Promise<ResourceFolder> {
  const response = await httpClient.patch<ResourceFolder>(
    `${foldersPath(kind)}/${folderId}`,
    patch,
  );
  return response.data;
}

export async function deleteResourceFolder(kind: ResourceKind, folderId: string): Promise<void> {
  await httpClient.delete(`${foldersPath(kind)}/${folderId}`);
}

/** `folderId: null` unfiles the item. */
export async function moveResourceToFolder(
  kind: ResourceKind,
  itemId: string,
  folderId: string | null,
): Promise<void> {
  await httpClient.put(`/api/${ITEM_SEGMENT[kind]}/${itemId}/folder`, { folderId });
}
