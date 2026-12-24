// HEL-2252: the client side of the `bigquerySource` flag. The server already leaves the BigQuery brand out of the list for a user the flag is off
// for; on top of that the picker checks the user's answer, and the list shown before (or without) the server's one carries no BigQuery tile.

import { fireEvent, screen, waitFor } from "@testing-library/react";

import brandsOn from "../../../../../shared-test-fixtures/connector-brands/brands.json";
import { renderWithStore } from "../../../test/renderWithStore";
import { sheetsOnUser } from "../../../test/sheetsOn";
import type { ConnectorBrand } from "../../connectors/connectorBrands";
import { listConnectorBrands } from "../services/connectorService";
import { AddSourceModal } from "./AddSourceModal";
import { BRAND_FORMS } from "./brandForms";

jest.mock("../../connectors/services/connectorEntityService", () =>
  require("../test/AddSourceModalMockFactories").connectorEntityServiceMock(),
);
jest.mock("../services/connectorService", () =>
  require("../test/AddSourceModalMockFactories").connectorServiceMock(),
);
jest.mock("../services/dataSourceService", () =>
  require("../test/AddSourceModalMockFactories").dataSourceServiceMock(),
);

const LOADED_MARKER: ConnectorBrand = {
  id: "loaded_marker",
  displayName: "Loaded marker",
  kind: "csv",
  transport: "file",
  authTypes: ["none"],
  icon: { type: "generic", key: "file" },
};

function open(features: Record<string, boolean> | undefined) {
  const user = sheetsOnUser({ features });
  if (features === undefined) delete user.features;
  renderWithStore(<AddSourceModal onClose={jest.fn()} />, {
    auth: { status: "authenticated", currentUser: user },
  });
}

const bigQueryTile = () => screen.queryByRole("radio", { name: "Google BigQuery" });

beforeEach(() => {
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.setAttribute("open", "");
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.removeAttribute("open");
  });
  jest
    .mocked(listConnectorBrands)
    .mockResolvedValue([...(brandsOn as ConnectorBrand[]), LOADED_MARKER]);
});

describe("the Add source picker and the bigquerySource flag", () => {
  it("ties the bigquery brand to the flag, with no brand form of its own", () => {
    expect(BRAND_FORMS.bigquery?.feature).toBe("bigquerySource");
    expect(BRAND_FORMS.bigquery?.Form).toBeUndefined();
  });

  it.each([
    ["false", { bigquerySource: false }],
    ["missing", {}],
    ["no features object", undefined],
  ])(
    "shows no tile when the server's list carries it but the flag is %s for the user",
    async (_label, features) => {
      open(features);
      await screen.findByRole("radio", { name: "Loaded marker" });
      expect(bigQueryTile()).not.toBeInTheDocument();
    },
  );

  it("shows no tile before the server's list loads, even with the flag on", () => {
    jest.mocked(listConnectorBrands).mockReturnValue(new Promise(() => {}));
    open({ bigquerySource: true });
    expect(screen.getAllByRole("radio")).not.toHaveLength(0);
    expect(bigQueryTile()).not.toBeInTheDocument();
  });

  it("shows no tile when the list fails to load", async () => {
    jest.mocked(listConnectorBrands).mockRejectedValue(new Error("network error"));
    open({ bigquerySource: true });
    await waitFor(() => expect(listConnectorBrands).toHaveBeenCalled());
    expect(bigQueryTile()).not.toBeInTheDocument();
  });

  it("shows the tile, and then the BigQuery form with no Preview schema footer, when the flag is on", async () => {
    open({ bigquerySource: true });
    await screen.findByRole("radio", { name: "Loaded marker" });
    fireEvent.click(screen.getByRole("radio", { name: "Google BigQuery" }));
    expect(screen.getByLabelText("Project ID")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Preview schema" })).not.toBeInTheDocument();
  });
});
