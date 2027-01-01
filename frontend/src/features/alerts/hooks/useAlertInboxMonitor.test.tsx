import { configureStore } from "@reduxjs/toolkit";
import { act, renderHook } from "@testing-library/react";
import { AxiosError, type AxiosAdapter } from "axios";
import { useEffect, type PropsWithChildren } from "react";
import { Provider } from "react-redux";
import { MemoryRouter, useLocation } from "react-router-dom";

import { httpClient, setupAuthInterceptor } from "../../../services/httpClient";
import { reportRunFinished } from "../../../services/runFinished";
import { bumpSessionEpoch } from "../../../shared/session/sessionEpoch";
import { runSessionResets } from "../../../shared/session/sessionReset";
import { toastsReducer } from "../../toasts/state/toastsSlice";
import * as alertsService from "../services/alertsService";
import { alertInboxReducer, dismiss, markAllRead, markRead } from "../state/alertInboxSlice";
import type { AlertInboxItem } from "../types/alert";
import { resetAlertInboxDocumentForTests, useAlertInboxMonitor } from "./useAlertInboxMonitor";

const AS_OF = "2027-01-01T10:00:00.123456Z";
const LOOKED_BACK = "2027-01-01T09:59:00.123Z";
const KEPT_KEY = "helio.lastAlertStatus";
const status = (unread: number, unannounced = 0) => ({ unread, unannounced, asOf: AS_OF });

let visibility: DocumentVisibilityState = "visible";
let navigation = "navigate";
let loadedPath = "/";
let userId = "user-1";
let path = "";
let read: jest.SpyInstance;
let announce: jest.SpyInstance;

function mount({ strict = false } = {}) {
  const store = configureStore({
    reducer: {
      alertInbox: alertInboxReducer,
      toasts: toastsReducer,
      auth: () => ({ currentUser: { id: userId } }),
    },
    middleware: (defaults) => defaults({ serializableCheck: false }),
  });
  function Path() {
    const { pathname } = useLocation();
    useEffect(() => {
      path = pathname;
    });
    return null;
  }
  const wrapper = ({ children }: PropsWithChildren) => (
    <Provider store={store}>
      <MemoryRouter>
        <Path />
        {children}
      </MemoryRouter>
    </Provider>
  );
  const utils = renderHook(() => useAlertInboxMonitor(), { wrapper, reactStrictMode: strict });
  return { store, ...utils };
}

const pass = (ms: number) => act(() => jest.advanceTimersByTimeAsync(ms));

function setVisibility(value: DocumentVisibilityState) {
  visibility = value;
  act(() => {
    document.dispatchEvent(new Event("visibilitychange"));
  });
}

beforeEach(() => {
  jest.useFakeTimers();
  resetAlertInboxDocumentForTests();
  window.localStorage.clear();
  visibility = "visible";
  navigation = "navigate";
  loadedPath = "/";
  userId = "user-1";
  Object.defineProperty(document, "visibilityState", { configurable: true, get: () => visibility });
  Object.defineProperty(performance, "getEntriesByType", {
    configurable: true,
    value: () => [{ type: navigation, name: `http://localhost${loadedPath}` }],
  });
  read = jest.spyOn(alertsService, "fetchAlertStatus").mockResolvedValue(status(0));
  announce = jest.spyOn(alertsService, "announceAlerts").mockResolvedValue({ count: 0 });
});

afterEach(() => {
  jest.restoreAllMocks();
  jest.useRealTimers();
});

describe("useAlertInboxMonitor: when it reads", () => {
  it("reads when the shell opens and every 30 s, asking since the first read's time", async () => {
    read.mockResolvedValue(status(2));
    const { store } = mount();
    await pass(0);
    expect(read.mock.calls).toEqual([[null]]);
    expect(store.getState().alertInbox.unread).toBe(2);
    await pass(29_999);
    expect(read).toHaveBeenCalledTimes(1);
    await pass(1);
    expect(read.mock.calls).toEqual([[null], [AS_OF]]);
    expect(announce).not.toHaveBeenCalled();
  });

  it("sends nothing while hidden and reads at once when shown, at most once per 15 s", async () => {
    mount();
    await pass(0);
    setVisibility("hidden");
    await pass(5 * 60_000);
    expect(read).toHaveBeenCalledTimes(1);
    setVisibility("visible");
    await pass(0);
    expect(read).toHaveBeenCalledTimes(2);
    setVisibility("hidden");
    setVisibility("visible");
    await pass(0);
    expect(read).toHaveBeenCalledTimes(2);
  });

  it("reads 1 s after a run ends, and makes a second extra read wait 15 s without dropping it", async () => {
    mount();
    await pass(0);
    act(() => reportRunFinished());
    act(() => reportRunFinished());
    await pass(999);
    expect(read).toHaveBeenCalledTimes(1);
    await pass(1);
    expect(read).toHaveBeenCalledTimes(2);
    act(() => reportRunFinished());
    await pass(14_999);
    expect(read).toHaveBeenCalledTimes(2);
    await pass(1);
    expect(read).toHaveBeenCalledTimes(3);
  });

  it("stops reading once the shell is gone", async () => {
    const { unmount } = mount();
    await pass(0);
    unmount();
    act(() => reportRunFinished());
    await pass(120_000);
    expect(read).toHaveBeenCalledTimes(1);
  });

  it.each([
    ["a 429", () => Promise.reject(new AxiosError("too many", "429"))],
    ["an answer without a numeric count", () => Promise.resolve("<html>" as never)],
  ])("keeps the last count after %s and tries again at the next tick", async (_, answer) => {
    read.mockResolvedValueOnce(status(4)).mockImplementationOnce(answer);
    const { store } = mount();
    await pass(30_000);
    expect(store.getState().alertInbox.unread).toBe(4);
    await pass(30_000);
    expect(read).toHaveBeenCalledTimes(3);
  });

  it("ends the session on a 401 like any other request", async () => {
    jest.restoreAllMocks();
    const dispatched: string[] = [];
    const adapter = httpClient.defaults.adapter;
    const refuse: AxiosAdapter = (config) =>
      Promise.reject(new AxiosError("no", "401", config, null, { status: 401, config } as never));
    httpClient.defaults.adapter = refuse;
    setupAuthInterceptor(
      (action) => dispatched.push(action.type),
      () => undefined,
    );
    const { unmount } = mount();
    await pass(0);
    expect(dispatched).toEqual(["auth/clearAuth"]);
    unmount();
    httpClient.defaults.adapter = adapter;
    httpClient.interceptors.response.clear();
  });
});

describe("useAlertInboxMonitor: the message", () => {
  it("shows one message for one claim, leading to the inbox", async () => {
    read.mockResolvedValueOnce(status(0)).mockResolvedValue(status(1, 1));
    announce.mockResolvedValue({ count: 1, severity: "critical", ruleName: "Orders dropped" });
    const { store } = mount();
    await pass(30_000);
    expect(announce.mock.calls).toEqual([[AS_OF]]);
    const toasts = store.getState().toasts.items;
    expect(toasts.map((t) => [t.message, t.variant, t.action?.label])).toEqual([
      ["Alert: Orders dropped", "error", "View"],
    ]);
    act(() => toasts[0].action?.onClick());
    expect(path).toBe("/alerts");
  });

  it("groups several alerts, and shows nothing when another tab took them", async () => {
    read.mockResolvedValueOnce(status(0)).mockResolvedValue(status(3, 3));
    announce.mockResolvedValueOnce({ count: 3, severity: "warning" });
    const { store } = mount();
    await pass(30_000);
    await pass(30_000);
    expect(announce).toHaveBeenCalledTimes(2);
    expect(store.getState().toasts.items.map((t) => [t.message, t.variant])).toEqual([
      ["3 new alerts", "warning"],
    ]);
  });

  it("tells the open page to read again after a claim, even when the count is unchanged", async () => {
    read.mockResolvedValueOnce(status(1)).mockResolvedValue(status(1, 1));
    announce.mockResolvedValueOnce({ count: 1, severity: "info", ruleName: "Swapped" });
    const { store } = mount();
    await pass(0);
    const before = store.getState().alertInbox.revision;
    await pass(30_000);
    expect(store.getState().alertInbox.unread).toBe(1);
    expect(store.getState().alertInbox.revision).toBe(before + 1);
    // Another tab took the next one: nothing new here, so no extra read.
    await pass(30_000);
    expect(store.getState().alertInbox.revision).toBe(before + 1);
  });

  it("asks from one minute back after a reload, and reads again at once", async () => {
    navigation = "reload";
    mount();
    await pass(0);
    expect(read.mock.calls).toEqual([[null], ["2027-01-01T09:59:00.123Z"]]);
  });

  it("asks from its own time after a sign-out, never from the last session's", async () => {
    const first = mount();
    await pass(0);
    first.unmount();
    runSessionResets();
    read.mockResolvedValue({ ...status(0), asOf: "2027-01-01T12:00:00Z" });
    mount();
    await pass(30_000);
    expect(read.mock.calls.slice(1)).toEqual([[null], ["2027-01-01T12:00:00Z"]]);
  });

  it("treats a sign-in on a reloaded sign-in page as a sign-in, not a reload", async () => {
    navigation = "reload";
    runSessionResets(); // the reloaded page had no session
    mount();
    await pass(30_000);
    expect(read.mock.calls).toEqual([[null], [AS_OF]]);
  });
});

/** An earlier page load that read `unread`; `later` ms pass before the next document starts. */
async function earlierPage(unread: number, later = 10_000) {
  read.mockResolvedValue(status(unread));
  const page = mount();
  await pass(0);
  page.unmount();
  resetAlertInboxDocumentForTests();
  await pass(later);
  read.mockClear();
}

describe("useAlertInboxMonitor: the kept check", () => {
  it("sends no read on a page opened within 30 s, shows the kept count and reads at the 30 s mark", async () => {
    await earlierPage(2);
    const { store } = mount();
    await pass(0);
    expect(store.getState().alertInbox.unread).toBe(2);
    await pass(19_999);
    expect(read).not.toHaveBeenCalled();
    await pass(1);
    expect(read.mock.calls).toEqual([[AS_OF]]);
    await pass(30_000);
    expect(read).toHaveBeenCalledTimes(2);
  });

  const keep = (entry: object) => () =>
    window.localStorage.setItem(
      KEPT_KEY,
      JSON.stringify({ userId, unread: 9, asOf: AS_OF, readAt: Date.now(), ...entry }),
    );

  it.each([
    ["of another user", () => void (userId = "user-2")],
    ["30 s old", () => void jest.advanceTimersByTime(20_000)],
    ["from the future", () => keep({ readAt: Date.now() + 1 })()],
    ["that is not JSON", () => window.localStorage.setItem(KEPT_KEY, "{")],
    ["with a wrong field", keep({ unread: "9" })],
    ["with no usable time", keep({ asOf: "then" })],
  ])("reads at once and ignores an entry %s", async (_, spoil) => {
    await earlierPage(9);
    spoil();
    read.mockResolvedValue(status(1));
    const { store } = mount();
    expect(store.getState().alertInbox.unread).toBe(0);
    await pass(0);
    expect(read.mock.calls).toEqual([[null]]);
    expect(store.getState().alertInbox.unread).toBe(1);
  });

  it("reads at once in a document loaded on /alerts", async () => {
    await earlierPage(2);
    loadedPath = "/alerts";
    mount();
    await pass(0);
    expect(read.mock.calls).toEqual([[null]]);
  });

  it("makes a hidden tab's first read when shown, with no look back to the kept read", async () => {
    await earlierPage(2);
    visibility = "hidden";
    mount();
    await pass(0);
    expect(read).not.toHaveBeenCalled();
    setVisibility("visible");
    await pass(0);
    expect(read.mock.calls).toEqual([[null]]);
  });

  const item = { eventId: "e1", deliveredAt: AS_OF, read: false } as AlertInboxItem;

  it.each([
    ["markAlertRead", () => markRead("e1")],
    ["dismissAlert", () => dismiss(item)],
    ["markAllAlertsRead", () => markAllRead({ upTo: AS_OF, ids: ["e1"] })],
  ] as const)("keeps the count answered to %s for the next page", async (service, action) => {
    jest.spyOn(alertsService, service).mockResolvedValue({ unread: 1 } as never);
    read.mockResolvedValue(status(3));
    const first = mount();
    await pass(10_000);
    await act(async () => void (await first.store.dispatch(action() as never)));
    first.unmount();
    resetAlertInboxDocumentForTests();
    read.mockClear();
    const { store } = mount();
    await pass(0);
    expect(store.getState().alertInbox.unread).toBe(1);
    await pass(20_000);
    expect(read).toHaveBeenCalledTimes(1);
  });

  it("does not keep an answer that arrives after its session ended", async () => {
    let answer: (value: never) => void = () => undefined;
    jest
      .spyOn(alertsService, "markAlertRead")
      .mockReturnValue(new Promise((resolve) => (answer = resolve)));
    read.mockResolvedValue(status(3));
    const { store } = mount();
    await pass(0);
    void store.dispatch(markRead("e1"));
    bumpSessionEpoch();
    await act(async () => answer({ unread: 1 } as never));
    expect(JSON.parse(window.localStorage.getItem(KEPT_KEY) ?? "null")?.unread).toBe(3);
  });

  it("reads at once and carries on when browser storage is blocked", async () => {
    await earlierPage(2);
    const blocked = () => {
      throw new DOMException("blocked", "SecurityError");
    };
    jest.spyOn(Storage.prototype, "getItem").mockImplementation(blocked);
    jest.spyOn(Storage.prototype, "setItem").mockImplementation(blocked);
    const { store } = mount();
    await pass(0);
    expect(read.mock.calls).toEqual([[null]]);
    expect(store.getState().alertInbox.unread).toBe(2);
    await pass(30_000);
    expect(read.mock.calls).toEqual([[null], [AS_OF]]);
  });

  it("reads once under StrictMode without a kept entry", async () => {
    mount({ strict: true });
    await pass(0);
    expect(read.mock.calls).toEqual([[null]]);
  });

  it.each([
    ["navigate", AS_OF],
    ["reload", LOOKED_BACK],
  ])("waits out a kept entry under StrictMode after a %s open", async (type, since) => {
    await earlierPage(2);
    navigation = type;
    mount({ strict: true });
    await pass(19_999);
    expect(read).not.toHaveBeenCalled();
    await pass(1);
    expect(read.mock.calls).toEqual([[since]]);
  });
});
