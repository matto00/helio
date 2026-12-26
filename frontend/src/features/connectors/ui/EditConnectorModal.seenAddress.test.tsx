// HEL-2274: a credential is sent with the address the person saw; after a conflict the form reads
// the address again, says that it changed and names the new one.

import { act, waitFor, within } from "@testing-library/react";

import * as connectorEntityService from "../services/connectorEntityService";
import { updateConnector } from "../state/connectorsSlice";
import {
  AWAY,
  HOME,
  baseUrlField,
  credentialField,
  dialog,
  httpError,
  newValueField,
  openReplace,
  renderModal,
  save,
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

const rotateMock = jest.mocked(connectorEntityService.rotateConnectorCredential);
const fetchMock = jest.mocked(connectorEntityService.fetchConnectors);

const MOVED = "https://moved.example.invalid/v1";
const SERVER_TEXT = "This connector changed: reload";
const CHANGED = `This connector's address changed to ${MOVED}. Check it, then try again.`;
const changed = () => httpError(409, SERVER_TEXT);

const sentTo = (origin: string) =>
  within(dialog()).getByText(`It will be sent to ${origin}.`, { exact: false });

async function moveElsewhere(store: ReturnType<typeof renderModal>["store"]) {
  await act(async () => {
    store.dispatch(
      updateConnector.fulfilled({ ...stored, baseUrl: MOVED }, "other", {
        id: "conn-1",
        request: {},
      }),
    );
  });
}

beforeEach(() => {
  jest.clearAllMocks();
  fetchMock.mockResolvedValue([stored]);
  stubDialog();
});

describe("EditConnectorModal: the address the person saw", () => {
  it("is named by Replace credential and sent with it, whatever the list says by then", async () => {
    rotateMock.mockResolvedValue(stored);
    const { store } = renderModal();
    openReplace();
    expect(sentTo("https://api.example.invalid")).toBeInTheDocument();
    typeNewValue("made-up-value");
    await moveElsewhere(store);
    expect(sentTo("https://api.example.invalid")).toBeInTheDocument();
    submitReplace();
    await waitFor(() =>
      expect(rotateMock.mock.calls).toEqual([
        ["conn-1", { credential: "made-up-value", expectedBaseUrl: HOME }],
      ]),
    );
  });

  it("is the one the form shows when the list changed before Replace credential was opened", async () => {
    rotateMock.mockResolvedValue(stored);
    const { store } = renderModal();
    await moveElsewhere(store);
    expect(baseUrlField()).toHaveValue(HOME);
    openReplace();
    expect(sentTo("https://api.example.invalid")).toBeInTheDocument();
    typeNewValue("made-up-value");
    submitReplace();
    await waitFor(() =>
      expect(rotateMock.mock.calls[0]?.[1]).toMatchObject({ expectedBaseUrl: HOME }),
    );
  });

  it("is read again after a conflict, which names it, keeping what was typed", async () => {
    rotateMock.mockRejectedValueOnce(changed());
    rotateMock.mockResolvedValue({ ...stored, baseUrl: MOVED });
    fetchMock.mockResolvedValue([{ ...stored, baseUrl: MOVED }]);
    renderModal();
    typeName("Renamed");
    openReplace();
    typeNewValue("made-up-value");
    submitReplace();

    expect(await within(dialog()).findByText(CHANGED)).toBeInTheDocument();
    expect(within(dialog()).queryByText(SERVER_TEXT)).not.toBeInTheDocument();
    expect(sentTo("https://moved.example.invalid")).toBeInTheDocument();
    expect(newValueField()).toHaveValue("made-up-value");
    submitReplace();
    await waitFor(() => expect(rotateMock).toHaveBeenCalledTimes(2));
    expect(rotateMock.mock.calls[1][1]).toMatchObject({ expectedBaseUrl: MOVED });

    await waitFor(() => expect(baseUrlField()).toHaveValue(MOVED));
    expect(within(dialog()).getByLabelText("Name")).toHaveValue("Renamed");
  });

  it("is read again after a conflict in a move, keeping the typed address and credential", async () => {
    rotateMock.mockRejectedValueOnce(changed());
    rotateMock.mockResolvedValue({ ...stored, baseUrl: AWAY });
    fetchMock.mockResolvedValue([{ ...stored, baseUrl: MOVED }]);
    const { onClose } = renderModal();
    typeBaseUrl(AWAY);
    typeCredential("made-up-value");
    save();
    expect(await within(dialog()).findByText(CHANGED)).toBeInTheDocument();
    expect(baseUrlField()).toHaveValue(AWAY);
    expect(credentialField()).toHaveValue("made-up-value");
    save();
    await waitFor(() => expect(onClose).toHaveBeenCalled());
    expect(rotateMock.mock.calls[1][1]).toEqual({
      credential: "made-up-value",
      baseUrl: AWAY,
      expectedBaseUrl: MOVED,
    });
  });

  it("keeps the server's text when the address read again is the one shown", async () => {
    rotateMock.mockRejectedValue(changed());
    renderModal();
    openReplace();
    typeNewValue("made-up-value");
    submitReplace();
    expect(await within(dialog()).findByText(SERVER_TEXT)).toBeInTheDocument();
  });
});
