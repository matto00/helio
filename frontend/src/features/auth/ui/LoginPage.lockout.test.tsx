import { configureStore } from "@reduxjs/toolkit";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { readFileSync } from "fs";
import { resolve } from "path";
import { Provider } from "react-redux";
import { MemoryRouter, Route, Routes } from "react-router-dom";

import * as authService from "../services/authService";
import { authReducer } from "../state/authSlice";
import { LoginPage } from "./LoginPage";

/**
 * HEL-499, the web half of the lockout wire seam: the 429 the real login route writes is committed under
 * `shared-test-fixtures/auth-lockout` (`LoginLockoutSeamSpec` asserts the server writes exactly this file); the real
 * LoginPage is driven by it and must show the server's message, which states the wait. `Retry-After` is pinned by the
 * server spec only: a cross-origin browser cannot read it, so the page must not need it.
 */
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
  startGoogleSignIn: jest.fn(() => new Promise<string>(() => {})),
}));

const mockedAuthService = jest.mocked(authService);

interface Fixture {
  status: number;
  retryAfter: string;
  body: { message: string };
}

const locked = JSON.parse(
  readFileSync(
    resolve(__dirname, "../../../../../shared-test-fixtures/auth-lockout/login-locked.json"),
    "utf8",
  ),
) as Fixture;

describe("LoginPage lockout seam (shared-test-fixtures/auth-lockout)", () => {
  beforeEach(() => jest.clearAllMocks());

  it("shows the server's lockout message with the wait time", async () => {
    mockedAuthService.loginRequest.mockRejectedValue({
      isAxiosError: true,
      response: { status: locked.status, data: locked.body, headers: {} },
    });
    const store = configureStore({ reducer: { auth: authReducer } });
    render(
      <Provider store={store}>
        <MemoryRouter initialEntries={["/login"]}>
          <Routes>
            <Route path="/login" element={<LoginPage />} />
          </Routes>
        </MemoryRouter>
      </Provider>,
    );

    fireEvent.change(screen.getByLabelText("Email"), { target: { value: "a@example.test" } });
    fireEvent.change(screen.getByLabelText("Password"), { target: { value: "password123" } });
    fireEvent.click(screen.getByRole("button", { name: "Sign in" }));

    await waitFor(() => expect(screen.getByText(locked.body.message)).toBeInTheDocument());
    expect(locked.body.message).toMatch(/Try again in \d+ minutes?\./);
  });
});
