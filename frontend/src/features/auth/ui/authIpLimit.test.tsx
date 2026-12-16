// HEL-837: the per-address 429 on sign-in and sign-up reaches the form as the server's own message (it states the wait).

import { configureStore } from "@reduxjs/toolkit";
import { fireEvent, render, screen } from "@testing-library/react";
import { Provider } from "react-redux";
import { MemoryRouter, Route, Routes } from "react-router-dom";

import * as authService from "../services/authService";
import { authReducer } from "../state/authSlice";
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

const mocked = jest.mocked(authService);

function refusal(message: string) {
  return Object.assign(new Error("429"), {
    isAxiosError: true,
    response: { status: 429, data: { message } },
  });
}

function renderAt(path: string, element: React.ReactElement) {
  const store = configureStore({ reducer: { auth: authReducer } });
  render(
    <Provider store={store}>
      <MemoryRouter initialEntries={[path]}>
        <Routes>
          <Route path={path} element={element} />
        </Routes>
      </MemoryRouter>
    </Provider>,
  );
}

describe("address-limit refusals on the auth forms", () => {
  it("shows the sign-in 429 message", async () => {
    const message = "Too many sign-in attempts from your network. Try again in 12 minutes.";
    mocked.loginRequest.mockRejectedValue(refusal(message));
    renderAt("/login", <LoginPage />);

    fireEvent.change(screen.getByLabelText("Email"), { target: { value: "a@example.com" } });
    fireEvent.change(screen.getByLabelText("Password"), { target: { value: "pass1234" } });
    fireEvent.click(screen.getByRole("button", { name: /^sign in$/i }));

    expect(await screen.findByText(message)).toBeInTheDocument();
  });

  it("clears a Google 429 message when the password form is submitted", async () => {
    const google = "Too many sign-in attempts from your network. Try again in 4 minutes.";
    const password = "Too many sign-in attempts from your network. Try again in 12 minutes.";
    mocked.startGoogleSignIn.mockRejectedValueOnce(refusal(google));
    mocked.loginRequest.mockRejectedValue(refusal(password));
    renderAt("/login", <LoginPage />);

    fireEvent.click(screen.getByRole("button", { name: /continue with google/i }));
    expect(await screen.findByText(google)).toBeInTheDocument();

    fireEvent.change(screen.getByLabelText("Email"), { target: { value: "a@example.com" } });
    fireEvent.change(screen.getByLabelText("Password"), { target: { value: "pass1234" } });
    fireEvent.click(screen.getByRole("button", { name: /^sign in$/i }));

    expect(await screen.findByText(password)).toBeInTheDocument();
    expect(screen.queryByText(google)).not.toBeInTheDocument();
  });

  it("shows the sign-up 429 message", async () => {
    const message = "Too many sign-up attempts from your network. Try again in 40 minutes.";
    mocked.registerRequest.mockRejectedValue(refusal(message));
    renderAt("/register", <RegisterPage />);

    fireEvent.change(screen.getByLabelText("Email"), { target: { value: "a@example.com" } });
    fireEvent.change(screen.getByLabelText("Password"), { target: { value: "pass12345" } });
    fireEvent.click(screen.getByRole("button", { name: /create account/i }));

    expect(await screen.findByText(message)).toBeInTheDocument();
  });
});
