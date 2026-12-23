// HEL-2216 skeptic-final-5: the Add source modal reopened after a Google return (brand `google_sheets`) while `/api/connector-brands` has not
// answered. Sheets is not in the client's fallback list (a user the flag is off for must never see its tile), so the brand is unknown for a
// moment. The modal must not show the REST form in that moment (its fields and its own Retry would flash up under a toast that says the form
// is back); it shows a loading line until the list settles, then the Sheets form, or the REST fallback when the brand is truly absent.

import { act, screen, waitFor } from "@testing-library/react";
import { useEffect, useState } from "react";

import brandsOn from "../../../../../shared-test-fixtures/connector-brands/brands.json";
import { useAppDispatch } from "../../../hooks/reduxHooks";
import { renderWithSheetsOn } from "../../../test/sheetsOn";
import type { ConnectorBrand } from "../../connectors/connectorBrands";
import { fetchConnectors } from "../../connectors/services/connectorEntityService";
import { getGoogleSheetsGrantStatus } from "../googleSheets/googleSheetsGrantService";
import { listConnectorBrands } from "../services/connectorService";
import { setAddSourceReopen } from "../state/sourcesSlice";
import { AddSourceModal } from "./AddSourceModal";

jest.mock("../../connectors/services/connectorEntityService", () =>
  require("../test/AddSourceModalMockFactories").connectorEntityServiceMock(),
);
jest.mock("../services/connectorService", () =>
  require("../test/AddSourceModalMockFactories").connectorServiceMock(),
);
jest.mock("../services/dataSourceService", () =>
  require("../test/AddSourceModalMockFactories").dataSourceServiceMock(),
);
jest.mock("../googleSheets/googleSheetsGrantService", () => ({
  ...jest.requireActual("../googleSheets/googleSheetsGrantService"),
  getGoogleSheetsGrantStatus: jest.fn(),
}));

const ALL = brandsOn as ConnectorBrand[];

/** Saves the reopen first, then mounts the modal (the modal reads the saved reopen once, at mount, as the hosts do after a return). */
function ReopenedModal() {
  const dispatch = useAppDispatch();
  const [ready, setReady] = useState(false);
  useEffect(() => {
    dispatch(
      setAddSourceReopen({
        brandId: "google_sheets",
        values: { name: "Failed list", connectorId: null, spreadsheet: "abc_123", tab: "Sheet1", range: "A1:D10" },
        returnPath: "/sources",
        nested: false,
        savedAt: 1,
      }),
    );
    setReady(true);
  }, [dispatch]);
  return ready ? <AddSourceModal onClose={jest.fn()} /> : null;
}

let settle: { resolve: (b: ConnectorBrand[]) => void; reject: (e: Error) => void };

beforeEach(() => {
  jest.clearAllMocks();
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.setAttribute("open", "");
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.removeAttribute("open");
    this.dispatchEvent(new Event("close"));
  });
  jest.mocked(listConnectorBrands).mockReturnValue(
    new Promise<ConnectorBrand[]>((resolve, reject) => {
      settle = { resolve, reject };
    }),
  );
  jest.mocked(fetchConnectors).mockResolvedValue([]);
  jest.mocked(getGoogleSheetsGrantStatus).mockResolvedValue({ connected: true } as never);
});

const restFieldsShown = () =>
  screen.queryByLabelText("Endpoint path") !== null ||
  document.getElementById("source-name") !== null;

describe("AddSourceModal reopened on google_sheets before the brand list answers", () => {
  it("shows no REST form while the list is pending, then the Sheets form once it answers", async () => {
    renderWithSheetsOn(<ReopenedModal />, undefined, "/sources");
    await screen.findByRole("dialog");
    expect(restFieldsShown()).toBe(false);
    expect(screen.getByText("Loading…")).toBeInTheDocument();
    expect(screen.queryByLabelText("Spreadsheet")).not.toBeInTheDocument();

    await act(async () => settle.resolve(ALL));
    expect(await screen.findByLabelText("Spreadsheet")).toBeInTheDocument();
    expect(restFieldsShown()).toBe(false);
    expect(screen.queryByText("Loading…")).not.toBeInTheDocument();
  });

  it("falls back to the REST form, with no endless loading line, when the list fails", async () => {
    renderWithSheetsOn(<ReopenedModal />, undefined, "/sources");
    await screen.findByRole("dialog");
    await act(async () => settle.reject(new Error("down")));
    await waitFor(() => expect(restFieldsShown()).toBe(true));
    expect(screen.queryByText("Loading…")).not.toBeInTheDocument();
  });

  it("falls back to the REST form when the list has loaded without the brand (the flag is off)", async () => {
    renderWithSheetsOn(<ReopenedModal />, undefined, "/sources");
    await screen.findByRole("dialog");
    await act(async () => settle.resolve(ALL.filter((b) => b.id !== "google_sheets")));
    await waitFor(() => expect(restFieldsShown()).toBe(true));
    expect(screen.queryByText("Loading…")).not.toBeInTheDocument();
  });
});
