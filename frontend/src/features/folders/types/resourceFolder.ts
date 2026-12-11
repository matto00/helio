/** The three resources that can be filed into per-user folders (HEL-2035). Dashboards keep their own folders. */
export type ResourceKind = "source" | "pipeline" | "connector";

export const RESOURCE_KINDS: readonly ResourceKind[] = ["source", "pipeline", "connector"];

/** A per-user folder of one kind. */
export interface ResourceFolder {
  id: string;
  name: string;
  collapsed: boolean;
  createdAt: string;
}

/** The caller's filing of one item (by id) into one of their folders of that kind. */
export interface ResourceFolderAssignment {
  itemId: string;
  folderId: string;
}

/** `GET /api/{kind}-folders`. */
export interface ResourceFolderList {
  folders: ResourceFolder[];
  assignments: ResourceFolderAssignment[];
}
