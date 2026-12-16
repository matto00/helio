// HEL-1715: the page never POSTs on load (a scanner or preview fetch must not consume the link), only on the button;
// the token leaves the URL; every refusal and the network failure have their own state.

import { configureStore } from "@reduxjs/toolkit";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { Provider } from "react-redux";
import { MemoryRouter, Route, Routes, useLocation } from "react-router-dom";

import { authReducer } from "../state/authSlice";
import * as service from "./emailVerificationService";
import { VerifyEmailPage } from "./VerifyEmailPage";
import confirmExpired from "../../../../../shared-test-fixtures/email-verification/confirm-expired.json";
import confirmUsed from "../../../../../shared-test-fixtures/email-verification/confirm-used.json";
import confirmInvalid from "../../../../../shared-test-fixtures/email-verification/confirm-invalid.json";

jest.mock("./emailVerificationService", () => ({
  sendVerificationLink: jest.fn(),
  confirmEmailVerification: jest.fn(),
}));
jest.mock("../services/authService", () => ({ getMeRequest: jest.fn() }));

const confirmMock = jest.mocked(service.confirmEmailVerification);

function Probe() {
  const location = useLocation();
  return (
    <output data-testid="loc">{`${location.pathname}${location.search}${location.hash}`}</output>
  );
}

function renderAt(path: string) {
  const store = configureStore({ reducer: { auth: authReducer } });
  return render(
    <Provider store={store}>
      <MemoryRouter initialEntries={[path]}>
        <Routes>
          <Route path="/verify-email" element={<VerifyEmailPage />} />
        </Routes>
        <Probe />
      </MemoryRouter>
    </Provider>,
  );
}

describe("VerifyEmailPage", () => {
  beforeEach(() => confirmMock.mockReset());

  it("sends nothing on load, and strips the token from the address", async () => {
    renderAt("/verify-email#token=abc");
    expect(await screen.findByRole("button", { name: "Verify my email" })).toBeInTheDocument();
    expect(confirmMock).not.toHaveBeenCalled();
    await waitFor(() => expect(screen.getByTestId("loc")).toHaveTextContent(/^\/verify-email$/));
  });

  it("posts the captured token only when the button is pressed, then shows verified", async () => {
    confirmMock.mockResolvedValue({ kind: "verified" });
    renderAt("/verify-email#token=abc");
    fireEvent.click(await screen.findByRole("button", { name: "Verify my email" }));
    expect(await screen.findByText("Your email address is verified.")).toBeInTheDocument();
    expect(confirmMock).toHaveBeenCalledTimes(1);
    expect(confirmMock).toHaveBeenCalledWith("abc");
  });

  it.each([
    ["expired", confirmExpired],
    ["used", confirmUsed],
    ["invalid", confirmInvalid],
  ] as const)("shows the %s refusal with the server's message", async (kind, fixture) => {
    confirmMock.mockResolvedValue({ kind, message: fixture.body.message });
    renderAt("/verify-email#token=abc");
    fireEvent.click(await screen.findByRole("button", { name: "Verify my email" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(fixture.body.message);
    expect(screen.getByText(/Sign in/)).toBeInTheDocument();
  });

  it("a network failure is retryable with the same token", async () => {
    confirmMock.mockResolvedValueOnce({ kind: "failed", message: "Could not reach the server." });
    confirmMock.mockResolvedValueOnce({ kind: "verified" });
    renderAt("/verify-email#token=abc");
    fireEvent.click(await screen.findByRole("button", { name: "Verify my email" }));
    fireEvent.click(await screen.findByRole("button", { name: "Try again" }));
    expect(await screen.findByText("Your email address is verified.")).toBeInTheDocument();
    expect(confirmMock).toHaveBeenLastCalledWith("abc");
  });

  it("with no token in the address says the link is needed and offers no verify button", () => {
    renderAt("/verify-email");
    expect(screen.getByRole("alert")).toHaveTextContent(/needs the link/);
    expect(screen.queryByRole("button", { name: "Verify my email" })).not.toBeInTheDocument();
  });

  it("sets the page's own no-referrer policy while mounted and restores it after", () => {
    const meta = document.createElement("meta");
    meta.name = "referrer";
    meta.content = "strict-origin";
    document.head.append(meta);
    const { unmount } = renderAt("/verify-email#token=abc");
    expect(meta.content).toBe("no-referrer");
    unmount();
    expect(meta.content).toBe("strict-origin");
    meta.remove();
  });
});
