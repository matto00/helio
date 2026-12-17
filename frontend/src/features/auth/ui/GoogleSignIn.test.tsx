import { configureStore } from "@reduxjs/toolkit";
import { act, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { Provider } from "react-redux";
import { MemoryRouter, Route, Routes } from "react-router-dom";

import * as authService from "../services/authService";
import { authReducer } from "../state/authSlice";
import { navigateTo } from "../utils/navigateTo";
import { consumeReturnTo } from "../utils/postLoginReturnTo";
import { LoginPage } from "./LoginPage";
import { RegisterPage } from "./RegisterPage";

// HEL-1716: LoginPage reads the reset availability on mount.
jest.mock("../passwordReset/passwordResetService", () => ({
  getPasswordResetAvailability: () => Promise.resolve(true),
}));
jest.mock("../services/authService", () => ({
  loginRequest: jest.fn(),
  registerRequest: jest.fn(),
  logoutRequest: jest.fn(),
  getMeRequest: jest.fn(),
  oauthCallbackRequest: jest.fn(),
  startGoogleSignIn: jest.fn(),
}));
jest.mock("../utils/navigateTo", () => ({ navigateTo: jest.fn() }));

const mockedAuth = jest.mocked(authService);
const mockedNavigate = jest.mocked(navigateTo);

// HEL-1857 task 1.0: an older backend answers a signed-out POST to the start path with 401 (measured through the full tree).
const CONSENT_URL =
  "https://accounts.google.com/o/oauth2/v2/auth?state=s1&code_challenge=c1&code_challenge_method=S256";
const LEGACY_URL = "/api/auth/google";

const pages = [
  ["LoginPage", "/login", <LoginPage key="l" />],
  ["RegisterPage", "/register", <RegisterPage key="r" />],
] as const;

function renderPage(path: string, element: React.ReactElement, from?: string) {
  const store = configureStore({ reducer: { auth: authReducer } });
  const entry = from
    ? { pathname: path, state: { from: { pathname: from, search: "", hash: "" } } }
    : path;
  render(
    <Provider store={store}>
      <MemoryRouter initialEntries={[entry]}>
        <Routes>
          <Route path={path} element={element} />
        </Routes>
      </MemoryRouter>
    </Provider>,
  );
}

function clickGoogle() {
  fireEvent.click(screen.getByRole("button", { name: /Continue with Google/i }));
}

describe.each(pages)("%s Google button (HEL-1857)", (_name, path, element) => {
  beforeEach(() => {
    jest.clearAllMocks();
    window.sessionStorage.clear();
  });

  it("calls the start service and navigates to the exact authorizationUrl it returns", async () => {
    mockedAuth.startGoogleSignIn.mockResolvedValue(CONSENT_URL);
    renderPage(path, element);
    clickGoogle();
    await waitFor(() => expect(mockedNavigate).toHaveBeenCalledTimes(1));
    expect(mockedNavigate).toHaveBeenCalledWith(CONSENT_URL);
    expect(mockedAuth.startGoogleSignIn).toHaveBeenCalledTimes(1);
  });

  it("stashes the deep-linked return path before calling start", async () => {
    mockedAuth.startGoogleSignIn.mockResolvedValue(CONSENT_URL);
    renderPage(path, element, "/pipelines/abc-123");
    clickGoogle();
    expect(consumeReturnTo()).toBe("/pipelines/abc-123");
    await waitFor(() => expect(mockedNavigate).toHaveBeenCalled());
  });

  it.each([
    [
      "a 401 from an older server",
      Object.assign(new Error("401"), { isAxiosError: true, response: { status: 401 } }),
    ],
    ["a 500", Object.assign(new Error("500"), { isAxiosError: true, response: { status: 500 } })],
    ["a network error", Object.assign(new Error("Network Error"), { isAxiosError: true })],
    ["a malformed body", new Error("Google sign-in start returned no authorization URL")],
  ])("falls back to the legacy redirect on %s", async (_label, failure) => {
    mockedAuth.startGoogleSignIn.mockRejectedValue(failure);
    renderPage(path, element);
    clickGoogle();
    await waitFor(() => expect(mockedNavigate).toHaveBeenCalledTimes(1));
    expect(mockedNavigate).toHaveBeenCalledWith(LEGACY_URL);
    expect(screen.queryByText(/failed/i)).not.toBeInTheDocument();
  });

  it("shows the server's message and re-enables the button on a 429, with no redirect (HEL-837)", async () => {
    const refusal = Object.assign(new Error("429"), {
      isAxiosError: true,
      response: {
        status: 429,
        data: { message: "Too many sign-in attempts from your network. Try again in 4 minutes." },
      },
    });
    mockedAuth.startGoogleSignIn.mockRejectedValueOnce(refusal);
    renderPage(path, element);
    clickGoogle();
    expect(await screen.findByRole("alert")).toHaveTextContent(/Try again in 4 minutes/);
    expect(mockedNavigate).not.toHaveBeenCalled();
    expect(screen.getByRole("button", { name: /Continue with Google/i })).toBeEnabled();

    mockedAuth.startGoogleSignIn.mockResolvedValueOnce(CONSENT_URL);
    clickGoogle();
    await waitFor(() => expect(mockedNavigate).toHaveBeenCalledWith(CONSENT_URL));
    expect(screen.queryByText(/Try again in 4 minutes/)).not.toBeInTheDocument();
  });

  it("starts no second request while one is pending, and is usable again after a bfcache restore", async () => {
    mockedAuth.startGoogleSignIn.mockReturnValue(new Promise<string>(() => {}));
    renderPage(path, element);
    // Both clicks land before React re-renders the button as disabled, so only the in-flight guard can stop the second.
    act(() => {
      const button = screen.getByRole("button", { name: /Continue with Google/i });
      button.click();
      button.click();
    });
    expect(mockedAuth.startGoogleSignIn).toHaveBeenCalledTimes(1);
    expect(screen.getByRole("button", { name: /Continue with Google/i })).toBeDisabled();

    act(() => {
      const ev = new Event("pageshow");
      Object.defineProperty(ev, "persisted", { value: true });
      window.dispatchEvent(ev);
    });
    expect(screen.getByRole("button", { name: /Continue with Google/i })).toBeEnabled();
    clickGoogle();
    expect(mockedAuth.startGoogleSignIn).toHaveBeenCalledTimes(2);
  });

  it("stays pending on a pageshow that is not a bfcache restore", () => {
    mockedAuth.startGoogleSignIn.mockReturnValue(new Promise<string>(() => {}));
    renderPage(path, element);
    clickGoogle();
    act(() => {
      const ev = new Event("pageshow");
      Object.defineProperty(ev, "persisted", { value: false });
      window.dispatchEvent(ev);
    });
    expect(screen.getByRole("button", { name: /Continue with Google/i })).toBeDisabled();
  });
});
