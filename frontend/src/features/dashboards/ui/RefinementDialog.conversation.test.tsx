import { act, fireEvent, screen, waitFor } from "@testing-library/react";

import {
  PATCH_SET,
  STORAGE_KEY_FOR,
  apiError,
  field,
  mockedHttpClient,
  renderDialog,
  resetDialogEnvironment,
  submitAndReceive,
} from "../test/RefinementDialogFixtures";

jest.mock("../../../services/httpClient", () => ({
  httpClient: { get: jest.fn(), post: jest.fn() },
}));

beforeEach(resetDialogEnvironment);

describe("RefinementDialog conversation behaviour (kept from the drawer)", () => {
  it("Review & apply is the only path that navigates: hands off the latest patch set, closes, clears storage", async () => {
    const onClose = jest.fn();
    renderDialog({ onClose });
    await submitAndReceive("Change it");
    fireEvent.click(screen.getByRole("button", { name: "Review & apply" }));
    const route = await screen.findByTestId("review-route");
    expect(route).toHaveTextContent(JSON.stringify(PATCH_SET));
    expect(onClose).toHaveBeenCalled();
    expect(window.sessionStorage.getItem(STORAGE_KEY_FOR("dash-1"))).toBeNull();
  });

  it("a stored conversationId rehydrates the thread from one GET", async () => {
    window.sessionStorage.setItem(STORAGE_KEY_FOR("dash-1"), "conv-42");
    mockedHttpClient.get.mockResolvedValueOnce({
      data: {
        conversationId: "conv-42",
        displayTurns: [
          { role: "user", text: "Make that a bar chart" },
          { role: "assistant", text: "Proposed 0 edits" },
        ],
        latestPatchSet: { edits: [] },
      },
    });
    renderDialog();
    await screen.findByText("Proposed 0 edits");
    expect(mockedHttpClient.get).toHaveBeenCalledWith("/api/authoring/conversations/conv-42");
    expect(mockedHttpClient.get).toHaveBeenCalledTimes(1);
    expect(screen.getByRole("button", { name: "Review & apply" })).toBeInTheDocument();
  });

  it("a stale conversation id clears and starts fresh", async () => {
    window.sessionStorage.setItem(STORAGE_KEY_FOR("dash-1"), "conv-stale");
    mockedHttpClient.get.mockRejectedValueOnce(apiError(404, {}));
    renderDialog();
    await waitFor(() =>
      expect(window.sessionStorage.getItem(STORAGE_KEY_FOR("dash-1"))).toBeNull(),
    );
    expect(screen.getByRole("button", { name: "Propose changes" })).toBeInTheDocument();
  });

  it("an authoring conversation (no latestPatchSet) degrades to a fresh one", async () => {
    window.sessionStorage.setItem(STORAGE_KEY_FOR("dash-1"), "conv-authoring");
    mockedHttpClient.get.mockResolvedValueOnce({
      data: {
        conversationId: "conv-authoring",
        displayTurns: [{ role: "user", text: "Show total revenue" }],
        latestProposal: { dashboardName: "Sales", panels: [] },
      },
    });
    renderDialog();
    await waitFor(() =>
      expect(window.sessionStorage.getItem(STORAGE_KEY_FOR("dash-1"))).toBeNull(),
    );
  });

  it("switching the target dashboard resets state and rehydrates under the new storage key", async () => {
    window.sessionStorage.setItem(STORAGE_KEY_FOR("dash-1"), "conv-1");
    mockedHttpClient.get.mockResolvedValueOnce({
      data: {
        conversationId: "conv-1",
        displayTurns: [{ role: "user", text: "dash-1 message" }],
        latestPatchSet: { edits: [] },
      },
    });
    renderDialog();
    await screen.findByText("dash-1 message");
    window.sessionStorage.setItem(STORAGE_KEY_FOR("dash-2"), "conv-2");
    mockedHttpClient.get.mockResolvedValueOnce({
      data: {
        conversationId: "conv-2",
        displayTurns: [{ role: "user", text: "dash-2 message" }],
        latestPatchSet: { edits: [] },
      },
    });
    fireEvent.click(screen.getByRole("button", { name: "Switch dashboard" }));
    await screen.findByText("dash-2 message");
    expect(screen.queryByText("dash-1 message")).not.toBeInTheDocument();
  });

  it("the thread survives close and reopen of the same mounted dialog", async () => {
    renderDialog();
    await submitAndReceive("keep me");
    const dialog = screen.getByRole("dialog", { name: "Refine with AI" });
    act(() => void fireEvent(dialog, new Event("cancel", { cancelable: true })));
    await waitFor(() =>
      expect(screen.queryByRole("dialog", { name: "Refine with AI" })).not.toBeInTheDocument(),
    );
    fireEvent.click(screen.getByRole("button", { name: "Opener" }));
    expect(await screen.findByText("keep me")).toBeInTheDocument();
  });

  it("the close button closes the dialog and calls onClose", async () => {
    const onClose = jest.fn();
    renderDialog({ onClose });
    fireEvent.click(screen.getByRole("button", { name: "Close" }));
    await waitFor(() => expect(onClose).toHaveBeenCalled());
  });
});

describe("RefinementDialog focus", () => {
  beforeEach(() => jest.useFakeTimers());
  afterEach(() => jest.useRealTimers());

  it("moves focus to the field on open", () => {
    renderDialog();
    act(() => void jest.advanceTimersByTime(5));
    expect(field()).toHaveFocus();
  });

  it("when the opener has gone (focus on body), focus returns to the passed trigger selector", () => {
    renderDialog({ restoreFocusSelector: 'button[aria-label="Dashboard actions"]' });
    act(() => void jest.advanceTimersByTime(5));
    (document.activeElement as HTMLElement | null)?.blur();
    const dialog = screen.getByRole("dialog", { name: "Refine with AI" });
    act(() => void fireEvent(dialog, new Event("cancel", { cancelable: true })));
    act(() => void jest.advanceTimersByTime(500));
    expect(screen.getByRole("button", { name: "Dashboard actions" })).toHaveFocus();
  });
});
