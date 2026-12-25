// HEL-604: the source detail of a webhook source. It has nothing to refresh, test or edit; and a token shown for one source never
// follows the panel to another.

import { fireEvent, screen, waitFor } from "@testing-library/react";
import { useState } from "react";

import { renderWithStore } from "../../../test/renderWithStore";
import { fetchRestPreview } from "../services/dataSourceService";
import { createWebhookToken, fetchWebhookTokenStatus } from "../services/dataSourceServiceWebhook";
import { FAKE_TOKEN, webhookSource } from "../test/webhookFixtures";
import { SourceDetailPanel } from "./SourceDetailPanel";

jest.mock("../services/dataSourceService", () => ({
  fetchCsvPreview: jest.fn(),
  fetchRestPreview: jest.fn(),
  refreshSource: jest.fn(),
  deleteSource: jest.fn(),
  updateSource: jest.fn(),
  fetchSourceReferences: jest.fn(() => Promise.resolve([])),
}));
jest.mock("../services/dataSourceServiceWebhook", () => ({
  fetchWebhookTokenStatus: jest.fn(),
  createWebhookToken: jest.fn(),
  revokeWebhookToken: jest.fn(),
}));

beforeEach(() => {
  jest.clearAllMocks();
  jest.mocked(fetchWebhookTokenStatus).mockResolvedValue({ active: false });
  jest
    .mocked(createWebhookToken)
    .mockResolvedValue({ token: FAKE_TOKEN, createdAt: "2026-12-03T00:00:00Z" });
});

function Switcher() {
  const [id, setId] = useState("wh-1");
  return (
    <>
      <button type="button" onClick={() => setId((v) => (v === "wh-1" ? "wh-2" : "wh-1"))}>
        switch
      </button>
      <SourceDetailPanel source={webhookSource({ id })} />
    </>
  );
}

describe("SourceDetailPanel for a webhook source", () => {
  it("names the kind, shows the delivery section and offers no refresh, test or settings edit", () => {
    renderWithStore(<SourceDetailPanel source={webhookSource()} />);
    expect(
      screen.getByText("Incoming webhook", { selector: ".source-detail-panel__type" }),
    ).toBeInTheDocument();
    expect(screen.getByRole("region", { name: "Incoming webhook" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /refresh/i })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /test connection/i })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Edit settings" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /re-upload/i })).not.toBeInTheDocument();
    expect(screen.getByText(/appear after the first delivery/i)).toBeInTheDocument();
  });

  it("previews the stored rows", async () => {
    jest.mocked(fetchRestPreview).mockResolvedValue({ rows: [{ sku: "A-1" }] });
    renderWithStore(<SourceDetailPanel source={webhookSource()} />);
    fireEvent.click(screen.getByRole("button", { name: "Preview" }));
    expect(await screen.findByText("A-1")).toBeInTheDocument();
    expect(fetchRestPreview).toHaveBeenCalledWith("wh-1");
  });

  it("drops a shown token when the source changes, also after coming back", async () => {
    renderWithStore(<Switcher />);
    fireEvent.click(await screen.findByRole("button", { name: "Create token" }));
    expect(await screen.findByDisplayValue(FAKE_TOKEN)).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "switch" }));
    expect(screen.queryByDisplayValue(FAKE_TOKEN)).not.toBeInTheDocument();
    await waitFor(() => expect(fetchWebhookTokenStatus).toHaveBeenCalledWith("wh-2"));
    fireEvent.click(screen.getByRole("button", { name: "switch" }));
    expect(screen.queryByDisplayValue(FAKE_TOKEN)).not.toBeInTheDocument();
  });
});
