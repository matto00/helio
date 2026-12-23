// HEL-514: shared fixtures and helpers of the Google Sheets form suites. The jest.mock calls stay in each suite (they hoist per file).

import { fireEvent, screen } from "@testing-library/react";

import { renderWithStore } from "../../../test/renderWithStore";
import { SHEETS_ON } from "../../../test/sheetsOn";
import { fetchConnectors } from "../../connectors/services/connectorEntityService";
import type { ConnectorBrand } from "../../connectors/connectorBrands";
import type { Connector } from "../../connectors/types/connector";
import { createRestSource } from "../services/dataSourceService";
import * as grantService from "./googleSheetsGrantService";
import { GoogleSheetsSourceForm } from "./GoogleSheetsSourceForm";

export const createMock = jest.mocked(createRestSource);
export const grant = jest.mocked(grantService);

export const acmeOAuth: ConnectorBrand = {
  id: "acme_sheets",
  displayName: "Acme Sheets",
  kind: "rest_api",
  transport: "http",
  authTypes: ["oauth2"],
  icon: { type: "generic", key: "sheet" },
  defaultBaseUrl: "https://sheets.example.test/v4",
  oauthProvider: "acme_provider",
};
export const sheetsConnector: Connector = {
  id: "conn-1",
  ownerId: "u1",
  name: "Acme sheet connector",
  kind: "rest_api",
  baseUrl: "https://sheets.example.test/v4",
  config: { authType: "oauth2", oauthProvider: "acme_provider", brand: "acme_sheets" },
  createdAt: "2026-01-01T00:00:00Z",
  updatedAt: "2026-01-01T00:00:00Z",
  dependentCount: 0,
  pending: false,
};
export const SOURCE = { id: "src-1", name: "Budget" };
export const URL_INPUT = "https://docs.google.com/spreadsheets/d/abc_123-X/edit#gid=0";

export function renderForm(
  props: Partial<React.ComponentProps<typeof GoogleSheetsSourceForm>> = {},
  // HEL-2216 set-up: the client checks the Sheets flag before it shows the grant panel; the form specs are about Sheets, so the user has it on.
  features: Record<string, boolean> = { ...SHEETS_ON },
) {
  const onCreated = jest.fn();
  const onClose = jest.fn();
  const onNameMissing = jest.fn();
  const onSubmitStart = jest.fn();
  renderWithStore(
    <GoogleSheetsSourceForm
      brand={acmeOAuth}
      brands={[acmeOAuth]}
      name="Budget"
      formId="sheets-test-form"
      onSubmitStart={onSubmitStart}
      onNameMissing={onNameMissing}
      onCreated={onCreated}
      onClose={onClose}
      {...props}
    />,
    {
      auth: {
        status: "authenticated",
        currentUser: {
          id: "user-1",
          email: "a@example.com",
          displayName: null,
          avatarUrl: null,
          createdAt: "2026-01-01T00:00:00Z",
          tier: "free",
          features,
        },
      },
    },
    "/sources?tab=1",
  );
  return { onCreated, onClose, onNameMissing, onSubmitStart };
}
export const sheetsForm = () => document.getElementById("sheets-test-form") as HTMLFormElement;

export async function fill(spreadsheet = URL_INPUT) {
  fireEvent.change(screen.getByLabelText("Spreadsheet"), { target: { value: spreadsheet } });
  fireEvent.change(screen.getByLabelText("Tab"), { target: { value: "Sheet1" } });
  fireEvent.change(screen.getByLabelText("Range"), { target: { value: "A1:D20" } });
  fireEvent.click(screen.getByRole("combobox", { name: "Connector" }));
  fireEvent.click(await screen.findByRole("option", { name: /Acme sheet connector/ }));
}
export const createButton = () => screen.getByRole("button", { name: "Create source" });

export function setUpSheetsFormMocks() {
  jest.clearAllMocks();
  window.sessionStorage.clear();
  jest.mocked(fetchConnectors).mockResolvedValue([sheetsConnector]);
  grant.getGoogleSheetsGrantStatus.mockResolvedValue({ connected: true });
  // On the wire an absent Option is omitted, never null (schemas/sources/create-source-response.schema.json).
  createMock.mockResolvedValue({ source: SOURCE } as never);
}
