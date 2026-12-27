// HEL-606: the sync mode on a webhook source's page: what is stored and dropped, and the switch with its confirmation in both directions.

import { fireEvent, screen, waitFor } from "@testing-library/react";

import { fetchSources } from "../../services/dataSourceService";
import {
  fetchWebhookTokenStatus,
  switchWebhookSyncMode,
} from "../../services/dataSourceServiceWebhook";
import { renderAsWebhookUser } from "../../test/webhookFixtures";
import { WebhookDeliverySection } from "./WebhookDeliverySection";

jest.mock("../../services/dataSourceServiceWebhook", () => ({
  fetchWebhookTokenStatus: jest.fn(),
  createWebhookToken: jest.fn(),
  revokeWebhookToken: jest.fn(),
  switchWebhookSyncMode: jest.fn(),
}));
jest.mock("../../services/dataSourceService", () => ({ fetchSources: jest.fn() }));

const statusMock = jest.mocked(fetchWebhookTokenStatus);
const switchMock = jest.mocked(switchWebhookSyncMode);

const stored = (over: Partial<{ rowCount: number; droppedRows: number }> = {}) => ({
  active: false,
  stored: {
    rowCount: 1200,
    byteCount: 9000,
    droppedRows: 0,
    ...over,
    ...(over.droppedRows ? { lastDroppedAt: "2026-12-05T10:00:00Z" } : {}),
  },
});

const button = (name: string | RegExp) => screen.findByRole("button", { name });
const section = () => screen.getByRole("region", { name: "Incoming webhook" });

beforeEach(() => {
  jest.clearAllMocks();
  switchMock.mockResolvedValue(undefined);
  jest.mocked(fetchSources).mockResolvedValue([]);
});

describe("the stored rows of a webhook source", () => {
  it("in replace mode says deliveries replace, with no repeat note", async () => {
    statusMock.mockResolvedValue(stored({ rowCount: 3 }));
    renderAsWebhookUser(<WebhookDeliverySection sourceId="wh-1" />);
    expect(await screen.findByText("Replaces all rows")).toBeInTheDocument();
    expect(section()).toHaveTextContent("each delivery replaces all of them");
    expect(section()).toHaveTextContent("Rows stored: 3");
    expect(section()).not.toHaveTextContent(/added twice|been dropped/);
  });

  it("in incremental mode shows the count, what was dropped and when, and the repeat note", async () => {
    statusMock.mockResolvedValue(stored({ droppedRows: 1234 }));
    renderAsWebhookUser(<WebhookDeliverySection sourceId="wh-1" syncMode="incremental" />);
    expect(await screen.findByText("Adds to the existing rows")).toBeInTheDocument();
    expect(section()).toHaveTextContent("each delivery adds its rows to the stored ones");
    expect(section()).toHaveTextContent(`Rows stored: ${(1200).toLocaleString()}`);
    expect(section()).toHaveTextContent(
      `${(1234).toLocaleString()} older rows have been dropped, the last on ${new Date("2026-12-05T10:00:00Z").toLocaleString()}`,
    );
    expect(section()).toHaveTextContent("its rows are added twice");
    expect(section()).toHaveTextContent("up to 10,000");
    expect(section()).not.toHaveTextContent("replaces all of them");
  });

  it("asks before switching to adding, saying the rows stay, then switches", async () => {
    statusMock.mockResolvedValue(stored({ rowCount: 3 }));
    renderAsWebhookUser(<WebhookDeliverySection sourceId="wh-1" />);
    fireEvent.click(await button("Add to the existing rows instead"));
    await button("Confirm change of sync mode");
    expect(switchMock).not.toHaveBeenCalled();
    expect(section()).toHaveTextContent(
      "The 3 stored rows stay, and later deliveries add to them. Only the newest rows are kept, up to 10,000.",
    );
    expect(await button("Cancel change of sync mode")).toHaveFocus();
    fireEvent.click(await button("Confirm change of sync mode"));
    await waitFor(() => expect(switchMock).toHaveBeenCalledWith("wh-1", "incremental"));
    await waitFor(() => expect(fetchSources).toHaveBeenCalled());
  });

  it("asks before switching to replacing, saying the next delivery removes them all", async () => {
    statusMock.mockResolvedValue(stored());
    renderAsWebhookUser(<WebhookDeliverySection sourceId="wh-1" syncMode="incremental" />);
    fireEvent.click(await button("Replace all rows instead"));
    await button("Confirm change of sync mode");
    expect(section()).toHaveTextContent(
      `The ${(1200).toLocaleString()} stored rows stay until the next delivery, which removes them all.`,
    );
    fireEvent.click(await button("Cancel change of sync mode"));
    expect(switchMock).not.toHaveBeenCalled();
    expect(await button("Replace all rows instead")).toHaveFocus();
  });

  it("switches at once when nothing is stored, and shows the server's refusal", async () => {
    statusMock.mockResolvedValue(stored({ rowCount: 0 }));
    switchMock.mockRejectedValue({
      isAxiosError: true,
      response: { data: { error: "create a new source" } },
    });
    renderAsWebhookUser(<WebhookDeliverySection sourceId="wh-1" />);
    fireEvent.click(await button("Add to the existing rows instead"));
    await waitFor(() => expect(switchMock).toHaveBeenCalledWith("wh-1", "incremental"));
    expect(await screen.findByText(/create a new source/)).toBeInTheDocument();
  });

  it("counts the rows stored now, not those of the page load, before it decides to ask", async () => {
    statusMock
      .mockResolvedValueOnce(stored({ rowCount: 0 }))
      .mockResolvedValue(stored({ rowCount: 3 }));
    renderAsWebhookUser(<WebhookDeliverySection sourceId="wh-1" />);
    fireEvent.click(await button("Add to the existing rows instead"));
    await button("Confirm change of sync mode");
    expect(section()).toHaveTextContent("The 3 stored rows stay");
    expect(section()).toHaveTextContent("Rows stored: 3");
    expect(switchMock).not.toHaveBeenCalled();
  });

  it("says it is checking while it reads the count, and nothing is being changed", async () => {
    statusMock
      .mockResolvedValueOnce(stored({ rowCount: 3 }))
      .mockReturnValue(new Promise(() => {}));
    renderAsWebhookUser(<WebhookDeliverySection sourceId="wh-1" />);
    fireEvent.click(await button("Add to the existing rows instead"));
    expect(await button("Checking…")).toBeDisabled();
    expect(screen.queryByRole("button", { name: "Changing…" })).not.toBeInTheDocument();
  });

  it("changes nothing when the count cannot be read, and says so", async () => {
    statusMock
      .mockResolvedValueOnce(stored({ rowCount: 0 }))
      .mockRejectedValue({ isAxiosError: true, response: { data: { error: "count failed" } } });
    renderAsWebhookUser(<WebhookDeliverySection sourceId="wh-1" />);
    fireEvent.click(await button("Add to the existing rows instead"));
    expect(await screen.findByText(/count failed/)).toBeInTheDocument();
    expect(switchMock).not.toHaveBeenCalled();
    expect(await button("Add to the existing rows instead")).toBeEnabled();
  });

  it("offers no switch while the flag is off", async () => {
    statusMock.mockResolvedValue(stored());
    renderAsWebhookUser(<WebhookDeliverySection sourceId="wh-1" />, false);
    expect(await screen.findByText("Replaces all rows")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /instead/ })).not.toBeInTheDocument();
  });
});
