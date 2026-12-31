import { act, renderHook, waitFor } from "@testing-library/react";

import * as service from "./googleSheetsGrantService";
import { redirectToGoogle } from "./externalRedirect";
import { useGoogleSheetsGrant } from "./useGoogleSheetsGrant";

jest.mock("./googleSheetsGrantService", () => {
  const actual = jest.requireActual<typeof service>("./googleSheetsGrantService");
  return {
    GoogleSheetsGrantStartError: actual.GoogleSheetsGrantStartError,
    getGoogleSheetsGrantStatus: jest.fn(),
    startGoogleSheetsGrant: jest.fn(),
    disconnectGoogleSheetsGrant: jest.fn(),
  };
});
jest.mock("./externalRedirect", () => ({ redirectToGoogle: jest.fn() }));

const api = jest.mocked(service);
const UNCONFIRMED =
  "Helio deleted its copy of the access, but Google did not confirm that it ended. You can remove Helio in your Google Account, among the apps connected to it.";

beforeEach(() => jest.resetAllMocks());

describe("useGoogleSheetsGrant", () => {
  it("reads the grant state from the status route only", async () => {
    api.getGoogleSheetsGrantStatus.mockResolvedValue({ connected: false });
    const { result } = renderHook(() => useGoogleSheetsGrant());
    expect(result.current.status).toBe("loading");
    await waitFor(() => expect(result.current.status).toBe("disconnected"));
  });

  it("reports connected", async () => {
    api.getGoogleSheetsGrantStatus.mockResolvedValue({ connected: true });
    const { result } = renderHook(() => useGoogleSheetsGrant());
    await waitFor(() => expect(result.current.status).toBe("connected"));
  });

  it("reports an error when the status read fails, and refresh recovers", async () => {
    api.getGoogleSheetsGrantStatus.mockRejectedValueOnce(new Error("x"));
    const { result } = renderHook(() => useGoogleSheetsGrant());
    await waitFor(() => expect(result.current.status).toBe("error"));
    api.getGoogleSheetsGrantStatus.mockResolvedValue({ connected: true });
    await act(() => result.current.refresh());
    expect(result.current.status).toBe("connected");
  });

  it("connect saves the return state first, then redirects to the consent url", async () => {
    api.getGoogleSheetsGrantStatus.mockResolvedValue({ connected: false });
    api.startGoogleSheetsGrant.mockResolvedValue("https://accounts.google.com/c");
    const order: string[] = [];
    jest.mocked(redirectToGoogle).mockImplementation(() => void order.push("redirect"));
    const { result } = renderHook(() => useGoogleSheetsGrant());
    await waitFor(() => expect(result.current.status).toBe("disconnected"));
    await act(() => result.current.connect(() => order.push("save")));
    expect(order).toEqual(["save", "redirect"]);
    expect(redirectToGoogle).toHaveBeenCalledWith("https://accounts.google.com/c");
  });

  it("a 503 start shows the curated not-available state and does not redirect or save", async () => {
    api.getGoogleSheetsGrantStatus.mockResolvedValue({ connected: false });
    api.startGoogleSheetsGrant.mockRejectedValue(
      new service.GoogleSheetsGrantStartError("unavailable"),
    );
    const save = jest.fn();
    const { result } = renderHook(() => useGoogleSheetsGrant());
    await waitFor(() => expect(result.current.status).toBe("disconnected"));
    await act(() => result.current.connect(save));
    expect(result.current.unavailable).toBe(true);
    expect(result.current.message).toBeNull();
    expect(save).not.toHaveBeenCalled();
    expect(redirectToGoogle).not.toHaveBeenCalled();
  });

  it("any other start failure shows one curated message", async () => {
    api.getGoogleSheetsGrantStatus.mockResolvedValue({ connected: false });
    api.startGoogleSheetsGrant.mockRejectedValue(new service.GoogleSheetsGrantStartError("other"));
    const { result } = renderHook(() => useGoogleSheetsGrant());
    await waitFor(() => expect(result.current.status).toBe("disconnected"));
    await act(() => result.current.connect());
    expect(result.current.unavailable).toBe(false);
    expect(result.current.message).toBe("Could not start the Google connection. Try again.");
    expect(redirectToGoogle).not.toHaveBeenCalled();
  });

  it("disconnect calls the route then reads the status again", async () => {
    api.getGoogleSheetsGrantStatus.mockResolvedValueOnce({ connected: true });
    api.disconnectGoogleSheetsGrant.mockResolvedValue(true);
    const { result } = renderHook(() => useGoogleSheetsGrant());
    await waitFor(() => expect(result.current.status).toBe("connected"));
    api.getGoogleSheetsGrantStatus.mockResolvedValue({ connected: false });
    await act(() => result.current.disconnect());
    expect(api.disconnectGoogleSheetsGrant).toHaveBeenCalledTimes(1);
    expect(result.current.status).toBe("disconnected");
  });

  it("an unconfirmed disconnect leaves a notice, before the status is read again, until the next connect", async () => {
    api.getGoogleSheetsGrantStatus.mockResolvedValueOnce({ connected: true });
    api.disconnectGoogleSheetsGrant.mockResolvedValue(false);
    const { result } = renderHook(() => useGoogleSheetsGrant());
    await waitFor(() => expect(result.current.status).toBe("connected"));
    let answerStatus: (status: { connected: boolean }) => void = () => {};
    api.getGoogleSheetsGrantStatus.mockReturnValueOnce(
      new Promise((resolve) => (answerStatus = resolve)),
    );
    let disconnecting: Promise<void> = Promise.resolve();
    act(() => void (disconnecting = result.current.disconnect()));
    await waitFor(() => expect(result.current.notice).toBe(UNCONFIRMED));
    expect(result.current.status).toBe("connected");
    await act(async () => {
      answerStatus({ connected: false });
      await disconnecting;
    });
    expect(result.current.status).toBe("disconnected");
    expect(result.current.notice).toBe(UNCONFIRMED);
    api.startGoogleSheetsGrant.mockResolvedValue("https://accounts.google.com/c");
    await act(() => result.current.connect());
    expect(result.current.notice).toBeNull();
  });

  it("a failed disconnect keeps the state and shows a curated message", async () => {
    api.getGoogleSheetsGrantStatus.mockResolvedValue({ connected: true });
    api.disconnectGoogleSheetsGrant.mockRejectedValue(new Error("raw"));
    const { result } = renderHook(() => useGoogleSheetsGrant());
    await waitFor(() => expect(result.current.status).toBe("connected"));
    await act(() => result.current.disconnect());
    expect(result.current.status).toBe("connected");
    expect(result.current.message).toBe("Could not disconnect Google Sheets. Try again.");
  });
});
