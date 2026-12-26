// HEL-604: the delivery section of a webhook source. The token is shown once and lives in this component's state only: never in Redux,
// storage, the console or the URL, and it is gone when the section unmounts or the source changes.

import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";

import {
  createWebhookToken,
  fetchWebhookTokenStatus,
  revokeWebhookToken,
} from "../../services/dataSourceServiceWebhook";
import { FAKE_TOKEN, renderAsWebhookUser as renderWithStore } from "../../test/webhookFixtures";
import { WebhookDeliverySection } from "./WebhookDeliverySection";

jest.mock("../../services/dataSourceServiceWebhook", () => ({
  fetchWebhookTokenStatus: jest.fn(),
  createWebhookToken: jest.fn(),
  revokeWebhookToken: jest.fn(),
}));

const statusMock = jest.mocked(fetchWebhookTokenStatus);
const createMock = jest.mocked(createWebhookToken);
const revokeMock = jest.mocked(revokeWebhookToken);
const writeText = jest.fn();

const lastDelivery = { receivedAt: "2026-12-02T10:00:00Z", rowCount: 3 };
const active = { active: true, createdAt: "2026-12-01T00:00:00Z", lastDelivery };

beforeEach(() => {
  jest.clearAllMocks();
  writeText.mockResolvedValue(undefined);
  Object.assign(navigator, { clipboard: { writeText } });
  createMock.mockResolvedValue({ token: FAKE_TOKEN, createdAt: "2026-12-03T00:00:00Z" });
  revokeMock.mockResolvedValue(undefined);
});

const button = (name: string) => screen.getByRole("button", { name });
const findButton = (name: string) => screen.findByRole("button", { name });
const url = () => `${window.location.origin}/api/ingest/webhook/wh-1`;

async function createToken() {
  fireEvent.click(await findButton("Create token"));
  return await screen.findByRole("textbox", { name: "New ingest token" });
}

describe("WebhookDeliverySection", () => {
  it("shows the full delivery URL with a copy action that is announced", async () => {
    statusMock.mockResolvedValue({ active: false });
    renderWithStore(<WebhookDeliverySection sourceId="wh-1" />);
    expect(screen.getByText(url())).toBeInTheDocument();
    fireEvent.click(button("Copy delivery URL"));
    await waitFor(() => expect(writeText).toHaveBeenCalledWith(url()));
    expect(await screen.findByText("Delivery URL copied to clipboard.")).toHaveAttribute(
      "role",
      "status",
    );
  });

  it("says when a copy fails", async () => {
    statusMock.mockResolvedValue({ active: false });
    writeText.mockRejectedValue(new Error("denied"));
    renderWithStore(<WebhookDeliverySection sourceId="wh-1" />);
    fireEvent.click(button("Copy delivery URL"));
    expect(await screen.findByText(/Copy failed/)).toHaveAttribute("role", "status");
  });

  it("shows a loading state, then an error with a retry that reloads", async () => {
    statusMock.mockRejectedValueOnce(new Error("boom")).mockResolvedValue(active);
    renderWithStore(<WebhookDeliverySection sourceId="wh-1" />);
    expect(screen.getByRole("status", { name: "Loading token status" })).toBeInTheDocument();
    fireEvent.click(await findButton("Retry"));
    expect(await findButton("Replace token")).toBeInTheDocument();
    expect(statusMock).toHaveBeenCalledTimes(2);
  });

  it("with no active token says deliveries are refused and why that can happen, and keeps the last delivery", async () => {
    statusMock.mockResolvedValue({ active: false, lastDelivery });
    renderWithStore(<WebhookDeliverySection sourceId="wh-1" />);
    expect(await screen.findByText("No active token")).toBeInTheDocument();
    const section = screen.getByRole("region", { name: "Incoming webhook" });
    expect(section).toHaveTextContent(/deliveries are being refused/i);
    expect(section).toHaveTextContent(/password reset removes/i);
    expect(section).toHaveTextContent(/3 rows/);
    expect(button("Create token")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Revoke token" })).not.toBeInTheDocument();
  });

  it("says when nothing has been delivered yet", async () => {
    statusMock.mockResolvedValue({ active: false });
    renderWithStore(<WebhookDeliverySection sourceId="wh-1" />);
    expect(await screen.findByText("No deliveries yet.")).toBeInTheDocument();
  });

  it("shows a new token once, focused, with a copy action and a warning, until Done", async () => {
    statusMock.mockResolvedValue({ active: false });
    renderWithStore(<WebhookDeliverySection sourceId="wh-1" />);
    const field = await createToken();
    expect(field).toHaveValue(FAKE_TOKEN);
    await waitFor(() => expect(field).toHaveFocus());
    expect(screen.getByText(/won.t be shown again/i)).toBeInTheDocument();
    fireEvent.click(button("Copy token"));
    await waitFor(() => expect(writeText).toHaveBeenCalledWith(FAKE_TOKEN));
    expect(await screen.findByText("Token copied to clipboard.")).toBeInTheDocument();
    fireEvent.click(button("Done"));
    expect(screen.queryByDisplayValue(FAKE_TOKEN)).not.toBeInTheDocument();
    await waitFor(() => expect(button("Replace token")).toHaveFocus());
  });

  it("keeps the token out of the store, storage, the console and the address", async () => {
    statusMock.mockResolvedValue({ active: false });
    const logs = (["log", "info", "warn", "error", "debug"] as const).map((m) =>
      jest.spyOn(console, m),
    );
    const stored = jest.spyOn(Storage.prototype, "setItem");
    const { store } = renderWithStore(<WebhookDeliverySection sourceId="wh-1" />);
    await createToken();
    expect(JSON.stringify(store.getState())).not.toContain("helio_whk_");
    expect(JSON.stringify(stored.mock.calls)).not.toContain("helio_whk_");
    expect(JSON.stringify(logs.map((l) => l.mock.calls))).not.toContain("helio_whk_");
    expect(window.location.href).not.toContain("helio_whk_");
    logs.forEach((l) => l.mockRestore());
    stored.mockRestore();
  });

  it("does not show the token again after the section is left and reopened", async () => {
    statusMock.mockResolvedValueOnce({ active: false }).mockResolvedValue(active);
    const first = renderWithStore(<WebhookDeliverySection sourceId="wh-1" />);
    await createToken();
    first.unmount();
    renderWithStore(<WebhookDeliverySection sourceId="wh-1" />);
    expect(await findButton("Replace token")).toBeInTheDocument();
    expect(screen.queryByDisplayValue(FAKE_TOKEN)).not.toBeInTheDocument();
  });

  it("does not put a token that arrives after the section is left anywhere", async () => {
    statusMock.mockResolvedValue({ active: false });
    let resolve!: (v: { token: string; createdAt: string }) => void;
    createMock.mockReturnValue(new Promise((r) => (resolve = r)));
    const first = renderWithStore(<WebhookDeliverySection sourceId="wh-1" />);
    fireEvent.click(await findButton("Create token"));
    expect(button("Creating…")).toBeDisabled();
    first.unmount();
    await act(async () => resolve({ token: FAKE_TOKEN, createdAt: "2026-12-03T00:00:00Z" }));
    expect(JSON.stringify(first.store.getState())).not.toContain("helio_whk_");
    expect(document.body.innerHTML).not.toContain("helio_whk_");
  });

  it("replaces only after a confirm that says what stops working, and cancel returns focus", async () => {
    statusMock.mockResolvedValue(active);
    renderWithStore(<WebhookDeliverySection sourceId="wh-1" />);
    fireEvent.click(await findButton("Replace token"));
    expect(screen.getByText(/current token stops working at once/i)).toBeInTheDocument();
    await waitFor(() => expect(button("Cancel replace token")).toHaveFocus());
    fireEvent.click(button("Cancel replace token"));
    expect(createMock).not.toHaveBeenCalled();
    await waitFor(() => expect(button("Replace token")).toHaveFocus());
    fireEvent.click(button("Replace token"));
    fireEvent.click(button("Confirm replace token"));
    const field = await screen.findByRole("textbox", { name: "New ingest token" });
    await waitFor(() => expect(field).toHaveFocus());
    expect(createMock).toHaveBeenCalledWith("wh-1");
  });

  it("revokes only after a confirm, then says deliveries are refused and focuses Create", async () => {
    statusMock.mockResolvedValue(active);
    renderWithStore(<WebhookDeliverySection sourceId="wh-1" />);
    fireEvent.click(await findButton("Revoke token"));
    expect(screen.getByText(/refused until you create a new token/i)).toBeInTheDocument();
    expect(revokeMock).not.toHaveBeenCalled();
    fireEvent.click(button("Confirm revoke token"));
    expect(await screen.findByText("No active token")).toBeInTheDocument();
    expect(revokeMock).toHaveBeenCalledWith("wh-1");
    await waitFor(() => expect(button("Create token")).toHaveFocus());
    // The last delivery outlives the token.
    expect(screen.getByRole("region", { name: "Incoming webhook" })).toHaveTextContent(/3 rows/);
  });

  it("removes a shown token when it is revoked", async () => {
    statusMock.mockResolvedValue({ active: false });
    renderWithStore(<WebhookDeliverySection sourceId="wh-1" />);
    await createToken();
    fireEvent.click(button("Revoke token"));
    fireEvent.click(button("Confirm revoke token"));
    await screen.findByText("No active token");
    expect(screen.queryByDisplayValue(FAKE_TOKEN)).not.toBeInTheDocument();
  });

  it("shows the server's refusal of a create and keeps the state", async () => {
    statusMock.mockResolvedValue({ active: false });
    createMock.mockRejectedValue({
      isAxiosError: true,
      response: { data: { error: "Not available on your account." } },
    });
    renderWithStore(<WebhookDeliverySection sourceId="wh-1" />);
    fireEvent.click(await findButton("Create token"));
    expect(await screen.findByRole("alert")).toHaveTextContent("Not available on your account.");
    expect(button("Create token")).toBeEnabled();
  });

  it("gives an example request with a placeholder that leaves nothing around a pasted token", async () => {
    statusMock.mockResolvedValue({ active: false });
    renderWithStore(<WebhookDeliverySection sourceId="wh-1" rootSelector="data.items" />);
    const example = screen.getByRole("group", { name: "Example request" });
    await createToken();
    expect(example).toHaveTextContent('-H "Authorization: Bearer YOUR_TOKEN"');
    expect(example).toHaveTextContent('{"data":{"items":[');
    expect(example).toHaveTextContent(url());
    expect(example.textContent).not.toMatch(/[<>]/);
    expect(example.textContent).not.toContain("helio_whk_");
    expect(within(example).queryByRole("textbox")).not.toBeInTheDocument();
  });

  it("keeps the source apart from the pipeline run hook and names the header requirement", async () => {
    statusMock.mockResolvedValue({ active: false });
    renderWithStore(<WebhookDeliverySection sourceId="wh-1" />);
    const section = screen.getByRole("region", { name: "Incoming webhook" });
    expect(section).toHaveTextContent(/not the pipeline run hook/i);
    expect(section).toHaveTextContent(/Authorization header/);
    expect(section).toHaveTextContent(/HMAC.*not supported/i);
  });
});

describe("WebhookDeliverySection while webhookSource is off for the owner", () => {
  it("says deliveries are turned off and rows are kept, offers no token creation, and still revokes", async () => {
    statusMock.mockResolvedValue(active);
    renderWithStore(<WebhookDeliverySection sourceId="wh-1" />, false);
    const section = screen.getByRole("region", { name: "Incoming webhook" });
    expect(section).toHaveTextContent(/deliveries are turned off for this account/i);
    expect(section).toHaveTextContent(/stored rows are kept/i);
    expect(await screen.findByText("Token not accepted")).toBeInTheDocument();
    expect(screen.queryByText("Active token")).not.toBeInTheDocument();
    expect(
      screen.queryByRole("button", { name: /(create|replace) token/i }),
    ).not.toBeInTheDocument();
    fireEvent.click(button("Revoke token"));
    expect(screen.queryByText(/until you create a new token/i)).not.toBeInTheDocument();
    fireEvent.click(button("Confirm revoke token"));
    const state = await screen.findByText("No token");
    await waitFor(() => expect(state.closest("p")).toHaveFocus());
    expect(screen.queryByRole("button", { name: /token/i })).not.toBeInTheDocument();
    expect(section).not.toHaveTextContent(/create a token and give it/i);
  });

  it("with no token offers none", async () => {
    statusMock.mockResolvedValue({ active: false, lastDelivery });
    renderWithStore(<WebhookDeliverySection sourceId="wh-1" />, false);
    expect(await screen.findByText("No token")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /token/i })).not.toBeInTheDocument();
    expect(screen.getByRole("region", { name: "Incoming webhook" })).toHaveTextContent(/3 rows/);
  });
});
