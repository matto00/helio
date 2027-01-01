import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";

import { renderWithStore } from "../../../test/renderWithStore";
import * as alertsService from "../services/alertsService";
import { unreadReported } from "../state/alertInboxSlice";
import type { AlertInboxItem } from "../types/alert";
import { AlertsPage } from "./AlertsPage";

function item(id: string, minute: number, extra: Partial<AlertInboxItem> = {}): AlertInboxItem {
  const at = `2027-01-01T10:${String(minute).padStart(2, "0")}:00.000001Z`;
  return {
    eventId: id,
    ruleName: `Rule ${id}`,
    severity: "warning",
    state: "firing",
    value: 42,
    firedAt: at,
    deliveredAt: at,
    read: false,
    ...extra,
  };
}

const answer = (unread: number) => ({ unread, unannounced: 0, asOf: "2027-01-01T11:00:00Z" });

let list: jest.SpyInstance;
let read: jest.SpyInstance;
let dismiss: jest.SpyInstance;
let readAll: jest.SpyInstance;

beforeEach(() => {
  list = jest.spyOn(alertsService, "fetchAlerts").mockResolvedValue({
    items: [
      item("a", 3, { severity: "critical", output: { id: "o1", name: "O", pipelineId: "p1" } }),
      item("b", 2, { state: "resolved", read: true }),
      item("c", 1, { severity: "info", value: { value: 5, baseline: 4 } }),
    ],
  });
  read = jest.spyOn(alertsService, "markAlertRead").mockResolvedValue(answer(1));
  dismiss = jest.spyOn(alertsService, "dismissAlert").mockResolvedValue(answer(1));
  readAll = jest.spyOn(alertsService, "markAllAlertsRead").mockResolvedValue(answer(0));
});
afterEach(() => jest.restoreAllMocks());

async function open(unread = 2) {
  const utils = renderWithStore(<AlertsPage />, undefined, "/alerts");
  act(() => {
    utils.store.dispatch(unreadReported(unread));
  });
  await screen.findByText("Rule a");
  return utils;
}

const row = (name: string) => screen.getByText(name).closest("li") as HTMLElement;
const dismissButton = (name: string) => within(row(name)).getByRole("button", { name: "Dismiss" });

describe("AlertsPage", () => {
  it("shows each alert with severity in words, value, state and a spoken Unread", async () => {
    await open();
    expect(row("Rule a")).toHaveTextContent(/Critical.*Unread.*Value 42.*Still firing/);
    expect(row("Rule b")).toHaveTextContent(/Warning.*Resolved/);
    expect(row("Rule b")).not.toHaveTextContent("Unread");
    expect(row("Rule c")).toHaveTextContent(/Info.*Value 5, compared with 4/);
    expect(screen.getByRole("link", { name: "Rule a" })).toHaveAttribute(
      "href",
      "/pipelines/p1?outputId=o1",
    );
    expect(screen.queryByRole("link", { name: "Rule b" })).toBeNull();
    expect(within(row("Rule b")).queryByRole("button", { name: "Mark as read" })).toBeNull();
  });

  it("marks one read, keeping the row and moving focus to it, not to Dismiss", async () => {
    const { store } = await open();
    const button = within(row("Rule a")).getByRole("button", { name: "Mark as read" });
    button.focus();
    fireEvent.click(button);
    await waitFor(() => expect(store.getState().alertInbox.unread).toBe(1));
    expect(read).toHaveBeenCalledWith("a");
    expect(row("Rule a")).not.toHaveTextContent("Unread");
    expect(row("Rule a")).toHaveFocus();
    expect(row("Rule a")).toHaveAttribute("tabindex", "-1");
  });

  it("has a visible title", async () => {
    await open();
    expect(screen.getByRole("heading", { level: 1, name: "Alerts" })).toBeVisible();
  });

  it("does not take focus later when marking all changed no shown row", async () => {
    list.mockResolvedValue({ items: [item("a", 3, { read: true })] });
    const { store } = await open(2);
    const button = screen.getByRole("button", { name: "Mark all as read" });
    button.focus();
    fireEvent.click(button);
    const region = screen.getByRole("region", { name: "Alerts" });
    await waitFor(() => expect(region).toHaveFocus());

    dismissButton("Rule a").focus();
    list.mockResolvedValue({ items: [item("new", 4), item("a", 3, { read: true })] });
    act(() => {
      store.dispatch(unreadReported(1));
    });
    await screen.findByText("Rule new");
    expect(dismissButton("Rule a")).toHaveFocus();
  });

  it("keeps focus in the list when Show older goes after the last page", async () => {
    list.mockReset();
    list
      .mockResolvedValueOnce({ items: [item("a", 3)], nextCursor: "c1" })
      .mockResolvedValueOnce({ items: [item("old", 1)] });
    renderWithStore(<AlertsPage />);
    const more = await screen.findByRole("button", { name: "Show older" });
    more.focus();
    fireEvent.click(more);
    await screen.findByText("Rule old");
    expect(screen.queryByRole("button", { name: "Show older" })).toBeNull();
    await waitFor(() => expect(dismissButton("Rule old")).toHaveFocus());
  });

  it("marks a linked alert read when its name is followed", async () => {
    await open();
    fireEvent.click(screen.getByRole("link", { name: "Rule a" }));
    expect(read).toHaveBeenCalledWith("a");
  });

  it("marks all read up to the newest one shown", async () => {
    await open();
    fireEvent.click(screen.getByRole("button", { name: "Mark all as read" }));
    await waitFor(() => expect(screen.queryByText("Unread")).toBeNull());
    expect(readAll).toHaveBeenCalledWith("2027-01-01T10:03:00.000001Z");
    // The button goes with the server's answer, and the focus moves then.
    await waitFor(() => expect(screen.getByRole("region", { name: "Alerts" })).toHaveFocus());
    expect(screen.queryByRole("button", { name: "Mark all as read" })).toBeNull();
  });

  it("moves focus to the next row's Dismiss, then the previous one's, then the region", async () => {
    await open();
    fireEvent.click(dismissButton("Rule b"));
    await waitFor(() => expect(screen.queryByText("Rule b")).toBeNull());
    expect(dismissButton("Rule c")).toHaveFocus();
    fireEvent.click(dismissButton("Rule c"));
    await waitFor(() => expect(screen.queryByText("Rule c")).toBeNull());
    expect(dismissButton("Rule a")).toHaveFocus();
    fireEvent.click(dismissButton("Rule a"));
    await waitFor(() => expect(screen.queryByText("Rule a")).toBeNull());
    expect(screen.getByRole("region", { name: "Alerts" })).toHaveFocus();
  });

  it("puts the row back and says so when an action fails", async () => {
    dismiss.mockRejectedValue(new Error("no"));
    read.mockRejectedValue(new Error("no"));
    const { store } = await open();
    fireEvent.click(dismissButton("Rule b"));
    await waitFor(() => expect(store.getState().toasts.items).toHaveLength(1));
    expect(
      screen.getAllByRole("listitem").map((li) => li.textContent?.match(/Rule \w/)?.[0]),
    ).toEqual(["Rule a", "Rule b", "Rule c"]);
    fireEvent.click(within(row("Rule a")).getByRole("button", { name: "Mark as read" }));
    await waitFor(() => expect(store.getState().toasts.items).toHaveLength(2));
    expect(row("Rule a")).toHaveTextContent("Unread");
    const toasts: Array<{ message: string }> = store.getState().toasts.items;
    expect(toasts.map((t) => t.message)).toEqual([
      "Failed to dismiss the alert.",
      "Failed to mark the alert as read.",
    ]);
  });

  it("shows older alerts, and keeps them when the count changes from outside", async () => {
    const page = Array.from({ length: 50 }, (_, n) => item(`n${n}`, 59 - n));
    list.mockReset();
    list
      .mockResolvedValueOnce({ items: [item("a", 59), ...page.slice(1)], nextCursor: "c1" })
      .mockResolvedValueOnce({ items: [item("old", 1)] })
      .mockResolvedValueOnce({
        items: [item("new", 59), item("a", 59), ...page.slice(1, 49)],
        nextCursor: "c2",
      });
    // Not `open()`: a count reported from outside reads the list again, which is what is under test below.
    const { store } = renderWithStore(<AlertsPage />);
    await screen.findByText("Rule a");
    fireEvent.click(screen.getByRole("button", { name: "Show older" }));
    await screen.findByText("Rule old");
    expect(list.mock.calls).toEqual([[null], ["c1"]]);
    act(() => {
      store.dispatch(unreadReported(3));
    });
    await screen.findByText("Rule new");
    const shown: Array<{ eventId: string }> = store.getState().alertInbox.items;
    const ids = shown.map((i) => i.eventId);
    expect(ids.slice(0, 2)).toEqual(["new", "a"]);
    expect(ids.slice(-2)).toEqual(["n49", "old"]);
    expect(new Set(ids).size).toBe(ids.length);
    expect(screen.queryByRole("button", { name: "Show older" })).toBeNull();
  });

  it("shows no failure for a second press while older alerts are still loading", async () => {
    let answerOlder: (page: { items: AlertInboxItem[] }) => void = () => undefined;
    list.mockReset();
    list
      .mockResolvedValueOnce({ items: [item("a", 3)], nextCursor: "c1" })
      .mockReturnValueOnce(new Promise((resolve) => (answerOlder = resolve)));
    const { store } = renderWithStore(<AlertsPage />);
    const more = await screen.findByRole("button", { name: "Show older" });
    fireEvent.click(more);
    fireEvent.click(more);
    await act(async () => answerOlder({ items: [item("old", 1)] }));
    expect(list).toHaveBeenCalledTimes(2);
    expect(store.getState().toasts.items).toEqual([]);
  });

  it("says there are no alerts, and links to no page for making a rule", async () => {
    list.mockResolvedValue({ items: [] });
    renderWithStore(<AlertsPage />);
    expect(await screen.findByText("No alerts")).toBeInTheDocument();
    expect(screen.getByText("When an alert fires, it appears here.")).toBeInTheDocument();
    expect(screen.queryByRole("link")).toBeNull();
    expect(screen.queryByRole("button")).toBeNull();
  });

  it("shows a loading state first, then an error with a retry that loads the list", async () => {
    list.mockRejectedValueOnce(new Error("down"));
    renderWithStore(<AlertsPage />);
    expect(screen.getByLabelText("Loading")).toBeInTheDocument();
    expect(await screen.findByRole("alert")).toHaveTextContent("Failed to load alerts.");
    expect(screen.queryByText("No alerts")).toBeNull();
    fireEvent.click(screen.getByRole("button", { name: "Retry" }));
    expect(await screen.findByText("Rule a")).toBeInTheDocument();
  });
});
