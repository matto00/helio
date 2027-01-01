import { configureStore } from "@reduxjs/toolkit";
import { act, renderHook } from "@testing-library/react";
import { AxiosError, type AxiosAdapter } from "axios";
import { useEffect, type PropsWithChildren } from "react";
import { Provider } from "react-redux";
import { MemoryRouter, useLocation } from "react-router-dom";

import { httpClient, setupAuthInterceptor } from "../../../services/httpClient";
import { reportRunFinished } from "../../../services/runFinished";
import { runSessionResets } from "../../../shared/session/sessionReset";
import { toastsReducer } from "../../toasts/state/toastsSlice";
import * as alertsService from "../services/alertsService";
import { alertInboxReducer } from "../state/alertInboxSlice";
import { resetAlertInboxDocumentForTests, useAlertInboxMonitor } from "./useAlertInboxMonitor";

const AS_OF = "2027-01-01T10:00:00.123456Z";
const status = (unread: number, unannounced = 0) => ({ unread, unannounced, asOf: AS_OF });

let visibility: DocumentVisibilityState = "visible";
let navigation = "navigate";
let path = "";
let read: jest.SpyInstance;
let announce: jest.SpyInstance;

function mount() {
  const store = configureStore({
    reducer: { alertInbox: alertInboxReducer, toasts: toastsReducer },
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
  const utils = renderHook(() => useAlertInboxMonitor(), { wrapper });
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
  visibility = "visible";
  navigation = "navigate";
  Object.defineProperty(document, "visibilityState", { configurable: true, get: () => visibility });
  Object.defineProperty(performance, "getEntriesByType", {
    configurable: true,
    value: () => [{ type: navigation }],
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
