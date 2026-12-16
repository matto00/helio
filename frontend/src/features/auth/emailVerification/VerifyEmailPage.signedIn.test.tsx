// HEL-1715: what the page offers a SIGNED-IN user follows the account's own verification state. A verified user is
// never offered a resend (the server would answer 409), and when the server cannot send email there is no button at all.

import { configureStore } from "@reduxjs/toolkit";
import { fireEvent, render, screen } from "@testing-library/react";
import { Provider } from "react-redux";
import { MemoryRouter, Route, Routes } from "react-router-dom";

import { authReducer, setAuth } from "../state/authSlice";
import { testUser } from "../test/authSliceFixtures";
import type { EmailVerificationState } from "../types/user";
import * as service from "./emailVerificationService";
import { VerifyEmailPage } from "./VerifyEmailPage";
import confirmUsed from "../../../../../shared-test-fixtures/email-verification/confirm-used.json";

jest.mock("./emailVerificationService", () => ({
  sendVerificationLink: jest.fn(),
  confirmEmailVerification: jest.fn(),
}));
jest.mock("../services/authService", () => ({ getMeRequest: jest.fn() }));

const confirmMock = jest.mocked(service.confirmEmailVerification);

function renderSignedIn(state: EmailVerificationState | undefined, path: string) {
  const store = configureStore({ reducer: { auth: authReducer } });
  store.dispatch(setAuth({ user: { ...testUser, emailVerification: state } }));
  return render(
    <Provider store={store}>
      <MemoryRouter initialEntries={[path]}>
        <Routes>
          <Route path="/verify-email" element={<VerifyEmailPage />} />
        </Routes>
      </MemoryRouter>
    </Provider>,
  );
}

describe("VerifyEmailPage for a signed-in user", () => {
  beforeEach(() => confirmMock.mockReset());

  it.each([["no_link"], ["link_pending"]] as const)(
    "with no link in the address and state %s offers a new link",
    (state) => {
      renderSignedIn(state, "/verify-email");
      expect(screen.getByRole("button", { name: "Send a new link" })).toBeInTheDocument();
      expect(screen.queryByRole("link", { name: "Open Helio" })).not.toBeInTheDocument();
    },
  );

  it("with no link in the address and a verified account says so and offers Open Helio, no resend", () => {
    renderSignedIn("verified", "/verify-email");
    expect(screen.getByRole("status")).toHaveTextContent("already verified");
    expect(screen.getByRole("link", { name: "Open Helio" })).toHaveAttribute("href", "/home");
    expect(screen.queryByRole("button", { name: /send/i })).not.toBeInTheDocument();
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
  });

  it("with no link in the address and an unavailable server says why and shows no button", () => {
    renderSignedIn("unavailable", "/verify-email");
    expect(screen.getByText(/cannot send email right now/)).toBeInTheDocument();
    expect(screen.queryByRole("button")).not.toBeInTheDocument();
  });

  it("an already-used link on a verified account offers Open Helio instead of a resend", async () => {
    confirmMock.mockResolvedValue({ kind: "used", message: confirmUsed.body.message });
    renderSignedIn("verified", "/verify-email#token=abc");
    fireEvent.click(await screen.findByRole("button", { name: "Verify my email" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(confirmUsed.body.message);
    expect(screen.getByRole("link", { name: "Open Helio" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /send/i })).not.toBeInTheDocument();
  });

  it("an expired link on an unavailable server shows the refusal and no resend button", async () => {
    confirmMock.mockResolvedValue({
      kind: "expired",
      message: "This verification link has expired.",
    });
    renderSignedIn("unavailable", "/verify-email#token=abc");
    fireEvent.click(await screen.findByRole("button", { name: "Verify my email" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("expired");
    expect(screen.getByText(/cannot send email right now/)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /send/i })).not.toBeInTheDocument();
  });
});
