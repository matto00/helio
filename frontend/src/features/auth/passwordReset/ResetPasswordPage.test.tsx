// HEL-1716: the page a reset link opens (`/reset-password#token=...`). Nothing is sent on load; the token leaves the
// address; the password is submitted with the captured token; every refusal has its own state and offers a new link;
// after success the session is re-checked and the user is never shown a signed-in view of the old session.

import { configureStore } from "@reduxjs/toolkit";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { Provider } from "react-redux";
import { MemoryRouter, Route, Routes, useLocation } from "react-router-dom";

import * as authService from "../services/authService";
import { authReducer, setAuth } from "../state/authSlice";
import { testUser, unauthorizedError } from "../test/authSliceFixtures";
import * as service from "./passwordResetService";
import { ResetPasswordPage } from "./ResetPasswordPage";
import confirmExpired from "../../../../../shared-test-fixtures/password-reset/confirm-expired.json";
import confirmInvalid from "../../../../../shared-test-fixtures/password-reset/confirm-invalid.json";
import confirmUsed from "../../../../../shared-test-fixtures/password-reset/confirm-used.json";
import confirmWeak from "../../../../../shared-test-fixtures/password-reset/confirm-weak-password.json";

jest.mock("./passwordResetService", () => ({
  getPasswordResetAvailability: jest.fn(),
  requestPasswordReset: jest.fn(),
  confirmPasswordReset: jest.fn(),
}));
jest.mock("../services/authService", () => ({ getMeRequest: jest.fn() }));

const confirm = jest.mocked(service.confirmPasswordReset);
const getMe = jest.mocked(authService.getMeRequest);

function Probe() {
  const location = useLocation();
  return <span data-testid="loc">{`${location.pathname}${location.search}${location.hash}`}</span>;
}

function renderAt(path: string, signedIn = false) {
  const store = configureStore({ reducer: { auth: authReducer } });
  if (signedIn) store.dispatch(setAuth({ user: testUser }));
  const view = render(
    <Provider store={store}>
      <MemoryRouter initialEntries={[path]}>
        <Routes>
          <Route path="/reset-password" element={<ResetPasswordPage />} />
        </Routes>
        <Probe />
      </MemoryRouter>
    </Provider>,
  );
  return { ...view, store };
}

async function submit(password: string) {
  fireEvent.change(await screen.findByLabelText("New password"), { target: { value: password } });
  fireEvent.click(screen.getByRole("button", { name: "Set new password" }));
}

describe("ResetPasswordPage", () => {
  beforeEach(() => {
    confirm.mockReset();
    getMe.mockReset().mockRejectedValue(unauthorizedError());
  });

  it("sends nothing on load, and strips the token from the address", async () => {
    renderAt("/reset-password#token=abc");
    expect(await screen.findByLabelText("New password")).toBeInTheDocument();
    expect(confirm).not.toHaveBeenCalled();
    await waitFor(() => expect(screen.getByTestId("loc")).toHaveTextContent(/^\/reset-password$/));
  });

  it("posts the captured token and the password only on submit, then says done", async () => {
    confirm.mockResolvedValue({ kind: "reset" });
    renderAt("/reset-password#token=abc");
    await submit("a-brand-new-password");
    expect(await screen.findByRole("status")).toHaveTextContent("Your password has been changed.");
    expect(confirm).toHaveBeenCalledTimes(1);
    expect(confirm).toHaveBeenCalledWith("abc", "a-brand-new-password");
    expect(
      screen.getByText(/every access token and connected app was disconnected/i),
    ).toBeInTheDocument();
    expect(screen.getByText(/incoming webhook tokens were revoked too/i)).toBeInTheDocument();
    expect(screen.getByText(/share links keep working/i)).toBeInTheDocument();
    // The old promise (tokens and apps keep working) is gone, and nothing else on the page claims it.
    expect(screen.queryByText(/access tokens and connected apps keep working/i)).toBeNull();
  });

  it("warns before the submit that access tokens and connected apps are disconnected, and that share links keep working", async () => {
    renderAt("/reset-password#token=abc");
    await screen.findByLabelText("New password");
    expect(
      screen.getByText(/also disconnects every access token and connected app/i),
    ).toBeInTheDocument();
    expect(screen.getByText(/set them up again/i)).toBeInTheDocument();
    expect(screen.getByText(/revokes incoming webhook tokens/i)).toBeInTheDocument();
    expect(screen.getByText(/share links keep working/i)).toBeInTheDocument();
    expect(confirm).not.toHaveBeenCalled();
  });

  it("states the sign-out only for the account, when this browser is signed out", async () => {
    confirm.mockResolvedValue({ kind: "reset" });
    renderAt("/reset-password#token=abc", true);
    await submit("a-brand-new-password");
    const text = await screen.findByText(
      /Every browser signed in to that account was signed out\./,
    );
    expect(text).not.toHaveTextContent("still signed in here");
  });

  it("offers Sign in once the session re-check says the browser is signed out", async () => {
    confirm.mockResolvedValue({ kind: "reset" });
    renderAt("/reset-password#token=abc", true);
    await submit("a-brand-new-password");
    expect(await screen.findByRole("link", { name: "Sign in" })).toHaveAttribute("href", "/login");
    expect(screen.queryByRole("link", { name: "Continue to Helio" })).not.toBeInTheDocument();
    expect(getMe).toHaveBeenCalled();
  });

  it("offers Continue to Helio when another account is still signed in", async () => {
    confirm.mockResolvedValue({ kind: "reset" });
    getMe.mockReset().mockResolvedValue(testUser);
    renderAt("/reset-password#token=abc", true);
    await submit("a-brand-new-password");
    expect(await screen.findByRole("link", { name: "Continue to Helio" })).toHaveAttribute(
      "href",
      "/home",
    );
    expect(
      screen.getByText(/You are still signed in here with a different account\./),
    ).toBeInTheDocument();
  });

  it.each([
    ["expired", confirmExpired],
    ["used", confirmUsed],
    ["invalid", confirmInvalid],
  ] as const)("shows the %s refusal and offers a new link", async (kind, fixture) => {
    confirm.mockResolvedValue({ kind, message: fixture.body.message });
    renderAt("/reset-password#token=abc");
    await submit("a-brand-new-password");
    expect(await screen.findByRole("alert")).toHaveTextContent(fixture.body.message);
    expect(screen.getByRole("link", { name: "Request a new link" })).toHaveAttribute(
      "href",
      "/forgot-password",
    );
    expect(screen.queryByLabelText("New password")).not.toBeInTheDocument();
  });

  it("with no token in the address says the link is needed and offers no form", () => {
    renderAt("/reset-password");
    expect(screen.getByRole("alert")).toHaveTextContent(/needs the link/);
    expect(screen.queryByLabelText("New password")).not.toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Request a new link" })).toBeInTheDocument();
  });

  it("a blank password (spaces only) is refused locally without a request, like sign-up", async () => {
    renderAt("/reset-password#token=abc");
    await submit(" ".repeat(10));
    expect(await screen.findByRole("alert")).toHaveTextContent("Enter a password.");
    expect(screen.getByLabelText("New password")).toHaveAttribute("aria-invalid", "true");
    expect(confirm).not.toHaveBeenCalled();
  });

  it("a short password is refused locally without a request", async () => {
    renderAt("/reset-password#token=abc");
    await submit("short");
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Password must be at least 8 characters.",
    );
    expect(screen.getByLabelText("New password")).toHaveAttribute("aria-invalid", "true");
    expect(screen.getByLabelText("New password")).toHaveAccessibleDescription(
      "Password must be at least 8 characters.",
    );
    expect(confirm).not.toHaveBeenCalled();
  });

  it("a password over 71 bytes is refused locally without a request", async () => {
    renderAt("/reset-password#token=abc");
    await submit("é".repeat(40));
    expect(await screen.findByText(/at most 71 bytes/)).toBeInTheDocument();
    expect(confirm).not.toHaveBeenCalled();
  });

  it("shows the server's weak-password message and keeps the link usable", async () => {
    confirm.mockResolvedValueOnce({ kind: "weakPassword", message: confirmWeak.body.message });
    confirm.mockResolvedValueOnce({ kind: "reset" });
    renderAt("/reset-password#token=abc");
    await submit("a-brand-new-password");
    expect(await screen.findByRole("alert")).toHaveTextContent(confirmWeak.body.message);
    fireEvent.click(screen.getByRole("button", { name: "Set new password" }));
    expect(await screen.findByRole("status")).toHaveTextContent("Your password has been changed.");
    expect(confirm).toHaveBeenLastCalledWith("abc", "a-brand-new-password");
  });

  it("a network failure keeps the token and the typed password for a retry", async () => {
    confirm.mockResolvedValueOnce({ kind: "failed", message: "Could not reach the server." });
    confirm.mockResolvedValueOnce({ kind: "reset" });
    renderAt("/reset-password#token=abc");
    await submit("a-brand-new-password");
    expect(await screen.findByRole("alert")).toHaveTextContent("Could not reach the server.");
    expect(screen.getByLabelText("New password")).toHaveValue("a-brand-new-password");
    fireEvent.click(screen.getByRole("button", { name: "Try again" }));
    expect(await screen.findByRole("status")).toHaveTextContent("Your password has been changed.");
    expect(confirm).toHaveBeenLastCalledWith("abc", "a-brand-new-password");
  });

  it("sets the page's own no-referrer policy while mounted", () => {
    const { unmount } = renderAt("/reset-password#token=abc");
    expect(document.head.querySelector('meta[name="referrer"]')).toHaveAttribute(
      "content",
      "no-referrer",
    );
    unmount();
    expect(document.head.querySelector('meta[name="referrer"]')).toBeNull();
  });
});
