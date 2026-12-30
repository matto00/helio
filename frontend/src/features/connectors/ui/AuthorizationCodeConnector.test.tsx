// HEL-2275: the create form, the sign-in section, the list row and the completion page of an OAuth 2.0 sign-in connector.

import { configureStore } from "@reduxjs/toolkit";
import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { AxiosError, type AxiosResponse } from "axios";
import { Provider } from "react-redux";
import { MemoryRouter } from "react-router-dom";

import fixture from "../../../../../shared-test-fixtures/connectors/authorization-code.json";
import { authReducer } from "../../auth/state/authSlice";
import { toastsReducer } from "../../toasts/state/toastsSlice";
import { FALLBACK_CONNECTOR_BRANDS, type ConnectorBrand } from "../connectorBrands";
import * as completionService from "../services/connectorCompletionService";
import * as entityService from "../services/connectorEntityService";
import * as signInService from "../services/connectorSignInService";
import { connectorsReducer } from "../state/connectorsSlice";
import type { Connector, ConnectorConfig, ConnectorSignIn } from "../types/connector";
import { ConnectorCompletionPage } from "./ConnectorCompletionPage";
import { authTypeLabel } from "./ConnectorRow";
import { CreateConnectorModal } from "./CreateConnectorModal";
import { EditConnectorModal } from "./EditConnectorModal";

jest.mock("../services/connectorEntityService", () => ({
  fetchConnectors: jest.fn(),
  createConnector: jest.fn(),
  updateConnector: jest.fn(),
  deleteConnector: jest.fn(),
  rotateConnectorCredential: jest.fn(),
}));
jest.mock("../services/connectorCompletionService", () => ({
  completeConnector: jest.fn(),
  getPendingConnectorAuthShape: jest.fn(),
}));
jest.mock("../services/connectorSignInService", () => ({
  getRedirectAddress: jest.fn(),
  getConnector: jest.fn(),
  startSignIn: jest.fn(),
  disconnectSignIn: jest.fn(),
  redirectToProvider: jest.fn(),
}));

const createMock = jest.mocked(entityService.createConnector);
const fetchAllMock = jest.mocked(entityService.fetchConnectors);
const addressMock = jest.mocked(signInService.getRedirectAddress);
const getMock = jest.mocked(signInService.getConnector);
const startMock = jest.mocked(signInService.startSignIn);
const disconnectMock = jest.mocked(signInService.disconnectSignIn);
const redirectMock = jest.mocked(signInService.redirectToProvider);
const lookupMock = jest.mocked(completionService.getPendingConnectorAuthShape);

const restBrand = FALLBACK_CONNECTOR_BRANDS.find((b) => b.id === "rest_api") as ConnectorBrand;
const request = fixture.createRequest;
const block = request.config.authorizationCode;

const connector = (signIn: ConnectorSignIn): Connector => ({
  id: "c1",
  ownerId: "u1",
  name: request.name,
  kind: "rest_api",
  baseUrl: request.baseUrl,
  config: request.config as ConnectorConfig,
  createdAt: "2026-01-01T00:00:00Z",
  updatedAt: "2026-01-01T00:00:00Z",
  dependentCount: 0,
  pending: false,
  signIn,
});

function withStore(node: React.ReactNode) {
  const store = configureStore({
    reducer: { auth: authReducer, connectors: connectorsReducer, toasts: toastsReducer },
  });
  return render(<Provider store={store}>{node}</Provider>);
}

const type = (label: string | RegExp, value: string) =>
  fireEvent.change(screen.getByLabelText(label), { target: { value } });

function chooseSignIn() {
  fireEvent.click(screen.getByRole("combobox", { name: "Authentication type" }));
  fireEvent.click(screen.getByRole("option", { name: "OAuth 2.0 sign-in" }));
}

beforeEach(() => {
  jest.clearAllMocks();
  addressMock.mockResolvedValue(fixture.redirectAddress.redirectAddress);
  createMock.mockResolvedValue(connector(fixture.signIn.needsSignIn as ConnectorSignIn));
  fetchAllMock.mockResolvedValue([]);
  disconnectMock.mockResolvedValue();
  startMock.mockResolvedValue(fixture.start.authorizationUrl);
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.setAttribute("open", "");
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.removeAttribute("open");
    this.dispatchEvent(new Event("close"));
  });
});

describe("creating a sign-in connector", () => {
  it("shows the redirect address to register and sends the request of the shared fixture", async () => {
    withStore(<CreateConnectorModal brand={restBrand} onClose={jest.fn()} />);
    type("Name", request.name);
    type("Base URL", request.baseUrl);
    chooseSignIn();
    expect(await screen.findByLabelText("Redirect address")).toHaveValue(
      fixture.redirectAddress.redirectAddress,
    );
    expect(screen.getByRole("button", { name: "Copy the redirect address" })).toBeInTheDocument();
    type("Authorization URL", block.authorizationUrl);
    type("Token URL", block.tokenUrl);
    type("Client ID", block.clientId);
    type(/^Scope/, block.scope);
    type("Client secret", request.credential);
    fireEvent.click(screen.getByRole("button", { name: "Create connector" }));
    await waitFor(() => expect(createMock).toHaveBeenCalledTimes(1));
    expect(createMock).toHaveBeenCalledWith(request);
  });

  it("moves focus to a refused create's message, which the form may have scrolled past", async () => {
    createMock.mockRejectedValue(new Error("refused"));
    withStore(<CreateConnectorModal brand={restBrand} onClose={jest.fn()} />);
    type("Name", request.name);
    type("Base URL", request.baseUrl);
    chooseSignIn();
    await screen.findByLabelText("Authorization URL");
    fireEvent.click(screen.getByRole("button", { name: "Create connector" }));
    await waitFor(() => expect(document.querySelector(".inline-error")).not.toBeNull());
    expect(document.querySelector(".inline-error")!.parentElement).toHaveFocus();
  });

  it("says why on a server that is not set up, offers no fields and cannot create", async () => {
    addressMock.mockResolvedValue(null);
    withStore(<CreateConnectorModal brand={restBrand} onClose={jest.fn()} />);
    type("Name", request.name);
    type("Base URL", request.baseUrl);
    chooseSignIn();
    expect(
      await screen.findByText(
        "Signing in to a provider is not set up on this server. The server needs HELIO_API_URL and HELIO_APP_URL.",
      ),
    ).toBeInTheDocument();
    expect(screen.queryByLabelText("Token URL")).not.toBeInTheDocument();
    expect(screen.queryByLabelText("Client secret")).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Create connector" })).toBeDisabled();
  });
});

describe("the sign-in section of the edit form", () => {
  const open = async (signIn: ConnectorSignIn) => {
    getMock.mockResolvedValue(connector(signIn));
    withStore(<EditConnectorModal connector={connector(signIn)} onClose={jest.fn()} />);
    return within(await screen.findByRole("group", { name: "Sign-in" }));
  };

  it.each([
    ["not_signed_in", "Sign in", false],
    ["ended", "Sign in again", false],
    ["refused", "Sign in again", true],
  ])("offers what fits a %s connector", async (reason, action, canDisconnect) => {
    const section = await open({ state: "needs_sign_in", reason } as ConnectorSignIn);
    expect(await section.findByRole("button", { name: action })).toBeEnabled();
    expect(section.queryByRole("button", { name: "Disconnect" }) !== null).toBe(canDisconnect);
  });

  it("names the three origins before the browser leaves, and goes to the answered URL", async () => {
    const section = await open({ state: "needs_sign_in", reason: "not_signed_in" });
    expect(section.getByText("https://auth.vendor.example")).toBeInTheDocument();
    expect(section.getByText("https://login.vendor.example")).toBeInTheDocument();
    expect(section.getByText("https://api.vendor.example")).toBeInTheDocument();
    fireEvent.click(await section.findByRole("button", { name: "Sign in" }));
    await waitFor(() => expect(redirectMock).toHaveBeenCalledWith(fixture.start.authorizationUrl));
    expect(startMock).toHaveBeenCalledWith("c1");
  });

  it("says signing in is not set up when the server answers so", async () => {
    startMock.mockRejectedValue(
      new AxiosError("503", undefined, undefined, undefined, {
        status: 503,
        data: { code: "SIGN_IN_UNAVAILABLE" },
      } as AxiosResponse),
    );
    const section = await open({ state: "needs_sign_in", reason: "not_signed_in" });
    fireEvent.click(await section.findByRole("button", { name: "Sign in" }));
    expect(
      await section.findByText(/Signing in to a provider is not set up on this server/),
    ).toBeInTheDocument();
    expect(section.queryByText(/Try again/)).not.toBeInTheDocument();
  });

  it("keeps Disconnect when signing in again turns out not to be set up", async () => {
    startMock.mockRejectedValue(
      new AxiosError("503", undefined, undefined, undefined, {
        status: 503,
        data: { code: "SIGN_IN_UNAVAILABLE" },
      } as AxiosResponse),
    );
    const section = await open(fixture.signIn.signedIn as ConnectorSignIn);
    fireEvent.click(await section.findByRole("button", { name: "Sign in again" }));
    expect(
      await section.findByText(/Signing in to a provider is not set up on this server/),
    ).toBeInTheDocument();
    expect(section.queryByRole("button", { name: "Sign in again" })).not.toBeInTheDocument();
    getMock.mockResolvedValue(connector({ state: "needs_sign_in", reason: "not_signed_in" }));
    fireEvent.click(section.getByRole("button", { name: "Disconnect" }));
    await waitFor(() => expect(disconnectMock).toHaveBeenCalledWith("c1"));
    await waitFor(() =>
      expect(section.queryByRole("button", { name: "Disconnect" })).not.toBeInTheDocument(),
    );
  });

  it("says so when it will not follow the address it was given", async () => {
    redirectMock.mockReturnValue(false);
    const section = await open({ state: "needs_sign_in", reason: "not_signed_in" });
    fireEvent.click(await section.findByRole("button", { name: "Sign in" }));
    expect(
      await section.findByText(/the authorization URL is not an https address/),
    ).toBeInTheDocument();
  });

  it("disconnects a signed-in connector and says access stays at the provider", async () => {
    const section = await open(fixture.signIn.signedIn as ConnectorSignIn);
    expect(await section.findByText(/withdraw it at the provider/)).toBeInTheDocument();
    getMock.mockResolvedValue(connector({ state: "needs_sign_in", reason: "not_signed_in" }));
    fireEvent.click(section.getByRole("button", { name: "Disconnect" }));
    await waitFor(() => expect(disconnectMock).toHaveBeenCalledWith("c1"));
    expect(await section.findByRole("button", { name: "Sign in" })).toBeInTheDocument();
  });

  it("is labelled in the list", () => {
    expect(authTypeLabel(connector({ state: "signed_in" }))).toBe("OAuth sign-in");
  });
});

describe("completing a sign-in connector", () => {
  const open = () =>
    render(
      <MemoryRouter initialEntries={["/connectors/complete#token=t"]}>
        <ConnectorCompletionPage />
      </MemoryRouter>,
    );

  it("shows the three origins, the redirect address and the client ID last, and never says ready", async () => {
    lookupMock.mockResolvedValue(fixture.lookup);
    jest.mocked(completionService.completeConnector).mockResolvedValue();
    open();
    const input = await screen.findByLabelText("Client secret");
    const terms = [...document.querySelector("dl")!.querySelectorAll("dt")];
    expect(terms.map((t) => t.textContent)).toEqual([
      "You sign in at",
      "Client secret goes to",
      "Access token goes to",
      "Redirect address to register",
      "Client ID",
    ]);
    expect(input.getAttribute("aria-describedby")).toContain("authorization");
    expect(screen.getByRole("button", { name: "Copy the redirect address" })).toBeInTheDocument();
    fireEvent.change(input, { target: { value: "fake-secret" } });
    fireEvent.click(screen.getByRole("button", { name: "Submit client secret" }));
    const after = await screen.findByText(/To finish, the connector's owner signs in/);
    expect(after).toHaveTextContent("signs in on the Connectors page in Helio.");
    expect(screen.getByRole("link", { name: "Connectors page" })).toHaveAttribute(
      "href",
      "/connectors",
    );
    expect(screen.queryByText(/ready to use/)).not.toBeInTheDocument();
  });

  it.each(["authorizationDestination", "destination", "apiDestination", "redirectAddress"])(
    "offers no field when %s is missing",
    async (missing) => {
      lookupMock.mockResolvedValue({ ...fixture.lookup, [missing]: undefined });
      open();
      expect(
        await screen.findByText("This completion link cannot be used. Ask for a new one."),
      ).toBeInTheDocument();
      expect(screen.queryByLabelText("Client secret")).not.toBeInTheDocument();
    },
  );
});
