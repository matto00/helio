// HEL-2275: the Connectors page itself with sign-in connectors: the text on the way back from a provider, the list chip, and the step from
// creating one to its sign-in.

import { configureStore } from "@reduxjs/toolkit";
import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { Provider } from "react-redux";
import { MemoryRouter } from "react-router-dom";

import fixture from "../../../../../shared-test-fixtures/connectors/authorization-code.json";
import { useAppSelector } from "../../../hooks/reduxHooks";
import { authReducer } from "../../auth/state/authSlice";
import { resourceFoldersReducer } from "../../folders/state/resourceFoldersSlice";
import { toastsReducer } from "../../toasts/state/toastsSlice";
import { SIGN_IN_TEXT } from "../hooks/useSignInReturn";
import * as entityService from "../services/connectorEntityService";
import * as signInService from "../services/connectorSignInService";
import { connectorsReducer } from "../state/connectorsSlice";
import type { Connector, ConnectorConfig, ConnectorSignIn } from "../types/connector";
import { ConnectorsPage } from "./ConnectorsPage";
import { signedInAuth } from "./signedInAuth.testSupport";

jest.mock("../../folders/services/resourceFolderService", () =>
  require("../../../app/test/AppMockFactories").resourceFolderServiceMock(),
);
jest.mock("../services/connectorEntityService", () => ({
  fetchConnectors: jest.fn(),
  createConnector: jest.fn(),
  updateConnector: jest.fn(),
  deleteConnector: jest.fn(),
  rotateConnectorCredential: jest.fn(),
}));
jest.mock("../services/connectorSignInService", () => ({
  getRedirectAddress: jest.fn(),
  getConnector: jest.fn(),
  startSignIn: jest.fn(),
  disconnectSignIn: jest.fn(),
  redirectToProvider: jest.fn(),
}));

const fetchMock = jest.mocked(entityService.fetchConnectors);
const createMock = jest.mocked(entityService.createConnector);
const request = fixture.createRequest;
const block = request.config.authorizationCode;

const connector = (id: string, name: string, signIn: ConnectorSignIn): Connector => ({
  id,
  ownerId: "u1",
  name,
  kind: "rest_api",
  baseUrl: request.baseUrl,
  config: request.config as ConnectorConfig,
  createdAt: "2026-01-01T00:00:00Z",
  updatedAt: "2026-01-01T00:00:00Z",
  dependentCount: 0,
  pending: false,
  signIn,
});

function Toasts() {
  const toasts = useAppSelector((state) => state.toasts.items);
  return (
    <>
      {toasts.map((toast) => (
        <p key={toast.id}>{toast.message}</p>
      ))}
    </>
  );
}

function open(items: Connector[], path = "/connectors") {
  fetchMock.mockResolvedValue(items);
  const store = configureStore({
    reducer: {
      auth: authReducer,
      connectors: connectorsReducer,
      toasts: toastsReducer,
      resourceFolders: resourceFoldersReducer,
    },
    preloadedState: { auth: signedInAuth() },
  });
  return render(
    <Provider store={store}>
      <MemoryRouter initialEntries={[path]}>
        <ConnectorsPage />
        <Toasts />
      </MemoryRouter>
    </Provider>,
  );
}

beforeEach(() => {
  jest.clearAllMocks();
  jest
    .mocked(signInService.getRedirectAddress)
    .mockResolvedValue(fixture.redirectAddress.redirectAddress);
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.setAttribute("open", "");
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.removeAttribute("open");
    this.dispatchEvent(new Event("close"));
  });
});

describe("the Connectors page and sign-in connectors", () => {
  it("says how the sign-in went when the provider sends the browser back", async () => {
    open([], "/connectors?signIn=signed_in");
    expect(await screen.findByText(SIGN_IN_TEXT.signed_in.message)).toBeInTheDocument();
  });

  it("marks the connector that needs a sign-in, and no other", async () => {
    open([
      connector("c1", "Waiting account", fixture.signIn.needsSignIn as ConnectorSignIn),
      connector("c2", "Ready account", fixture.signIn.signedIn as ConnectorSignIn),
    ]);
    const waiting = (await screen.findByText("Waiting account")).closest("tr")!;
    const ready = screen.getByText("Ready account").closest("tr")!;
    expect(within(waiting).getByText("Sign in needed")).toBeInTheDocument();
    expect(within(ready).queryByText("Sign in needed")).not.toBeInTheDocument();
  });

  it("opens a new sign-in connector's edit dialog, on its sign-in section", async () => {
    const created = connector("c9", request.name, fixture.signIn.needsSignIn as ConnectorSignIn);
    createMock.mockResolvedValue(created);
    jest.mocked(signInService.getConnector).mockResolvedValue(created);
    open([connector("c2", "Ready account", fixture.signIn.signedIn as ConnectorSignIn)]);

    fireEvent.click(await screen.findByRole("button", { name: "Add connector" }));
    const form = within(await screen.findByRole("dialog", { name: "Add connector" }));
    const type = (label: string | RegExp, value: string) =>
      fireEvent.change(form.getByLabelText(label), { target: { value } });
    type("Name", request.name);
    type("Base URL", request.baseUrl);
    fireEvent.click(form.getByRole("combobox", { name: "Authentication type" }));
    fireEvent.click(screen.getByRole("option", { name: "OAuth 2.0 sign-in" }));
    await form.findByRole("textbox", { name: "Redirect address" });
    type("Authorization URL", block.authorizationUrl);
    type("Token URL", block.tokenUrl);
    type("Client ID", block.clientId);
    type("Client secret", request.credential);
    fireEvent.click(form.getByRole("button", { name: "Create connector" }));

    const edit = await screen.findByRole("dialog", { name: `Edit ${request.name}` });
    expect(within(edit).getByRole("group", { name: "Sign-in" })).toBeInTheDocument();
    expect(await within(edit).findByRole("button", { name: "Sign in" })).toBeInTheDocument();
    expect(screen.queryByText(/Sign in on the Connectors page/)).not.toBeInTheDocument();
    await waitFor(() => expect(createMock).toHaveBeenCalledTimes(1));
  });
});
