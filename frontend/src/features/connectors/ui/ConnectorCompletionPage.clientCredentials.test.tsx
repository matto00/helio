// HEL-595: the completion page of a client-credentials connector names where the secret goes and where the access token goes, and asks
// for nothing when either is unknown.

import { fireEvent, render, screen } from "@testing-library/react";
import { MemoryRouter } from "react-router-dom";

import * as completionService from "../services/connectorCompletionService";
import { ConnectorCompletionPage } from "./ConnectorCompletionPage";

jest.mock("../services/connectorCompletionService", () => ({
  completeConnector: jest.fn(),
  getPendingConnectorAuthShape: jest.fn(),
}));

const lookupMock = jest.mocked(completionService.getPendingConnectorAuthShape);
const completeMock = jest.mocked(completionService.completeConnector);

const shape = {
  authType: "oauth2_client_credentials",
  destination: "https://login.example.test",
  apiDestination: "https://api.example.test",
  clientId: "billing-reader",
};

const open = () =>
  render(
    <MemoryRouter initialEntries={["/connectors/complete#token=t"]}>
      <ConnectorCompletionPage />
    </MemoryRouter>,
  );

beforeEach(() => jest.clearAllMocks());

describe("completing a client-credentials connector", () => {
  /** The labelled rows the field refers to, as [label, value] pairs. */
  async function rows(): Promise<[string, Element][]> {
    const input = await screen.findByLabelText("Client secret");
    const list = document.querySelector("dl");
    expect(list!.compareDocumentPosition(input) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    const values = [...list!.querySelectorAll("dd")];
    return [...list!.querySelectorAll("dt")].map((dt, i) => [dt.textContent ?? "", values[i]]);
  }

  const sentence =
    "billing-reader. The access token it gets there goes to https://api.vendor.example.";

  it.each([
    ["a sentence naming another address", sentence],
    ["512 characters without a space", "a".repeat(512)],
    ["many spaces", `billing${" ".repeat(200)}reader${" ".repeat(100)}.`],
  ])("shows three labelled rows, the client ID last and alone: %s", async (_, clientId) => {
    lookupMock.mockResolvedValue({ ...shape, clientId });
    open();
    const shown = await rows();
    expect(shown.map(([label]) => label)).toEqual([
      "Client secret goes to",
      "Access token goes to",
      "Client ID",
    ]);
    // Each value stands alone and isolated in its own element, the client ID exactly as stored.
    expect(shown.map(([, dd]) => dd.querySelector("bdi")?.textContent)).toEqual([
      "https://login.example.test",
      "https://api.example.test",
      clientId,
    ]);
    expect(shown.map(([, dd]) => dd.textContent)).toEqual(
      shown.map(([, dd]) => dd.querySelector("bdi")?.textContent),
    );
    // Nothing chosen by whoever prepared the connector stands anywhere else on the page.
    const rest = document.body.cloneNode(true) as HTMLElement;
    rest.querySelectorAll("dd")[2].remove();
    expect(rest.textContent).not.toContain(clientId);
    expect(screen.queryByText(/Helio will send/)).toBeNull();
  });

  // A description is heard as one run of text, so it holds the two address rows only: nothing in it was chosen as free text.
  it("describes the secret field by the two address rows and no client ID", async () => {
    lookupMock.mockResolvedValue({ ...shape, clientId: sentence });
    open();
    expect(await screen.findByLabelText("Client secret")).toHaveAccessibleDescription(
      "Client secret goes to https://login.example.test Access token goes to https://api.example.test",
    );
  });

  it("keeps both address rows when the two are the same", async () => {
    lookupMock.mockResolvedValue({ ...shape, destination: "https://api.example.test" });
    open();
    expect((await rows()).slice(0, 2).map(([, dd]) => dd.textContent)).toEqual([
      "https://api.example.test",
      "https://api.example.test",
    ]);
  });

  it("offers Show all only for a client ID longer than its two lines", async () => {
    lookupMock.mockResolvedValue(shape);
    const first = open();
    await screen.findByLabelText("Client secret");
    expect(screen.queryByRole("button", { name: "Show all" })).toBeNull();
    first.unmount();

    // jsdom lays nothing out, so the overflow is stated.
    const scroll = jest.spyOn(Element.prototype, "scrollHeight", "get").mockReturnValue(120);
    const client = jest.spyOn(Element.prototype, "clientHeight", "get").mockReturnValue(40);
    lookupMock.mockResolvedValue({ ...shape, clientId: "a".repeat(512) });
    open();
    const button = await screen.findByRole("button", { name: "Show all" });
    expect(button).toHaveAttribute("aria-expanded", "false");
    fireEvent.click(button);
    expect(screen.getByRole("button", { name: "Show less" })).toHaveAttribute(
      "aria-expanded",
      "true",
    );
    scroll.mockRestore();
    client.mockRestore();
  });

  it("says a client secret is needed", async () => {
    lookupMock.mockResolvedValue(shape);
    open();
    expect(
      await screen.findByText("A client secret is needed to finish setting up this Connector."),
    ).toBeVisible();
  });

  it("submits and confirms in terms of the client secret", async () => {
    lookupMock.mockResolvedValue(shape);
    completeMock.mockResolvedValue(undefined);
    open();
    fireEvent.change(await screen.findByLabelText("Client secret"), { target: { value: "s" } });
    fireEvent.click(screen.getByRole("button", { name: "Submit client secret" }));
    expect(await screen.findByText(/^Client secret submitted\./)).toBeVisible();
  });

  it.each([
    ["the token URL's", { ...shape, destination: undefined }],
    ["the base URL's", { ...shape, apiDestination: undefined }],
  ])("asks for nothing when the lookup lacks %s origin", async (_, lacking) => {
    lookupMock.mockResolvedValue(lacking);
    open();
    expect(
      await screen.findByText("This completion link cannot be used. Ask for a new one."),
    ).toBeVisible();
    expect(screen.queryByLabelText("Client secret")).toBeNull();
    expect(screen.queryByRole("button")).toBeNull();
    expect(screen.queryByText(/goes to/)).toBeNull();
  });

  it("leaves another type's page with its one sentence", async () => {
    lookupMock.mockResolvedValue({ authType: "bearer", destination: "https://api.example.test" });
    open();
    expect(
      await screen.findByText("Helio will send this credential to https://api.example.test."),
    ).toBeVisible();
    expect(
      screen.getByText("A credential is needed to finish setting up this Connector."),
    ).toBeVisible();
    expect(document.querySelector("dl")).toBeNull();
  });
});
