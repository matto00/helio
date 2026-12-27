// HEL-2271 with HEL-606: a signed source's page in both sync modes. What a delivery does is worded by the mode, the stored rows show as
// for any webhook source, and each service says what a repeat of an event does.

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
  switchWebhookSyncMode: jest.fn(),
}));

const statusMock = jest.mocked(fetchWebhookTokenStatus);

const stored = {
  rowCount: 7,
  byteCount: 90,
  droppedRows: 3,
  lastDroppedAt: "2026-12-05T10:00:00Z",
};
const active = { active: true, createdAt: "2026-12-02T10:00:00Z", stored };

beforeEach(() => {
  jest.clearAllMocks();
  statusMock.mockResolvedValue(active);
  jest.mocked(setWebhookSigningSecret).mockResolvedValue({ createdAt: active.createdAt });
  jest.mocked(removeWebhookSigningSecret).mockResolvedValue(undefined);
});

const section = () => screen.getByRole("region", { name: "Incoming webhook" });
const storedRows = () => screen.findByRole("group", { name: "Stored rows" });

const cases = [
  ["github", "If you redeliver an event from GitHub that was already stored"],
  ["stripe", "If Stripe retries an event that was already stored"],
] as const;

describe.each(cases)("a %s source's page", (service, repeat) => {
  it("in replace mode says only the newest event is kept, and shows what is stored", async () => {
    renderAsWebhookUser(<WebhookDeliverySection sourceId="wh-1" service={service} />);
    expect(await storedRows()).toHaveTextContent("Replaces all rows · Rows stored: 7");
    expect(section()).toHaveTextContent("only the newest event is kept");
    expect(section()).not.toHaveTextContent(/added twice/);
  });

  it("in incremental mode says deliveries add rows, and that a repeated event adds twice", async () => {
    renderAsWebhookUser(
      <WebhookDeliverySection sourceId="wh-1" service={service} syncMode="incremental" />,
    );
    const rows = await storedRows();
    expect(rows).toHaveTextContent("Adds to the existing rows · Rows stored: 7");
    expect(rows).toHaveTextContent("3 older rows have been dropped");
    expect(rows).toHaveTextContent("Keeps the newest rows, up to 10,000");
    expect(rows).toHaveTextContent(repeat);
    expect(section()).toHaveTextContent("each delivery adds its rows to the stored ones");
    expect(section()).not.toHaveTextContent(/newest event|replaces all of them/);
    expect(section()).toHaveTextContent("one event type");
  });
});

it("keeps the stored rows on the page when the signing secret is removed", async () => {
  renderAsWebhookUser(<WebhookDeliverySection sourceId="wh-1" service="github" />);
  await storedRows();
  fireEvent.click(screen.getByRole("button", { name: "Remove secret" }));
  fireEvent.click(screen.getByRole("button", { name: "Confirm remove secret" }));
  await waitFor(() => expect(removeWebhookSigningSecret).toHaveBeenCalled());
  expect(await screen.findByRole("button", { name: "Create secret" })).toBeInTheDocument();
  expect(await storedRows()).toHaveTextContent("Rows stored: 7");
});

it("keeps the stored rows on the page when a secret is made", async () => {
  statusMock.mockResolvedValue({ active: false, stored });
  renderAsWebhookUser(<WebhookDeliverySection sourceId="wh-1" service="github" />);
  await storedRows();
  fireEvent.click(screen.getByRole("button", { name: "Create secret" }));
  expect(await screen.findByRole("button", { name: "Remove secret" })).toBeInTheDocument();
  expect(await storedRows()).toHaveTextContent("Rows stored: 7");
});
