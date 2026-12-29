/**
 * `create_google_sheets_data_source` (HEL-514 D8): the schema, description and handler, in a narrow module (as `connectorHandlers.ts`) so a unit
 * test imports it without `write.ts`'s compile cost. The registration is one line in `write.ts`.
 *
 * A Sheets source is a `rest_api` source on an `oauth2` connector with provider `google_sheets`; the backend derives the whole request from
 * `parameters {spreadsheetId, tab, range}`. The tool finds that connector (or creates it), creates the source, and returns the backend's
 * envelope. It adds no token or credential field and sends none: the read uses the owner's Google grant, which only the web app can make.
 */

import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import type { CallToolResult } from "@modelcontextprotocol/sdk/types.js";
import { z } from "zod";
import type { HelioApi } from "../helioApi.js";
import { parseSpreadsheetId } from "./spreadsheetId.js";
import { guarded } from "./writeResult.js";

export const GOOGLE_SHEETS_SOURCE_DESCRIPTION =
  "Create a data source that reads a range of a Google Sheet. Give `name`, `spreadsheetId` (the spreadsheet ID or a full docs.google.com " +
  "Sheets URL; the ID is taken out of the URL), `tab` (the worksheet name) and `range` (A1 notation, e.g. A1:D100). The first row of the " +
  "range names the columns. The tool finds your Google Sheets connector and reuses it (the oldest, if there are several), or creates one " +
  'named "Google Sheets" the first time: there is no credential to give and this tool accepts no credential or token under any key. ' +
  "Returns the same envelope as create_rest_data_source: `source`, `inferredSchema` (null when the first read failed) and `fetchError`. " +
  "The source EXISTS after a `fetchError`; do not create it again. Reads are bounded: the first 1,000 rows (the source's row cap) are read, " +
  "and a range of more than 1,000 columns, a column name over 1,000 characters, more than 750,000 cells (columns times rows read), more " +
  "than 16,777,216 name characters (name characters times rows read) or more than 8 column names sharing a hash code is refused with a read-limit message in `fetchError` (narrow the range, then refresh the source); " +
  "`rowCapNotice` says when the sheet holds more rows than are read. Reads use the user's own Google grant, which can only be made in the " +
  "Helio web app (on the source's page under Sources, or in Add source, Google Sheets): when the first read fails and the user has no grant, the result carries a `note` " +
  "saying so. Relay that to the user: an agent cannot make the grant. After they connect, refresh the source. Read-only: the tool never " +
  "writes to the sheet. Google Sheets is a feature flag, off unless Helio turns it on for the user's account tier: when it is off the " +
  "backend refuses this tool's connector and source creates with 403 `FEATURE_OFF` and the tool reports that refusal as an error; tell " +
  "the user Google Sheets is not available for their account, and do not retry.";

export const googleSheetsSourceSchema = {
  name: z.string().min(1),
  spreadsheetId: z.string().min(1),
  tab: z.string().min(1),
  range: z.string().min(1),
};

const NO_GRANT_NOTE =
  "No Google account is connected for Sheets yet, so the source could not read the sheet. Ask the user to connect Google Sheets in the " +
  "Helio web app, on this source's page under Sources, then refresh this source. An agent cannot make the grant. If Connect is missing or " +
  'answers "Google Sheets is not available yet", Google Sheets is off for this account or server, and the user cannot connect until it is turned on.';

export function registerGoogleSheetsSourceTool(server: McpServer, api: HelioApi): void {
  server.registerTool(
    "create_google_sheets_data_source",
    {
      title: "Create data source (Google Sheets)",
      description: GOOGLE_SHEETS_SOURCE_DESCRIPTION,
      inputSchema: googleSheetsSourceSchema,
    },
    (input) => createGoogleSheetsSourceHandler(api, input),
  );
}

export async function createGoogleSheetsSourceHandler(
  api: HelioApi,
  input: { name: string; spreadsheetId: string; tab: string; range: string },
): Promise<CallToolResult> {
  const spreadsheetId = parseSpreadsheetId(input.spreadsheetId);
  if (spreadsheetId === null) {
    return {
      content: [
        {
          type: "text",
          text: "spreadsheetId must be a Google spreadsheet ID (letters, digits, - and _) or a docs.google.com Sheets URL.",
        },
      ],
      isError: true,
    };
  }
  return guarded(async () => {
    const existing = await api.listGoogleSheetsConnectors();
    const connector = existing[0] ?? (await api.createGoogleSheetsConnector());
    const result = await api.createGoogleSheetsSource({
      name: input.name,
      connectorId: connector.id,
      spreadsheetId,
      tab: input.tab,
      range: input.range,
    });
    if (result.fetchError === null) return result;
    // Only the status route says whether a grant exists; the fetchError text is never parsed. A failed status read adds nothing.
    const connected = await api.getGoogleSheetsGrantConnected().catch(() => null);
    return connected === false ? { ...result, note: NO_GRANT_NOTE } : result;
  });
}
