// HEL-2227 D8: which Edit settings form a REST source gets. A Google Sheets source's request is derived by the server from its
// parameters, so its form edits those instead of the request. Sheets is recognised the way the server does it (the connector's own config:
// `authType` oauth2 and `oauthProvider` google_sheets), NOT by `brandOfConnector`, whose fallback brand list omits the Sheets brand.

import { useAppSelector } from "../../../hooks/reduxHooks";
import type { Connector } from "../../connectors/types/connector";
import type { RestSource, SqlSource } from "../types/dataSource";

export type RestSourceKind = "loading" | "sheets" | "rest";

export function isSheetsConnector(connector: Connector): boolean {
  return (
    connector.config.authType === "oauth2" && connector.config.oauthProvider === "google_sheets"
  );
}

/** `loading` while the connector list is idle or loading (the form shows no request controls and Save waits); `rest` when the list
 *  failed (today's REST controls; the server's 400 then names a derived field) or the source's connector is not a Sheets one. A SQL
 *  source is `rest` here and never waits: it has no connector. */
export function useRestSourceKind(source: RestSource | SqlSource): RestSourceKind {
  const connectors = useAppSelector((s) => s.connectors.items);
  const status = useAppSelector((s) => s.connectors.status);
  if (source.type !== "rest_api") return "rest";
  if (status === "idle" || status === "loading") return "loading";
  const connectorId = (source.config as unknown as { connectorId?: string }).connectorId;
  const connector = connectors.find((c) => c.id === connectorId);
  return connector && isSheetsConnector(connector) ? "sheets" : "rest";
}
