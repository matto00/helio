// HEL-1716: after a SIGNED-OUT visitor verifies, the page offers both signing in and resetting the password (the
// recovery path for an unverified account is: request a reset, confirm the verification link, request again).

import { configureStore } from "@reduxjs/toolkit";
import { fireEvent, render, screen } from "@testing-library/react";
import { Provider } from "react-redux";
import { MemoryRouter, Route, Routes } from "react-router-dom";

import { authReducer, setAuth } from "../state/authSlice";
import { testUser } from "../test/authSliceFixtures";
import * as service from "./emailVerificationService";
import { VerifyEmailPage } from "./VerifyEmailPage";

jest.mock("./emailVerificationService", () => ({
  sendVerificationLink: jest.fn(),
  confirmEmailVerification: jest.fn(),
}));
jest.mock("../services/authService", () => ({ getMeRequest: jest.fn() }));

const confirmMock = jest.mocked(service.confirmEmailVerification);

function renderPage(signedIn: boolean) {
  const store = configureStore({ reducer: { auth: authReducer } });
  if (signedIn) store.dispatch(setAuth({ user: { ...testUser, emailVerification: "no_link" } }));
  return render(
    <Provider store={store}>
      <MemoryRouter initialEntries={["/verify-email#token=abc"]}>
        <Routes>
          <Route path="/verify-email" element={<VerifyEmailPage />} />
        </Routes>
      </MemoryRouter>
    </Provider>,
  );
}

describe("VerifyEmailPage reset offer", () => {
  beforeEach(() => confirmMock.mockReset().mockResolvedValue({ kind: "verified" }));

  it("offers Sign in and the password reset to a signed-out visitor who just verified", async () => {
    renderPage(false);
    fireEvent.click(await screen.findByRole("button", { name: "Verify my email" }));
    expect(await screen.findByRole("link", { name: "Sign in" })).toHaveAttribute("href", "/login");
    expect(screen.getByRole("link", { name: "Reset your password" })).toHaveAttribute(
      "href",
      "/forgot-password",
    );
  });

  it("does not offer the reset to a signed-in user", async () => {
    renderPage(true);
    fireEvent.click(await screen.findByRole("button", { name: "Verify my email" }));
    expect(await screen.findByRole("link", { name: "Continue to Helio" })).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Reset your password" })).not.toBeInTheDocument();
  });
});
