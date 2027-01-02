import { configureStore } from "@reduxjs/toolkit";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { readFileSync } from "fs";
import { resolve } from "path";
import { Provider } from "react-redux";
import { MemoryRouter, Route, Routes } from "react-router-dom";

import * as authService from "../services/authService";
import { authReducer } from "../state/authSlice";
import { LoginPage } from "./LoginPage";
import { OAuthCallbackPage } from "./OAuthCallbackPage";
import { RegisterPage } from "./RegisterPage";

/**
 * HEL-1856, the web half of the auth-error wire seam. The four bodies the real backend routes write are committed under
 * `shared-test-fixtures/auth-errors` (`AuthErrorSeamSpec` asserts the server writes exactly these); here the real
 * OAuthCallbackPage / LoginPage / RegisterPage are driven by those same files, and each refusal must show its own message.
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
  body: { message: string; code: string };
}

function fixture(name: string): Fixture {
  return JSON.parse(
    readFileSync(
      resolve(__dirname, `../../../../../shared-test-fixtures/auth-errors/${name}.json`),
      "utf8",
    ),
  ) as Fixture;
}

const unverified = fixture("google-email-unverified");
const withPassword = fixture("email-registered-with-password");
const withOtherGoogle = fixture("email-registered-with-other-google");
const withGoogle = fixture("email-registered-with-google");
const interrupted = fixture("sign-in-interrupted");

const axiosFailure = (f: Fixture) => ({
  isAxiosError: true,
  response: { status: f.status, data: f.body },
});

function renderCallbackToLogin() {
  const store = configureStore({ reducer: { auth: authReducer } });
  render(
    <Provider store={store}>
      <MemoryRouter initialEntries={["/auth/callback?code=c&state=s"]}>
        <Routes>
          <Route path="/auth/callback" element={<OAuthCallbackPage />} />
          <Route path="/login" element={<LoginPage />} />
        </Routes>
      </MemoryRouter>
    </Provider>,
  );
}

function renderRegister() {
  const store = configureStore({ reducer: { auth: authReducer } });
  render(
    <Provider store={store}>
      <MemoryRouter initialEntries={["/register"]}>
        <Routes>
          <Route path="/register" element={<RegisterPage />} />
        </Routes>
      </MemoryRouter>
    </Provider>,
  );
}

describe("auth error seam (shared-test-fixtures/auth-errors)", () => {
  beforeEach(() => {
    jest.clearAllMocks();
    window.sessionStorage.clear();
  });

  const googleCases: Array<[string, Fixture, Fixture[]]> = [
    ["GOOGLE_EMAIL_UNVERIFIED", unverified, [withPassword, withOtherGoogle]],
    ["EMAIL_REGISTERED_WITH_PASSWORD", withPassword, [unverified, withOtherGoogle]],
    ["EMAIL_REGISTERED_WITH_OTHER_GOOGLE", withOtherGoogle, [unverified, withPassword]],
    ["SIGN_IN_INTERRUPTED", interrupted, [unverified, withPassword]],
  ];

  it.each(googleCases)(
    "a callback refusal %s shows its own message on the login page",
    async (_code, f, others) => {
      mockedAuthService.oauthCallbackRequest.mockRejectedValue(axiosFailure(f));

      renderCallbackToLogin();

      await waitFor(() => expect(screen.getByText(f.body.message)).toBeInTheDocument());
      for (const other of others) {
        expect(screen.queryByText(other.body.message)).not.toBeInTheDocument();
      }
      expect(
        screen.queryByText("Google sign-in failed. Please try again."),
      ).not.toBeInTheDocument();
    },
  );

  it("a callback failure with no code keeps the generic Google sign-in message", async () => {
    mockedAuthService.oauthCallbackRequest.mockRejectedValue(new Error("exchange failed"));

    renderCallbackToLogin();

    await waitFor(() =>
      expect(screen.getByText("Google sign-in failed. Please try again.")).toBeInTheDocument(),
    );
  });

  it("a register refusal EMAIL_REGISTERED_WITH_GOOGLE shows the Google hint from the server body", async () => {
    mockedAuthService.registerRequest.mockRejectedValue(axiosFailure(withGoogle));
    renderRegister();

    fireEvent.change(screen.getByLabelText("Email"), { target: { value: "g@example.test" } });
    fireEvent.change(screen.getByLabelText("Password"), { target: { value: "password123" } });
    fireEvent.click(screen.getByRole("button", { name: "Create account" }));

    await waitFor(() => expect(screen.getByText(withGoogle.body.message)).toBeInTheDocument());
    expect(screen.queryByText("This email is already registered.")).not.toBeInTheDocument();
  });

  // The text comes from the server body, verbatim: a message no client copy contains must be what is shown, and it must not
  // go through formatAuthError (which would rewrite or re-punctuate it).
  it("the register code makes the page render the server's message verbatim, not a client constant", async () => {
    const serverText = "server wording: continue with google";
    mockedAuthService.registerRequest.mockRejectedValue({
      isAxiosError: true,
      response: { status: 409, data: { message: serverText, code: withGoogle.body.code } },
    });
    renderRegister();

    fireEvent.change(screen.getByLabelText("Email"), { target: { value: "g@example.test" } });
    fireEvent.change(screen.getByLabelText("Password"), { target: { value: "password123" } });
    fireEvent.click(screen.getByRole("button", { name: "Create account" }));

    await waitFor(() => expect(screen.getByText(serverText)).toBeInTheDocument());
    expect(screen.queryByText(withGoogle.body.message)).not.toBeInTheDocument();
  });

  it("without the register code the message still goes through the existing rewrite", async () => {
    mockedAuthService.registerRequest.mockRejectedValue({
      isAxiosError: true,
      response: { status: 409, data: { message: "email already registered" } },
    });
    renderRegister();

    fireEvent.change(screen.getByLabelText("Email"), { target: { value: "g@example.test" } });
    fireEvent.change(screen.getByLabelText("Password"), { target: { value: "password123" } });
    fireEvent.click(screen.getByRole("button", { name: "Create account" }));

    await waitFor(() =>
      expect(screen.getByText("This email is already registered.")).toBeInTheDocument(),
    );
  });
});
