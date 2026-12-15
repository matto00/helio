import { act, fireEvent, render, screen } from "@testing-library/react";
import { configureStore } from "@reduxjs/toolkit";
import { AxiosError, type AxiosResponse } from "axios";
import type { PropsWithChildren } from "react";
import { Provider } from "react-redux";
import { MemoryRouter, Route, Routes } from "react-router-dom";

import * as authService from "../services/authService";
import { authReducer, type AuthState } from "../state/authSlice";
import { testUser, unauthorizedError } from "../test/authSliceFixtures";
import { ProtectedRoute, SLOW_CHECK_NOTICE_MS } from "./ProtectedRoute";

jest.mock("../services/authService");

const mocked = jest.mocked(authService);

function serverError(status: number): AxiosError {
  const response = { status, headers: {}, data: {}, statusText: "", config: {} } as AxiosResponse;
  return new AxiosError(`HTTP ${status}`, "ERR_BAD_RESPONSE", undefined, undefined, response);
}

function renderRoute(status: AuthState["status"]) {
  const store = configureStore({
    reducer: { auth: authReducer },
    preloadedState: {
      auth: { currentUser: null, status, submitStatus: "idle", mfaChallenge: null } as AuthState,
    },
  });
  function Wrapper({ children }: PropsWithChildren) {
    return (
      <MemoryRouter initialEntries={["/pipelines/abc"]}>
        <Provider store={store}>{children}</Provider>
      </MemoryRouter>
    );
  }
  render(
    <Routes>
      <Route element={<ProtectedRoute />}>
        <Route path="/pipelines/:id" element={<div>Protected content</div>} />
      </Route>
      <Route path="/login" element={<div>Login page</div>} />
    </Routes>,
    { wrapper: Wrapper },
  );
  return store;
}

beforeEach(() => {
  jest.useFakeTimers();
  mocked.getMeRequest.mockReset();
});

afterEach(() => {
  jest.useRealTimers();
});

describe("ProtectedRoute while the session check is unresolved (HEL-1577 D2)", () => {
  it("mounts the polite live region from the first render, empty, and fills it after the delay", () => {
    renderRoute("loading");
    const region = screen.getByRole("status");
    expect(region).toHaveAttribute("aria-live", "polite");
    expect(region).toHaveTextContent("");
    expect(screen.getByLabelText("Loading")).toBeInTheDocument();

    act(() => {
      jest.advanceTimersByTime(SLOW_CHECK_NOTICE_MS - 1);
    });
    expect(screen.getByRole("status")).toHaveTextContent("");
    act(() => {
      jest.advanceTimersByTime(1);
    });
    expect(screen.getByRole("status")).toHaveTextContent("Still checking your session…");
    expect(screen.getByLabelText("Loading")).toBeInTheDocument(); // the spinner stays
    expect(screen.queryByText("Login page")).not.toBeInTheDocument();
  });
});

describe("ProtectedRoute when the session check could not be completed (HEL-1577 D2)", () => {
  it("shows the error state with Retry, not the login form, and leaves the URL alone", () => {
    renderRoute("unavailable");
    expect(screen.getByText("Can't reach Helio")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Retry" })).toBeEnabled();
    expect(screen.queryByText("Login page")).not.toBeInTheDocument();
    expect(screen.queryByText("Protected content")).not.toBeInTheDocument();
  });

  it("Retry: shows Retrying… (disabled) while the check runs, then renders the page on 200", async () => {
    let answer: (u: typeof testUser) => void = () => undefined;
    mocked.getMeRequest.mockReturnValue(new Promise((resolve) => (answer = resolve)));
    const store = renderRoute("unavailable");

    fireEvent.click(screen.getByRole("button", { name: "Retry" }));
    expect(store.getState().auth.status).toBe("loading");
    const busy = screen.getByRole("button", { name: "Retrying…" });
    expect(busy).toBeDisabled();
    expect(screen.getByText("Can't reach Helio")).toBeInTheDocument(); // the error state stays, no spinner swap

    await act(async () => {
      answer(testUser);
    });
    expect(screen.getByText("Protected content")).toBeInTheDocument();
  });

  it("Retry failing again ends in the error state again", async () => {
    mocked.getMeRequest.mockRejectedValue(serverError(503));
    renderRoute("unavailable");
    fireEvent.click(screen.getByRole("button", { name: "Retry" }));
    await act(async () => {
      await jest.advanceTimersByTimeAsync(60_000);
    });
    expect(screen.getByText("Can't reach Helio")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Retry" })).toBeEnabled();
    expect(mocked.getMeRequest).toHaveBeenCalledTimes(5);
    expect(screen.queryByText("Login page")).not.toBeInTheDocument();
  });

  it("Retry answered 401 goes to the login form", async () => {
    mocked.getMeRequest.mockRejectedValue(unauthorizedError());
    renderRoute("unavailable");
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Retry" }));
    });
    expect(screen.getByText("Login page")).toBeInTheDocument();
  });

  it("a second click while a check runs starts no second check", async () => {
    mocked.getMeRequest.mockReturnValue(new Promise(() => undefined));
    renderRoute("unavailable");
    const button = screen.getByRole("button", { name: "Retry" });
    fireEvent.click(button);
    fireEvent.click(screen.getByRole("button", { name: "Retrying…" }));
    await act(async () => {
      await jest.advanceTimersByTimeAsync(10);
    });
    expect(mocked.getMeRequest).toHaveBeenCalledTimes(1);
  });
});
