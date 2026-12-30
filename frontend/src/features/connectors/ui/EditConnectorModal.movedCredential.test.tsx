// A credential typed for a move stays asked for when the stored address becomes the typed one; a pending Connector has nothing to
// replace.

import { act, waitFor, within } from "@testing-library/react";

import * as connectorEntityService from "../services/connectorEntityService";
import { updateConnector } from "../state/connectorsSlice";
import type { Connector, ConnectorConfig } from "../types/connector";
import {
  AWAY,
  HOME,
  credentialField,
  dialog,
  httpError,
  newValueField,
  openReplace,
  renderModal,
  replaceButton,
  save,
  saveButton,
  stored,
  stubDialog,
  typeBaseUrl,
  typeCredential,
} from "./EditConnectorModal.testHarness";

jest.mock("../services/connectorEntityService", () => ({
  fetchConnectors: jest.fn(),
  createConnector: jest.fn(),
  updateConnector: jest.fn(),
  deleteConnector: jest.fn(),
  rotateConnectorCredential: jest.fn(),
}));

jest.mock("../services/connectorSignInService", () => ({
  getRedirectAddress: jest.fn(() => new Promise(() => undefined)),
}));

const updateMock = jest.mocked(connectorEntityService.updateConnector);
const rotateMock = jest.mocked(connectorEntityService.rotateConnectorCredential);
const fetchMock = jest.mocked(connectorEntityService.fetchConnectors);

const moved = { ...stored, baseUrl: AWAY };
const HINT = "Enter the credential again. It will be sent to https://other.example.invalid.";

async function storedBecomes(store: ReturnType<typeof renderModal>["store"], next: Connector) {
  await act(async () => {
    store.dispatch(updateConnector.fulfilled(next, "other", { id: "conn-1", request: {} }));
  });
}

beforeEach(() => {
  jest.clearAllMocks();
  fetchMock.mockResolvedValue([moved]);
  stubDialog();
});

describe("EditConnectorModal: the Connector was meanwhile moved to the typed address", () => {
  it("keeps the credential after a 409, and the second Save stores it", async () => {
    rotateMock.mockRejectedValueOnce(httpError(409, "This connector changed: reload"));
    rotateMock.mockResolvedValue(moved);
    const { onClose } = renderModal();
    typeBaseUrl(AWAY);
    typeCredential("made-up-value");
    save();
    await within(dialog()).findByText(/address changed to/);

    expect(credentialField()).toHaveValue("made-up-value");
    expect(within(dialog()).getByText(HINT)).toBeInTheDocument();
    save();
    await waitFor(() => expect(onClose).toHaveBeenCalled());
    expect(rotateMock).toHaveBeenCalledTimes(2);
    expect(rotateMock.mock.calls[1][1]).toEqual({
      credential: "made-up-value",
      baseUrl: AWAY,
      expectedBaseUrl: AWAY,
    });
    expect(updateMock).not.toHaveBeenCalled();
  });

  it("keeps the credential after the list is refreshed, and Save sends it", async () => {
    rotateMock.mockRejectedValueOnce(httpError(409, "This connector changed: reload"));
    rotateMock.mockResolvedValue(moved);
    const { store, onClose } = renderModal();
    typeBaseUrl(AWAY);
    typeCredential("made-up-value");
    await storedBecomes(store, moved);

    expect(credentialField()).toHaveValue("made-up-value");
    save();
    // The form last showed the old address, so the server refuses once.
    await within(dialog()).findByText(/address changed to/);
    expect(rotateMock.mock.calls[0][1]).toMatchObject({ expectedBaseUrl: HOME });
    save();
    await waitFor(() => expect(onClose).toHaveBeenCalled());
    expect(rotateMock.mock.calls[1][1]).toMatchObject({
      credential: "made-up-value",
      expectedBaseUrl: AWAY,
    });
  });

  it("still asks after a path edit, and after the host is retyped", async () => {
    const { store } = renderModal();
    typeBaseUrl(AWAY);
    typeCredential("made-up-value");
    await storedBecomes(store, moved);

    typeBaseUrl(`${AWAY}/more`);
    expect(credentialField()).toHaveValue("made-up-value");
    typeBaseUrl("https://other.example.invali");
    typeBaseUrl(AWAY);
    expect(credentialField()).toHaveValue("made-up-value");
    expect(saveButton()).toBeEnabled();
  });

  it("drops the credential with the field when the address opened with is typed back", async () => {
    const { store } = renderModal();
    typeBaseUrl(AWAY);
    typeCredential("made-up-value");
    await storedBecomes(store, moved);

    typeBaseUrl(HOME);
    expect(credentialField()).not.toBeInTheDocument();
    typeBaseUrl(AWAY);
    expect(credentialField()).toHaveValue("");
    expect(saveButton()).toBeDisabled();
  });

  it("drops the credential whenever the address stops naming one", () => {
    renderModal();
    typeBaseUrl(AWAY);
    typeCredential("made-up-value");
    typeBaseUrl("https:");
    expect(credentialField()).not.toBeInTheDocument();
    typeBaseUrl(AWAY);
    expect(credentialField()).toHaveValue("");
  });

  it("does not ask when the form was not touched", async () => {
    const { store } = renderModal();
    await storedBecomes(store, moved);
    expect(credentialField()).not.toBeInTheDocument();
    expect(replaceButton()).toBeInTheDocument();
  });
});

describe("EditConnectorModal: a pending Connector has nothing to replace", () => {
  const WAITING = "This connector is waiting for its credential.";
  const signInBlock = {
    authorizationUrl: "https://auth.example.invalid/a",
    tokenUrl: "https://token.example.invalid/t",
    clientId: "c",
    clientAuth: "basic",
  };
  const configs: [string, ConnectorConfig][] = [
    ["bearer", { authType: "bearer" }],
    ["client credentials", { authType: "oauth2_client_credentials" }],
    [
      "sign-in",
      { authType: "oauth2_authorization_code", authorizationCode: signInBlock } as ConnectorConfig,
    ],
  ];

  it.each(configs)("offers no button and shows no mask for %s", async (_label, config) => {
    const pending = { ...stored, pending: true, config };
    const { store } = renderModal(pending);
    expect(within(dialog()).getByText(WAITING)).toBeInTheDocument();
    expect(within(dialog()).queryByText("••••••••")).not.toBeInTheDocument();
    const replace = () =>
      within(dialog()).queryByRole("button", {
        name: /Replace credential|Change sign-in settings/,
      });
    expect(replace()).not.toBeInTheDocument();

    // Completed while the dialog is open.
    if (config.authType === "bearer") {
      await storedBecomes(store, { ...pending, pending: false });
      expect(replace()).toBeInTheDocument();
    }
  });

  it("keeps the hint of a Connector without a credential", () => {
    renderModal({ ...stored, pending: true, config: { authType: "none" } });
    expect(within(dialog()).queryByText(WAITING)).not.toBeInTheDocument();
    expect(within(dialog()).getByText(/no authentication configured/)).toBeInTheDocument();
  });
});

describe("Replace credential dialog", () => {
  it("names a numeric host as written", () => {
    renderModal({ ...stored, baseUrl: "https://010.0.0.1/v1" });
    openReplace();
    expect(
      within(dialog()).getByText("It will be sent to https://010.0.0.1.", { exact: false }),
    ).toBeInTheDocument();
  });

  it("spaces its fields and message as the other connector forms do", () => {
    renderModal();
    openReplace();
    expect(newValueField().closest("form")).toHaveClass("create-connector-form");
  });
});
