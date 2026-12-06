import { configureStore } from "@reduxjs/toolkit";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { readFileSync } from "fs";
import { resolve } from "path";
import { Provider } from "react-redux";
import { MemoryRouter, Route, Routes } from "react-router-dom";

import * as authService from "../services/authService";
import { authReducer, type AuthState } from "../state/authSlice";
import { MfaVerifyPage } from "./MfaVerifyPage";

/**
 * HEL-499, the web half of the lockout wire seam for `POST /api/auth/mfa/verify`: the 429 the real route writes
 * (`shared-test-fixtures/auth-lockout/mfa-verify-locked.json`, asserted server-side by `LoginLockoutSeamSpec`) drives the
 * real MfaVerifyPage, which must show the server's message with the wait.
 */
jest.mock("../services/authService", () => ({
  mfaVerifyRequest: jest.fn(),
}));

const mockedAuthService = jest.mocked(authService);

interface Fixture {
  status: number;
  retryAfter: string;
  body: { message: string };
}

const locked = JSON.parse(
  readFileSync(
    resolve(__dirname, "../../../../../shared-test-fixtures/auth-lockout/mfa-verify-locked.json"),
    "utf8",
  ),
) as Fixture;

describe("MfaVerifyPage lockout seam (shared-test-fixtures/auth-lockout)", () => {
  beforeEach(() => jest.clearAllMocks());

  it("shows the server's lockout message with the wait time", async () => {
    mockedAuthService.mfaVerifyRequest.mockRejectedValue({
      isAxiosError: true,
      response: { status: locked.status, data: locked.body, headers: {} },
    });
    const preloaded: AuthState = {
      currentUser: null,
      status: "unauthenticated",
      submitStatus: "idle",
      mfaChallenge: { challengeToken: "challenge-token-123" },
    };
    const store = configureStore({
      reducer: { auth: authReducer },
      preloadedState: { auth: preloaded },
    });
    render(
      <Provider store={store}>
        <MemoryRouter initialEntries={["/login/verify"]}>
          <Routes>
            <Route path="/login/verify" element={<MfaVerifyPage />} />
          </Routes>
        </MemoryRouter>
      </Provider>,
    );

    fireEvent.change(screen.getByLabelText("Authentication code"), { target: { value: "123456" } });
    fireEvent.click(screen.getByRole("button", { name: "Verify" }));

    await waitFor(() => expect(screen.getByText(locked.body.message)).toBeInTheDocument());
    expect(locked.body.message).toMatch(/Try again in \d+ minutes?\./);
  });
});
