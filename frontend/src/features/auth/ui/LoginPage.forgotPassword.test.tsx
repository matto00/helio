// HEL-1716: the sign-in page links to the reset form, or says reset is unavailable in its place when the server cannot
// send email. A failed availability check still shows the link (the form's own POST answers honestly).

import { configureStore } from "@reduxjs/toolkit";
import { render, screen } from "@testing-library/react";
import { Provider } from "react-redux";
import { MemoryRouter } from "react-router-dom";

import * as reset from "../passwordReset/passwordResetService";
import { authReducer } from "../state/authSlice";
import { LoginPage } from "./LoginPage";

jest.mock("../services/authService", () => ({
  loginRequest: jest.fn(),
  registerRequest: jest.fn(),
  logoutRequest: jest.fn(),
  getMeRequest: jest.fn(),
  oauthCallbackRequest: jest.fn(),
  startGoogleSignIn: jest.fn(() => new Promise<string>(() => {})),
}));
jest.mock("../passwordReset/passwordResetService", () => ({
  getPasswordResetAvailability: jest.fn(),
  requestPasswordReset: jest.fn(),
  confirmPasswordReset: jest.fn(),
}));

const availability = jest.mocked(reset.getPasswordResetAvailability);

function renderLogin() {
  const store = configureStore({ reducer: { auth: authReducer } });
  return render(
    <Provider store={store}>
      <MemoryRouter>
        <LoginPage />
      </MemoryRouter>
    </Provider>,
  );
}

describe("LoginPage forgot-password link", () => {
  beforeEach(() => availability.mockReset());

  it("links to /forgot-password when reset is available", async () => {
    availability.mockResolvedValue(true);
    renderLogin();
    expect(await screen.findByRole("link", { name: "Forgot password?" })).toHaveAttribute(
      "href",
      "/forgot-password",
    );
  });

  it("says reset is unavailable in place of the link when the server cannot send email", async () => {
    availability.mockResolvedValue(false);
    renderLogin();
    expect(
      await screen.findByText("Password reset is unavailable on this server."),
    ).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Forgot password?" })).not.toBeInTheDocument();
  });

  it("shows the link when the availability check fails", async () => {
    availability.mockResolvedValue(null);
    renderLogin();
    expect(await screen.findByRole("link", { name: "Forgot password?" })).toBeInTheDocument();
  });
});
