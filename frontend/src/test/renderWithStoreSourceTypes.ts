import type { Connector } from "../features/connectors/types/connector";
import type { DataSource, SourceReferenceSummary } from "../features/sources/types/dataSource";

// The `sources` and `connectors` preload shapes of `renderWithStore` (split out so that file stays under the length budget).

export interface PreloadedSourcesState {
  items?: DataSource[];
  status?: "idle" | "loading" | "succeeded" | "failed";
  error?: string | null;
  /** HEL-554: preloads `AddSourceModal`'s open flag — needed to prove the
   *  unmount-cleanup guard (`SourcesPage.tsx`) red against the
   *  pre-cleanup build: a freshly-mounted `SourcesPage` with this `true`
   *  must NOT show the modal once the cleanup exists. */
  addModalOpen?: boolean;
  /** HEL-1258: preloads the server reference summary behind "Used by" and the delete warnings. */
  references?: Record<string, SourceReferenceSummary>;
  referencesStatus?: "idle" | "loading" | "succeeded" | "failed";
}

/** HEL-2227: preloads the connector list the Edit settings form waits for (to tell a Google Sheets source from plain REST). */
export interface PreloadedConnectorsState {
  items?: Connector[];
  status?: "idle" | "loading" | "succeeded" | "failed";
}
