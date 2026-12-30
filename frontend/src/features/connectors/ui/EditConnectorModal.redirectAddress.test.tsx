// The edit form of an OAuth 2.0 sign-in connector shows the address to register with the provider, also while it is pending.

import { configureStore } from "@reduxjs/toolkit";
import { act, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { AxiosError, type AxiosResponse } from "axios";
import { Provider } from "react-redux";

import fixture from "../../../../../shared-test-fixtures/connectors/authorization-code.json";
import { authReducer } from "../../auth/state/authSlice";
import { toastsReducer } from "../../toasts/state/toastsSlice";
import * as signInService from "../services/connectorSignInService";
import { connectorsReducer } from "../state/connectorsSlice";
import type { Connector, ConnectorConfig, ConnectorSignIn } from "../types/connector";
import { EditConnectorModal } from "./EditConnectorModal";
import { dialog, stored, stubDialog } from "./EditConnectorModal.testHarness";

jest.mock("../services/connectorSignInService", () => ({
  getRedirectAddress: jest.fn(),
  getConnector: jest.fn(),
  startSignIn: jest.fn(),
  disconnectSignIn: jest.fn(),
  redirectToProvider: jest.fn(),
}));

const addressMock = jest.mocked(signInService.getRedirectAddress);
const ADDRESS = fixture.redirectAddress.redirectAddress;
const signsIn: Connector = {
  ...stored,
  config: fixture.createRequest.config as ConnectorConfig,
};

function open(connector: Connector) {
  const store = configureStore({
    reducer: { auth: authReducer, connectors: connectorsReducer, toasts: toastsReducer },
  });
  render(
    <Provider store={store}>
      <EditConnectorModal connector={connector} onClose={jest.fn()} />
    </Provider>,
  );
}

const addressField = () => within(dialog()).findByRole("textbox", { name: "Redirect address" });

beforeEach(() => {
  jest.clearAllMocks();
  stubDialog();
  addressMock.mockResolvedValue(ADDRESS);
  jest.mocked(signInService.getConnector).mockResolvedValue(signsIn);
});

describe("EditConnectorModal: the redirect address", () => {
  it.each([false, true])("is shown with a way to copy it (pending: %s)", async (pending) => {
    const writeText = jest.fn().mockResolvedValue(undefined);
    Object.assign(navigator, { clipboard: { writeText } });
    open({ ...signsIn, pending });
    expect(await addressField()).toHaveValue(ADDRESS);
    fireEvent.click(within(dialog()).getByRole("button", { name: "Copy the redirect address" }));
    expect(await screen.findByText("Redirect address copied to clipboard.")).toBeInTheDocument();
    expect(writeText).toHaveBeenCalledWith(ADDRESS);
  });

  it("is replaced by the reason on a server that is not set up", async () => {
    addressMock.mockResolvedValue(null);
    open({ ...signsIn, pending: true });
    expect(await within(dialog()).findByText(/not set up on this server/)).toBeInTheDocument();
    expect(within(dialog()).queryByRole("textbox", { name: "Redirect address" })).toBeNull();
  });

  const sentences = () => within(dialog()).queryAllByText(/not set up on this server/);
  const signInButton = () => within(dialog()).queryByRole("button", { name: /Sign in/ });
  const answers = (state: "signedIn" | "needsSignIn") =>
    jest
      .mocked(signInService.getConnector)
      .mockResolvedValue({ ...signsIn, signIn: fixture.signIn[state] as ConnectorSignIn });

  it.each([
    ["needsSignIn", false],
    ["signedIn", true],
  ] as const)(
    "says so once on a server that is not set up, offering no sign-in (%s)",
    async (state, disconnects) => {
      addressMock.mockResolvedValue(null);
      answers(state);
      open(signsIn);
      await waitFor(() => expect(sentences()).not.toHaveLength(0));
      await waitFor(() =>
        expect(within(dialog()).queryByRole("button", { name: "Disconnect" }) !== null).toBe(
          disconnects,
        ),
      );
      expect(sentences()).toHaveLength(1);
      expect(signInButton()).not.toBeInTheDocument();
    },
  );

  it("says so once when the sign-in was asked for before the address answered", async () => {
    let answer: (address: string | null) => void = () => undefined;
    addressMock.mockReturnValue(new Promise((resolve) => (answer = resolve)));
    answers("needsSignIn");
    jest.mocked(signInService.startSignIn).mockRejectedValue(
      new AxiosError("Request failed", "ERR_BAD_RESPONSE", undefined, undefined, {
        status: 503,
        data: { code: "SIGN_IN_UNAVAILABLE" },
      } as unknown as AxiosResponse),
    );
    open(signsIn);
    fireEvent.click(await within(dialog()).findByRole("button", { name: "Sign in" }));
    await waitFor(() => expect(sentences()).toHaveLength(1));
    await act(async () => answer(null));
    expect(sentences()).toHaveLength(1);
  });

  it("can be asked for again after a failed read", async () => {
    addressMock.mockRejectedValueOnce(new Error("down"));
    open({ ...signsIn, pending: true });
    await within(dialog()).findByText("Could not read the redirect address.");
    fireEvent.click(within(dialog()).getByRole("button", { name: "Retry" }));
    expect(await addressField()).toHaveValue(ADDRESS);
  });

  it.each(["bearer", "oauth2_client_credentials"] as const)(
    "is not asked for by a %s connector",
    async (authType) => {
      open({ ...stored, config: { authType } });
      await waitFor(() => expect(dialog()).toBeInTheDocument());
      expect(addressMock).not.toHaveBeenCalled();
    },
  );
});
