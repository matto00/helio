import type { ConnectorBrand } from "../../connectors/connectorBrands";
import { httpClient } from "../../../services/httpClient";

// HEL-2181: GET /api/connector-brands — the brands behind the Add source picker's tiles. (GET /api/connector-types,
// the per-kind capability registry, is for agents via helio-mcp's list_connector_types; the app no longer reads it.)

export async function listConnectorBrands(): Promise<ConnectorBrand[]> {
  const response = await httpClient.get<ConnectorBrand[]>("/api/connector-brands");
  return response.data;
}
