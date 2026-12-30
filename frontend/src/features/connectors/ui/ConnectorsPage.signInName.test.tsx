// A name typed but not saved survives a sign-in started from the edit form: written when the browser leaves, read when it comes back.

import { configureStore } from "@reduxjs/toolkit";
import { act, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { StrictMode } from "react";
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
const updateMock = jest.mocked(entityService.updateConnector);
const startMock = jest.mocked(signInService.startSignIn);
const redirectMock = jest.mocked(signInService.redirectToProvider);

const account: Connector = {
  id: "c1",
  ownerId: "u1",
  name: "Vendor",
  kind: "rest_api",
  baseUrl: fixture.createRequest.baseUrl,
  config: fixture.createRequest.config as ConnectorConfig,
  createdAt: "2026-01-01T00:00:00Z",
  updatedAt: "2026-01-01T00:00:00Z",
  dependentCount: 0,
  pending: false,
  signIn: fixture.signIn.needsSignIn as ConnectorSignIn,
};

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

function open(path = "/connectors", userId = "u1", items: Connector[] = [account]) {
  fetchMock.mockResolvedValue(items);
  const store = configureStore({
    reducer: {
      auth: authReducer,
      connectors: connectorsReducer,
      toasts: toastsReducer,
      resourceFolders: resourceFoldersReducer,
    },
    preloadedState: { auth: signedInAuth(userId) },
  });
  return render(
    <StrictMode>
      <Provider store={store}>
        <MemoryRouter initialEntries={[path]}>
          <ConnectorsPage />
          <Toasts />
        </MemoryRouter>
      </Provider>
    </StrictMode>,
  );
}

const editDialog = () => screen.findByRole("dialog", { name: "Edit Vendor" });
const nameField = (dialog: HTMLElement) => within(dialog).getByLabelText("Name");
const rename = (dialog: HTMLElement, value: string) =>
  fireEvent.change(nameField(dialog), { target: { value } });

async function openEdit() {
  fireEvent.click(await screen.findByRole("button", { name: "Vendor actions" }));
  fireEvent.click(screen.getByRole("menuitem", { name: "Edit" }));
  return editDialog();
}

async function signInFrom(dialog: HTMLElement) {
  const calls = redirectMock.mock.calls.length;
  fireEvent.click(await within(dialog).findByRole("button", { name: "Sign in" }));
  await waitFor(() => expect(redirectMock.mock.calls.length).toBe(calls + 1));
}

/** Leaves from the edit form with `name` typed, then lands as the provider sends the browser back. */
async function roundTrip(name: string | null) {
  const before = open();
  const dialog = await openEdit();
  if (name !== null) rename(dialog, name);
  await signInFrom(dialog);
  before.unmount();
}

async function landing(status = "signed_in", userId = "u1", items?: Connector[]) {
  open(`/connectors?signIn=${status}`, userId, items);
  await screen.findByRole("button", { name: "Vendor actions" }).catch(() => undefined);
  await screen.findByText(SIGN_IN_TEXT[status].message);
}

const noDialog = () => expect(screen.queryByRole("dialog")).not.toBeInTheDocument();

beforeEach(() => {
  jest.clearAllMocks();
  window.sessionStorage.clear();
  startMock.mockResolvedValue(fixture.start.authorizationUrl);
  redirectMock.mockReturnValue(true);
  jest.mocked(signInService.getConnector).mockResolvedValue(account);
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

afterEach(() => jest.restoreAllMocks());

describe("Sign in with an unsaved name", () => {
  it.each(["signed_in", "access_denied"])(
    "reopens the edit form with the name, still unsaved, after %s",
    async (status) => {
      await roundTrip("  Vendor billing ");
      await landing(status);
      const dialog = await editDialog();
      expect(nameField(dialog)).toHaveValue("Vendor billing");
      expect(updateMock).not.toHaveBeenCalled();

      updateMock.mockResolvedValue({ ...account, name: "Vendor billing" });
      fireEvent.click(within(dialog).getByRole("button", { name: "Save changes" }));
      await waitFor(() => expect(updateMock).toHaveBeenCalled());
      expect(updateMock.mock.calls).toEqual([["c1", { name: "Vendor billing" }]]);
    },
  );

  it("reopens once only", async () => {
    await roundTrip("Vendor billing");
    await landing();
    const dialog = await editDialog();
    fireEvent.click(within(dialog).getByRole("button", { name: "Cancel" }));
    await waitFor(noDialog);
  });

  it("keeps the name as it is when the browser leaves, also one typed while the sign-in starts", async () => {
    let started: (url: string) => void = () => undefined;
    startMock.mockReturnValue(new Promise((resolve) => (started = resolve)));
    const before = open();
    const dialog = await openEdit();
    rename(dialog, "First");
    fireEvent.click(await within(dialog).findByRole("button", { name: "Sign in" }));
    rename(dialog, "Second");
    await act(async () => started(fixture.start.authorizationUrl));
    before.unmount();
    await landing();
    expect(nameField(await editDialog())).toHaveValue("Second");
  });

  it.each([
    ["unchanged", null],
    ["blank", "   "],
  ])("opens nothing when the name is %s, and drops an older one", async (_label, name) => {
    await roundTrip("Older");
    await roundTrip(name);
    await landing();
    noDialog();
  });

  it("is not read on a visit that is no landing", async () => {
    await roundTrip("Vendor billing");
    const visit = open();
    await screen.findByRole("button", { name: "Vendor actions" });
    noDialog();
    visit.unmount();
    await landing();
    expect(await editDialog()).toBeInTheDocument();
  });

  it("opens nothing for another user", async () => {
    await roundTrip("Vendor billing");
    await landing("signed_in", "u2");
    noDialog();
  });

  it("opens nothing after 15 minutes", async () => {
    await roundTrip("Vendor billing");
    jest.spyOn(Date, "now").mockReturnValue(new Date().getTime() + 15 * 60 * 1000 + 1);
    await landing();
    noDialog();
  });

  it("opens nothing for a Connector that no longer exists", async () => {
    await roundTrip("Vendor billing");
    await landing("signed_in", "u1", [{ ...account, id: "c2" }]);
    await screen.findByRole("button", { name: "Vendor actions" });
    noDialog();
  });
});
