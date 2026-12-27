// HEL-595: what the sign-in dialog shows and sends after the server answers 409 because the connector changed elsewhere.

import { configureStore } from "@reduxjs/toolkit";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { AxiosError, type AxiosResponse } from "axios";
import { Provider } from "react-redux";

import { toastsReducer } from "../../toasts/state/toastsSlice";
import * as entityService from "../services/connectorEntityService";
import { connectorsReducer } from "../state/connectorsSlice";
import type { ClientCredentialsSettings, Connector } from "../types/connector";
import { ChangeSignInModal } from "./ChangeSignInModal";

jest.mock("../services/connectorEntityService", () => ({
  fetchConnectors: jest.fn(),
  rotateConnectorCredential: jest.fn(),
}));

const rotateMock = jest.mocked(entityService.rotateConnectorCredential);
const fetchMock = jest.mocked(entityService.fetchConnectors);

const BASE = "https://api.example.test/v1";
const TOKEN = "https://auth.example.test/token";
const settings: ClientCredentialsSettings = {
  tokenUrl: TOKEN,
  clientId: "billing-reader",
  scope: "invoices.read",
  clientAuth: "basic",
};

function connectorWith(baseUrl: string, block: ClientCredentialsSettings): Connector {
  return {
    id: "c1",
    ownerId: "u1",
    name: "Billing API",
    kind: "rest_api",
    baseUrl,
    config: { authType: "oauth2_client_credentials", clientCredentials: block },
    createdAt: "2026-01-01T00:00:00Z",
    updatedAt: "2026-01-01T00:00:00Z",
    dependentCount: 0,
    pending: false,
  };
}

const conflict = () =>
  new AxiosError("Request failed", "ERR_BAD_REQUEST", undefined, undefined, {
    status: 409,
    data: { message: "This connector changed while you were editing it: reload and try again" },
  } as unknown as AxiosResponse);

const field = (label: string | RegExp) => screen.getByLabelText(label);
const type = (label: string | RegExp, value: string) =>
  fireEvent.change(field(label), { target: { value } });
const save = () => fireEvent.click(screen.getByRole("button", { name: "Save sign-in settings" }));
const sent = (call: number) => rotateMock.mock.calls[call][1];

function open() {
  const store = configureStore({
    reducer: { connectors: connectorsReducer, toasts: toastsReducer },
  });
  render(
    <Provider store={store}>
      <ChangeSignInModal
        connector={connectorWith(BASE, settings)}
        initialBaseUrl={BASE}
        onSaved={jest.fn()}
        onClose={jest.fn()}
      />
    </Provider>,
  );
  type("Client secret", "typed-secret");
}

/** Saves against a connector that is now `stored`, and waits for the message. */
async function saveInto409(stored: Connector, message: string) {
  const calls = rotateMock.mock.calls.length;
  rotateMock.mockRejectedValueOnce(conflict());
  fetchMock.mockResolvedValueOnce([stored]);
  save();
  await waitFor(() => expect(rotateMock).toHaveBeenCalledTimes(calls + 1));
  const alert = await screen.findByText(message);
  await waitFor(() => expect(alert).toHaveFocus());
  expect(alert).toHaveAttribute("role", "alert");
}

beforeEach(() => {
  jest.clearAllMocks();
  rotateMock.mockResolvedValue(connectorWith(BASE, settings));
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.setAttribute("open", "");
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.removeAttribute("open");
  });
});

describe("the sign-in dialog after a 409", () => {
  const movedBase = "https://moved.example.test/v1";
  const movedToken = "https://elsewhere.example.test/token";
  const moved = connectorWith(movedBase, {
    ...settings,
    tokenUrl: movedToken,
    clientId: "elsewhere-client",
    scope: "invoices.write",
  });
  const movedTokenOrigin = "https://elsewhere.example.test";
  const movedBaseOrigin = "https://moved.example.test";
  const both = (token: string, base: string) =>
    `This connector's token URL changed to ${token} and its address changed to ${base}. Check them, then try again.`;

  it("names both changed addresses, keeps typed fields and refuses a further change again", async () => {
    open();
    type("Client ID", "typed-client");
    await saveInto409(moved, both(movedTokenOrigin, movedBaseOrigin));

    expect(field("Token URL")).toHaveValue(movedToken);
    expect(field("Base URL")).toHaveValue(movedBase);
    expect(field("Client ID")).toHaveValue("typed-client");
    expect(field(/^Scope/)).toHaveValue("invoices.write");
    expect(field("Client secret")).toHaveValue("typed-secret");

    const again = "https://again.example.test/token";
    await saveInto409(
      connectorWith(movedBase, { ...settings, tokenUrl: again, clientId: "third" }),
      "This connector's token URL changed to https://again.example.test. Check it, then try again.",
    );
    expect(sent(1)).toMatchObject({ expectedTokenUrl: movedToken, expectedBaseUrl: movedBase });
    expect(field("Client ID")).toHaveValue("typed-client");
    // Untouched since the dialog last filled it, so it follows the stored value again.
    expect(field(/^Scope/)).toHaveValue("invoices.read");

    save();
    await waitFor(() => expect(rotateMock).toHaveBeenCalledTimes(3));
    expect(sent(2)).toMatchObject({
      expectedTokenUrl: again,
      expectedBaseUrl: movedBase,
      baseUrl: movedBase,
    });
  });

  // A URL has no spaces, but its path can carry words; the sentence names origins only, and the field shows the whole URL.
  it("names a new path by its origin, never by its words", async () => {
    open();
    const worded = "https://auth.example.test/your-secret-stays-at-api.vendor.example";
    await saveInto409(
      connectorWith(BASE, { ...settings, tokenUrl: worded }),
      "This connector's token URL changed to another path on https://auth.example.test. Check it, then try again.",
    );
    expect(field("Token URL")).toHaveValue(worded);
  });

  it("keeps a typed address that also changed, and still names the stored one", async () => {
    open();
    type("Token URL", "https://mine.example.test/token");
    type("Base URL", "https://mine.example.test/v1");
    await saveInto409(moved, both(movedTokenOrigin, movedBaseOrigin));

    expect(field("Token URL")).toHaveValue("https://mine.example.test/token");
    expect(field("Base URL")).toHaveValue("https://mine.example.test/v1");
    // The untouched fields are replaced even though an address was edited.
    expect(field("Client ID")).toHaveValue("elsewhere-client");

    save();
    await waitFor(() => expect(rotateMock).toHaveBeenCalledTimes(2));
    expect(sent(1)).toMatchObject({
      baseUrl: "https://mine.example.test/v1",
      expectedBaseUrl: movedBase,
      expectedTokenUrl: movedToken,
    });
  });

  it("says the sign-in settings changed when no address did", async () => {
    open();
    type(/^Scope/, "typed.scope");
    await saveInto409(
      connectorWith(BASE, { ...settings, clientId: "elsewhere-client", clientAuth: "body" }),
      "This connector's sign-in settings changed. Check them, then try again.",
    );
    expect(field("Client ID")).toHaveValue("elsewhere-client");
    expect(field(/^Scope/)).toHaveValue("typed.scope");

    save();
    await waitFor(() => expect(rotateMock).toHaveBeenCalledTimes(2));
    expect(sent(1)).toMatchObject({
      expectedBaseUrl: BASE,
      expectedTokenUrl: TOKEN,
      clientCredentials: { clientId: "elsewhere-client", clientAuth: "body", scope: "typed.scope" },
    });
  });
});
