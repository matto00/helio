// HEL-2274: the edit form asks for the credential again when a Connector moves to another address,
// and sends only what changed.

import { act, fireEvent, waitFor, within } from "@testing-library/react";

import * as connectorEntityService from "../services/connectorEntityService";
import { updateConnector } from "../state/connectorsSlice";
import type { ConnectorConfig } from "../types/connector";
import {
  AWAY,
  HOME,
  baseUrlField,
  credentialField,
  dialog,
  httpError,
  openReplace,
  renderModal,
  replaceButton,
  save,
  saveButton,
  stored,
  stubDialog,
  submitReplace,
  typeBaseUrl,
  typeCredential,
  typeName,
  typeNewValue,
} from "./EditConnectorModal.testHarness";

jest.mock("../services/connectorEntityService", () => ({
  fetchConnectors: jest.fn(),
  createConnector: jest.fn(),
  updateConnector: jest.fn(),
  deleteConnector: jest.fn(),
  rotateConnectorCredential: jest.fn(),
}));

const updateMock = jest.mocked(connectorEntityService.updateConnector);
const rotateMock = jest.mocked(connectorEntityService.rotateConnectorCredential);
const fetchMock = jest.mocked(connectorEntityService.fetchConnectors);

beforeEach(() => {
  jest.clearAllMocks();
  fetchMock.mockResolvedValue([stored]);
  stubDialog();
});

describe("EditConnectorModal: a base URL on another origin", () => {
  it("asks for the credential, names the origin and keeps Save disabled until it is entered", async () => {
    rotateMock.mockResolvedValue({ ...stored, baseUrl: AWAY });
    const { onClose } = renderModal();
    typeBaseUrl(AWAY);

    expect(credentialField()).toHaveAttribute("type", "password");
    expect(credentialField()).toHaveValue("");
    expect(replaceButton()).not.toBeInTheDocument();
    expect(
      within(dialog()).getByText(
        "This is another address, so enter the credential again. It will be sent to https://other.example.invalid.",
      ),
    ).toBeInTheDocument();
    expect(saveButton()).toBeDisabled();

    typeCredential("made-up-value");
    expect(saveButton()).toBeEnabled();
    save();

    await waitFor(() => expect(onClose).toHaveBeenCalled());
    expect(rotateMock.mock.calls).toEqual([
      ["conn-1", { credential: "made-up-value", baseUrl: AWAY, expectedBaseUrl: HOME }],
    ]);
    expect(updateMock).not.toHaveBeenCalled();
  });

  it("saves a changed name first, without the base URL", async () => {
    updateMock.mockResolvedValue({ ...stored, name: "Renamed" });
    rotateMock.mockResolvedValue({ ...stored, name: "Renamed", baseUrl: AWAY });
    const { onClose } = renderModal();
    typeName("Renamed");
    typeBaseUrl(AWAY);
    typeCredential("made-up-value");
    save();

    await waitFor(() => expect(onClose).toHaveBeenCalled());
    expect(updateMock.mock.calls).toEqual([["conn-1", { name: "Renamed" }]]);
    expect(rotateMock.mock.calls).toEqual([
      ["conn-1", { credential: "made-up-value", baseUrl: AWAY, expectedBaseUrl: HOME }],
    ]);
  });

  it.each([
    ["no authType", {}],
    ["an unknown authType", { authType: "Bearer" }],
  ])("asks in the same way for a Connector with %s", (_label, config) => {
    renderModal({ ...stored, config: config as unknown as ConnectorConfig });
    typeBaseUrl(AWAY);
    expect(credentialField()).toBeInTheDocument();
    expect(saveButton()).toBeDisabled();
  });

  it.each(["none", "oauth2"] as const)("does not ask for a %s Connector", (authType) => {
    renderModal({ ...stored, config: { authType } });
    typeBaseUrl(AWAY);
    expect(credentialField()).not.toBeInTheDocument();
    expect(saveButton()).toBeEnabled();
  });

  it("does not ask for a path change, and forgets what was typed when the address goes back", () => {
    renderModal();
    typeBaseUrl("https://API.example.invalid:443/v2");
    expect(credentialField()).not.toBeInTheDocument();
    expect(replaceButton()).toBeInTheDocument();

    typeBaseUrl(AWAY);
    typeCredential("made-up-value");
    typeBaseUrl(HOME);
    expect(credentialField()).not.toBeInTheDocument();
    expect(replaceButton()).toBeInTheDocument();

    typeBaseUrl(AWAY);
    expect(credentialField()).toHaveValue("");
  });

  it("ties the hint to the credential field", () => {
    renderModal();
    typeBaseUrl(AWAY);
    expect(credentialField()).toHaveAccessibleDescription(
      "This is another address, so enter the credential again. It will be sent to https://other.example.invalid.",
    );
  });

  it("ties the pending message to the base URL field and marks it invalid", () => {
    renderModal({ ...stored, pending: true });
    expect(baseUrlField()).not.toHaveAttribute("aria-invalid");
    typeBaseUrl(AWAY);
    expect(baseUrlField()).toHaveAttribute("aria-invalid", "true");
    expect(baseUrlField()).toHaveAccessibleDescription(/cannot move to another address/);
  });

  it("says a pending Connector cannot move, and disables Save", () => {
    renderModal({ ...stored, pending: true });
    typeBaseUrl(AWAY);
    expect(
      within(dialog()).getByText(
        "This connector is waiting for its credential, so it cannot move to another address. Delete it and create another.",
      ),
    ).toBeInTheDocument();
    expect(credentialField()).not.toBeInTheDocument();
    expect(saveButton()).toBeDisabled();
  });
});

describe("EditConnectorModal: what Save sends", () => {
  it("sends only the name for a rename", async () => {
    updateMock.mockResolvedValue({ ...stored, name: "Renamed" });
    const { onClose } = renderModal();
    typeName("Renamed");
    save();
    await waitFor(() => expect(onClose).toHaveBeenCalled());
    expect(updateMock.mock.calls).toEqual([["conn-1", { name: "Renamed" }]]);
  });

  it("sends only the name when the stored Connector moved after the form opened", async () => {
    updateMock.mockResolvedValue({ ...stored, name: "Renamed", baseUrl: AWAY });
    const { store, onClose } = renderModal();
    await act(async () => {
      store.dispatch(
        updateConnector.fulfilled({ ...stored, baseUrl: AWAY }, "other", {
          id: "conn-1",
          request: {},
        }),
      );
    });
    typeName("Renamed");
    expect(credentialField()).not.toBeInTheDocument();
    save();
    await waitFor(() => expect(onClose).toHaveBeenCalled());
    expect(updateMock.mock.calls).toEqual([["conn-1", { name: "Renamed" }]]);
    expect(rotateMock).not.toHaveBeenCalled();
  });

  it("sends nothing when nothing changed, and closes", async () => {
    const { onClose } = renderModal();
    save();
    await waitFor(() => expect(onClose).toHaveBeenCalled());
    expect(updateMock).not.toHaveBeenCalled();
    expect(rotateMock).not.toHaveBeenCalled();
  });

  it("keeps the form after a failed save, and a second Save sends only what is still different", async () => {
    updateMock.mockResolvedValue({ ...stored, name: "Renamed" });
    rotateMock.mockRejectedValueOnce(httpError(409, "This connector changed: reload"));
    rotateMock.mockResolvedValue({ ...stored, name: "Renamed", baseUrl: AWAY });
    const { onClose } = renderModal();
    typeName("Renamed");
    typeBaseUrl(AWAY);
    typeCredential("made-up-value");
    save();

    expect(await within(dialog()).findByText("This connector changed: reload")).toBeInTheDocument();
    expect(onClose).not.toHaveBeenCalled();
    expect(baseUrlField()).toHaveValue(AWAY);
    expect(credentialField()).toHaveValue("made-up-value");

    save();
    await waitFor(() => expect(onClose).toHaveBeenCalled());
    expect(updateMock).toHaveBeenCalledTimes(1);
    expect(rotateMock).toHaveBeenCalledTimes(2);
  });
});

describe("EditConnectorModal: a move only the server recognises", () => {
  it.each([400, 409])(
    "shows a %i and lets Replace credential send the typed base URL",
    async (status) => {
      // Same origin to the browser, so the form does not ask.
      const typed = "https://api.example.invalid/v2";
      updateMock.mockRejectedValue(httpError(status, "enter the credential again"));
      rotateMock.mockResolvedValue({ ...stored, baseUrl: typed });
      renderModal();
      typeBaseUrl(typed);
      save();
      expect(await within(dialog()).findByText("enter the credential again")).toBeInTheDocument();

      fireEvent.click(replaceButton() as HTMLElement);
      typeNewValue("made-up-value");
      submitReplace();

      await waitFor(() =>
        expect(rotateMock.mock.calls).toEqual([
          ["conn-1", { credential: "made-up-value", baseUrl: typed, expectedBaseUrl: HOME }],
        ]),
      );
    },
  );

  it("sends no new base URL when the server has refused nothing", async () => {
    rotateMock.mockResolvedValue(stored);
    renderModal();
    typeBaseUrl("https://api.example.invalid/v2");
    openReplace();
    typeNewValue("made-up-value");
    submitReplace();
    await waitFor(() =>
      expect(rotateMock.mock.calls).toEqual([
        ["conn-1", { credential: "made-up-value", expectedBaseUrl: HOME }],
      ]),
    );
  });
});
