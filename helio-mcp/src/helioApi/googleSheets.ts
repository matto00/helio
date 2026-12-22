/**
 * `HelioApi` methods for the Google Sheets source tool (HEL-514 D8). One link of the `HelioApi` class chain, after `proposals`; every
 * result is mapped BY FIELD into an allow-listed shape (`id`, `name`, a boolean), never by spreading a backend row, so a connector's
 * `config`, `credentialId` or a grant's scopes and timestamps cannot reach a tool result however the backend shape changes. The calls
 * carry no credential: the connector is created with a literal empty one, because a Sheets connector's token is the owner's Google grant,
 * held by the backend and never returned by any route.
 */

import type { CreateSourceResult } from "../types.js";
import type { RawCreateSourceResponse } from "./types.js";
import { HelioApiProposals } from "./proposals.js";

export interface GoogleSheetsConnectorRef {
  id: string;
  name: string;
}

const SHEETS_BASE_URL = "https://sheets.googleapis.com/v4";
const PROVIDER = "google_sheets";

interface ConnectorRow {
  id: string;
  name: string;
  pending?: boolean;
  createdAt?: string;
  config?: { authType?: unknown; oauthProvider?: unknown };
}

export class HelioApiGoogleSheets extends HelioApiProposals {
  /** The caller's usable Google Sheets connectors, oldest first: `config.authType` `oauth2` and `config.oauthProvider` `google_sheets`,
   *  not pending. The same set the web UI derives to its Sheets brand, found without a brand-list fetch. */
  async listGoogleSheetsConnectors(): Promise<GoogleSheetsConnectorRef[]> {
    const res = await this.http.get<{ items: ConnectorRow[] }>("/api/connectors");
    return res.items
      .filter(
        (c) =>
          c.pending !== true &&
          c.config?.authType === "oauth2" &&
          c.config?.oauthProvider === PROVIDER,
      )
      .sort((a, b) => (a.createdAt ?? "").localeCompare(b.createdAt ?? ""))
      .map((c) => ({ id: c.id, name: c.name }));
  }

  /** Creates the Sheets connector: pinned base URL, `oauth2` + provider + brand, and a hardcoded empty credential. */
  async createGoogleSheetsConnector(): Promise<GoogleSheetsConnectorRef> {
    const c = await this.http.post<{ id: string; name: string }>("/api/connectors", {
      name: "Google Sheets",
      kind: "rest_api",
      baseUrl: SHEETS_BASE_URL,
      config: { authType: "oauth2", oauthProvider: PROVIDER, brand: PROVIDER },
      credential: "",
    });
    return { id: c.id, name: c.name };
  }

  /** Creates the source with `config.parameters`; the backend derives the request. Same envelope normalisation as `createRestDataSource`. */
  async createGoogleSheetsSource(input: {
    name: string;
    connectorId: string;
    spreadsheetId: string;
    tab: string;
    range: string;
  }): Promise<CreateSourceResult> {
    const raw = await this.http.post<RawCreateSourceResponse>("/api/sources", {
      name: input.name,
      type: "rest_api",
      config: {
        connectorId: input.connectorId,
        parameters: { spreadsheetId: input.spreadsheetId, tab: input.tab, range: input.range },
      },
    });
    return {
      source: raw.source,
      inferredSchema: raw.inferredSchema ?? null,
      rowCapNotice: raw.rowCapNotice ?? null,
      pagingNotice: raw.inferredSchema?.pagingNotice ?? null,
      fetchError: raw.fetchError ?? null,
    };
  }

  /** Whether the caller has a Google grant (`GET /api/google-sheets/oauth`, readable with a token; only start is session-only). */
  async getGoogleSheetsGrantConnected(): Promise<boolean> {
    const res = await this.http.get<{ connected?: unknown }>("/api/google-sheets/oauth");
    return res.connected === true;
  }
}
