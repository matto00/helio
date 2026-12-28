// HEL-2271: the page of a signed source. A secret lives in the open section only: never in Redux, storage, the console
// or the URL, and a pasted one is cleared once saved.

import { fireEvent, screen, waitFor } from "@testing-library/react";

import {
  fetchWebhookTokenStatus,
  removeWebhookSigningSecret,
  setWebhookSigningSecret,
} from "../../services/dataSourceServiceWebhook";
import { renderAsWebhookUser } from "../../test/webhookFixtures";
import { WebhookDeliverySection } from "./WebhookDeliverySection";

jest.mock("../../services/dataSourceServiceWebhook", () => ({
  fetchWebhookTokenStatus: jest.fn(),
  setWebhookSigningSecret: jest.fn(),
  removeWebhookSigningSecret: jest.fn(),
}));

const statusMock = jest.mocked(fetchWebhookTokenStatus);
const setMock = jest.mocked(setWebhookSigningSecret);
const removeMock = jest.mocked(removeWebhookSigningSecret);

// Made up, and joined from parts so no scanner takes them for real secrets.
const GITHUB = ["helio", "whs", "FAKEfakeFAKEfake"].join("_");
const STRIPE = ["whsec", "FAKEfakeFAKEfake"].join("_");

const at = "2026-12-02T10:00:00Z";
const daysAgo = (days: number) => new Date(Date.now() - days * 86_400_000 - 60_000).toISOString();
const active = { active: true, createdAt: at };

beforeEach(() => {
  jest.clearAllMocks();
  Object.assign(navigator, { clipboard: { writeText: jest.fn().mockResolvedValue(undefined) } });
  setMock.mockResolvedValue({ createdAt: at });
  removeMock.mockResolvedValue(undefined);
});

const button = (name: string) => screen.getByRole("button", { name });
const findButton = (name: string) => screen.findByRole("button", { name });
const section = () => screen.getByRole("region", { name: "Incoming webhook" });
const field = () => screen.getByLabelText("Stripe signing secret");

const github = (flagOn = true) =>
  renderAsWebhookUser(<WebhookDeliverySection sourceId="wh-1" service="github" />, flagOn);
const stripe = (flagOn = true) =>
  renderAsWebhookUser(<WebhookDeliverySection sourceId="wh-1" service="stripe" />, flagOn);

describe("a signed webhook source's page", () => {
  it("shows the URL, GitHub's steps, the newest-event note and no token controls", async () => {
    statusMock.mockResolvedValue({ active: false });
    github();
    expect(screen.getByRole("button", { name: "Copy delivery URL" })).toBeInTheDocument();
    expect(await screen.findByRole("group", { name: "Set up in GitHub" })).toHaveTextContent(
      /Content type: application\/json/,
    );
    expect(section()).toHaveTextContent(/only the newest event is kept/);
    expect(section()).toHaveTextContent(/one event type/);
    expect(section()).toHaveTextContent(/401 in GitHub's Recent Deliveries/);
    expect(screen.queryByRole("group", { name: "Example request" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /token/i })).not.toBeInTheDocument();
  });

  it("shows a loading state, then an error with a retry", async () => {
    statusMock.mockRejectedValueOnce(new Error("boom")).mockResolvedValue(active);
    stripe();
    expect(
      screen.getByRole("status", { name: "Loading signing secret status" }),
    ).toBeInTheDocument();
    const retry = await findButton("Retry");
    // A signed source has no token, so the failure must not speak of one.
    expect(screen.getByRole("alert")).toHaveTextContent(
      "Failed to load the signing secret status.",
    );
    expect(section()).not.toHaveTextContent(/token status/);
    fireEvent.click(retry);
    expect(await findButton("Replace secret")).toBeInTheDocument();
  });

  it("creates GitHub's secret, shows it once and keeps it out of the store", async () => {
    statusMock.mockResolvedValue({ active: false });
    setMock.mockResolvedValue({ createdAt: at, secret: GITHUB });
    const stored = jest.spyOn(Storage.prototype, "setItem");
    const first = github();
    fireEvent.click(await findButton("Create secret"));
    const shown = await screen.findByRole("textbox", { name: "New signing secret" });
    expect(shown).toHaveValue(GITHUB);
    await waitFor(() => expect(shown).toHaveFocus());
    expect(setMock).toHaveBeenCalledWith("wh-1", undefined);
    expect(JSON.stringify(first.store.getState())).not.toContain(GITHUB);
    expect(JSON.stringify(stored.mock.calls)).not.toContain(GITHUB);
    fireEvent.click(button("Done"));
    expect(screen.queryByDisplayValue(GITHUB)).not.toBeInTheDocument();
    await waitFor(() => expect(button("Replace secret")).toHaveFocus());
    stored.mockRestore();
  });

  it("saves a pasted Stripe secret, trimmed, then holds it nowhere", async () => {
    statusMock.mockResolvedValue({ active: false });
    const first = stripe();
    fireEvent.change(await screen.findByLabelText("Stripe signing secret"), {
      target: { value: ` ${STRIPE} ` },
    });
    expect(field()).toHaveAttribute("type", "password");
    fireEvent.click(button("Save secret"));
    expect(await screen.findByText("Secret stored")).toBeInTheDocument();
    expect(setMock).toHaveBeenCalledWith("wh-1", STRIPE);
    expect(screen.queryByLabelText("Stripe signing secret")).not.toBeInTheDocument();
    expect(document.body.innerHTML).not.toContain(STRIPE);
    expect(JSON.stringify(first.store.getState())).not.toContain(STRIPE);
  });

  it("shows the server's fixed refusal of a secret and stores nothing", async () => {
    statusMock.mockResolvedValue({ active: false });
    setMock.mockRejectedValue({
      isAxiosError: true,
      response: { data: { error: "Send whsec_." } },
    });
    stripe();
    fireEvent.change(await screen.findByLabelText("Stripe signing secret"), {
      target: { value: "nope" },
    });
    fireEvent.click(button("Save secret"));
    expect(await screen.findByRole("alert")).toHaveTextContent("Send whsec_.");
    expect(screen.queryByText("Secret stored")).not.toBeInTheDocument();
  });

  it("replaces a secret only after a confirmation that says what stops working", async () => {
    statusMock.mockResolvedValue(active);
    stripe();
    fireEvent.click(await findButton("Replace secret"));
    expect(screen.getByText(/refused as soon as you save the new one/)).toBeInTheDocument();
    await waitFor(() => expect(button("Cancel replace secret")).toHaveFocus());
    expect(screen.queryByLabelText("Stripe signing secret")).not.toBeInTheDocument();
    fireEvent.click(button("Confirm replace secret"));
    await waitFor(() => expect(field()).toHaveFocus());
    expect(setMock).not.toHaveBeenCalled();
  });

  it("removes a secret only after a confirmation, then says deliveries are refused", async () => {
    statusMock.mockResolvedValue(active);
    github();
    fireEvent.click(await findButton("Remove secret"));
    expect(removeMock).not.toHaveBeenCalled();
    fireEvent.click(button("Confirm remove secret"));
    expect(await screen.findByText("No signing secret")).toBeInTheDocument();
    expect(removeMock).toHaveBeenCalledWith("wh-1");
    await waitFor(() => expect(button("Create secret")).toHaveFocus());
  });

  it.each([
    [{ result: "stored" as const, at }, /Stored, /],
    [{ result: "setup_check" as const, at }, /Setup check \(ping\) received/],
    [{ result: "refused" as const, at, reason: "No rows at the path." }, /No rows at the path\./],
  ])("shows the last result %p", async (lastResult, expected) => {
    // A stored result comes with the delivery it stored.
    statusMock.mockResolvedValue({
      ...active,
      lastResult,
      lastDelivery: { receivedAt: at, rowCount: 1 },
    });
    github();
    expect(await screen.findByText(expected)).toBeInTheDocument();
    expect(section()).not.toHaveTextContent(/Events were lost/);
  });

  it("says events were lost to the limit, and how to send them again", async () => {
    statusMock.mockResolvedValue({
      ...active,
      lastResult: { result: "stored", at },
      lastLimitedAt: daysAgo(6),
      lastDelivery: { receivedAt: at, rowCount: 1 },
    });
    github();
    expect(await screen.findByText("Events were lost.")).toBeInTheDocument();
    expect(section()).toHaveTextContent(/choose Redeliver/);
    expect(section()).toHaveTextContent(/Last stored delivery: 1 row, received/);
  });

  // Stripe retries a refused event, so nothing may say it is lost.
  it("tells a Stripe owner a delivery hit the limit and that Stripe sends it again", async () => {
    statusMock.mockResolvedValue({ ...active, lastLimitedAt: daysAgo(0) });
    stripe();
    expect(await screen.findByText("Delivery limit reached.")).toBeInTheDocument();
    expect(section()).toHaveTextContent(
      /A delivery was refused .+ because too many arrived in a minute\. Stripe sends it again by itself for up to 3 days\./,
    );
    expect(section()).not.toHaveTextContent(/lost/i);
  });

  // A warning from months ago would read as current.
  it.each([
    ["GitHub", github],
    ["Stripe", stripe],
  ])("says nothing of a %s limit refusal more than 7 days old", async (_service, render) => {
    statusMock.mockResolvedValue({ ...active, lastLimitedAt: daysAgo(8) });
    render();
    expect(await screen.findByText("Secret stored")).toBeInTheDocument();
    expect(section()).not.toHaveTextContent(/too many arrived/);
    expect(section()).not.toHaveTextContent(/Events were lost|Delivery limit reached/);
  });

  it("while the flag is off says so and offers only removal", async () => {
    statusMock.mockResolvedValue(active);
    stripe(false);
    expect(await screen.findByText("Secret not accepted")).toBeInTheDocument();
    expect(section()).toHaveTextContent(/turned off for this account/);
    expect(screen.queryByRole("button", { name: /replace|save|create/i })).not.toBeInTheDocument();
    fireEvent.click(button("Remove secret"));
    fireEvent.click(button("Confirm remove secret"));
    const state = await screen.findByText("No signing secret");
    await waitFor(() => expect(state.closest("p")).toHaveFocus());
    expect(screen.queryByLabelText("Stripe signing secret")).not.toBeInTheDocument();
  });
});
